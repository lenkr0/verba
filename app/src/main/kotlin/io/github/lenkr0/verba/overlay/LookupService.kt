package io.github.lenkr0.verba.overlay

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.lenkr0.verba.AppContainer
import io.github.lenkr0.verba.BuildConfig
import io.github.lenkr0.verba.R
import io.github.lenkr0.verba.appContainer
import io.github.lenkr0.verba.ocr.OcrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** The screen as it was: [picture] to show, [image] to read (with pixels in memory). */
internal class Screenshot(val picture: Bitmap, val image: Bitmap)

/**
 * Looks up words in any app: shows a small button over other apps; tapping it
 * freezes the screen and finds the text on it. An accessibility service may
 * take a screenshot and draw over apps without asking each time. It does not
 * read window contents; the only events it gets say which app is in front.
 */
class LookupService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var container: AppContainer
    private lateinit var windows: WindowManager
    private lateinit var engine: OcrEngine
    private var button: FloatingButton? = null
    private var overlay: LookupOverlay? = null
    private var lookup: Job? = null

    private var foregroundApp: String? = null
    private var launchers = emptySet<String>()
    private var locked = false
    private var verbaVisible = false

    /** Verba itself doesn't need the button. */
    private val verbaObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) {
            verbaVisible = event == Lifecycle.Event.ON_START
            updateButton()
        }
    }

    /** Overlays of accessibility services show on the lock screen, too – the button doesn't belong there. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            locked = intent.action == Intent.ACTION_SCREEN_OFF || getSystemService(KeyguardManager::class.java).isKeyguardLocked
            if (intent.action == Intent.ACTION_SCREEN_OFF) closeOverlay()
            updateButton()
        }
    }

    override fun onServiceConnected() {
        if (button != null) return
        container = appContainer
        windows = getSystemService(WindowManager::class.java)
        engine = OcrEngine(container.ocrModels)
        launchers = homeApps()
        button = FloatingButton(this, windows, ::lookUp, container.settings::setLookupButton).also { b ->
            b.style(container.settings.settings.value.eInkMode)
            b.moveTo(container.settings.settings.value.lookupButton)
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(verbaObserver)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            container.settings.settings.map { it.eInkMode }.distinctUntilChanged().collect { button?.style(it) }
        }
        scope.launch { LookupOverlay.warmUp(this@LookupService, windows) }
        // Loading the networks takes a moment: do it before the first tap
        scope.launch {
            container.ocrModels.installed.collect { installed ->
                if (installed) runCatching { engine.warmUp() } else engine.close()
            }
        }
        runningState.value = true
        updateButton()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val app = event.packageName?.toString() ?: return
        // Windows over the app, not another app
        if (app == packageName || app in SYSTEM || app == keyboard()) return
        if (app == foregroundApp) return
        foregroundApp = app
        closeOverlay()
        updateButton()
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The frozen picture no longer fits a turned screen
        closeOverlay()
        button?.moveTo(container.settings.settings.value.lookupButton)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutDown()
        super.onDestroy()
    }

    private fun shutDown() {
        val b = button ?: return
        runningState.value = false
        closeOverlay()
        b.hide()
        button = null
        ProcessLifecycleOwner.get().lifecycle.removeObserver(verbaObserver)
        unregisterReceiver(screenReceiver)
        scope.cancel()
        container.scope.launch { engine.close() }
    }

    private fun updateButton() {
        val visible = !locked && !verbaVisible && overlay == null && lookup?.isActive != true && foregroundApp !in launchers
        if (visible) button?.show() else button?.hide()
    }

    /** Freezes the screen and opens the overlay on it. */
    private fun lookUp() {
        if (overlay != null || lookup?.isActive == true) return
        val start = SystemClock.elapsedRealtime()
        lookup = scope.launch {
            button?.hide()
            delay(SETTLE_MS)
            val shot = screenshot()
            if (shot == null) {
                Toast.makeText(this@LookupService, R.string.capture_failed, Toast.LENGTH_SHORT).show()
            } else {
                val app = foregroundApp
                overlay = LookupOverlay(this@LookupService, windows, container, engine, shot, app, app?.let(::appLabel), ::closeOverlay)
                    .also { it.show() }
                if (BuildConfig.BUILD_TYPE != "release") Log.d(LookupSession.TAG, "overlay shown after ${SystemClock.elapsedRealtime() - start} ms")
            }
        }
        lookup?.invokeOnCompletion { scope.launch { updateButton() } }
    }

    private fun closeOverlay() {
        val open = overlay ?: return
        overlay = null
        open.close()
        updateButton()
    }

    private suspend fun screenshot(): Screenshot? {
        repeat(SCREENSHOT_ATTEMPTS) {
            val result = takeScreenshot()
            if (result != null) {
                return withContext(Dispatchers.Default) {
                    val buffer = result.hardwareBuffer
                    val picture = buffer.use { Bitmap.wrapHardwareBuffer(it, result.colorSpace) }
                    val image = picture?.copy(Bitmap.Config.ARGB_8888, false)
                    if (picture == null || image == null) null else Screenshot(picture, image)
                }
            }
            // Android allows about three screenshots per second
            delay(SCREENSHOT_INTERVAL_MS)
        }
        return null
    }

    private suspend fun takeScreenshot(): ScreenshotResult? = suspendCancellableCoroutine { continuation ->
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    continuation.resume(screenshot) { _, value, _ -> value.hardwareBuffer.close() }
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(LookupSession.TAG, "screenshot failed: $errorCode")
                    continuation.resume(null)
                }
            },
        )
    }

    private fun homeApps(): Set<String> =
        packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.ResolveInfoFlags.of(0),
        ).map { it.activityInfo.packageName }.toSet()
            // Settings brings a stand-in home screen for the first start of the device
            .minus("com.android.settings")

    private fun keyboard(): String? =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')

    private fun appLabel(packageName: String): String? = try {
        val info = packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        packageManager.getApplicationLabel(info).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    companion object {
        private val runningState = MutableStateFlow(false)

        /** Whether the user has turned the service on. */
        val running: StateFlow<Boolean> = runningState.asStateFlow()

        private val SYSTEM = setOf("android", "com.android.systemui")

        /** Until the button is gone from the screen. */
        private const val SETTLE_MS = 60L
        private const val SCREENSHOT_ATTEMPTS = 2
        private const val SCREENSHOT_INTERVAL_MS = 350L
    }
}
