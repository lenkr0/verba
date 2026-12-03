package io.github.lenkr0.verba.overlay

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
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
import io.github.lenkr0.verba.settings.AppSettings
import io.github.lenkr0.verba.ui.theme.isDarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var container: AppContainer
    private lateinit var windows: WindowManager
    private lateinit var engine: OcrEngine
    private var button: FloatingButton? = null
    private var overlay: LookupOverlay? = null
    private var lookup: Job? = null

    private val front = FrontWatcher(SystemClock::elapsedRealtime)
    private var launchers = emptySet<String>()
    private var locked = false
    private var unlocking: Job? = null
    private var verbaVisible = false

    /** Verba itself doesn't need the button. */
    private val verbaObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) {
            verbaVisible = event == Lifecycle.Event.ON_START
            updateButton()
        }
    }

    /**
     * Overlays of accessibility services show on the lock screen, too – the button
     * doesn't belong there. And on the home screen, Home changes no window.
     */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                HOME_OR_RECENTS -> {
                    if (intent.getStringExtra("reason") == HOME_KEY) front.homeKey() else front.recentsKey()
                    closeOverlay()
                    updateButton()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    unlocking?.cancel()
                    locked = true
                    closeOverlay()
                    updateButton()
                }
                else -> {
                    unlocking?.cancel()
                    unlocking = scope.launch { waitForUnlock() }
                }
            }
        }
    }

    /** Not every device reports unlocking (in time), so look until it is done. */
    private suspend fun waitForUnlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        while (keyguard.isKeyguardLocked) delay(UNLOCK_CHECK_MS)
        locked = false
        updateButton()
    }

    override fun onServiceConnected() {
        if (button != null) return
        // Android may connect the same service again after turning it off
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        container = appContainer
        windows = getSystemService(WindowManager::class.java)
        engine = OcrEngine(container.ocrModels)
        launchers = homeApps()
        // What happened before, or while the service was off, no longer counts
        verbaVisible = false
        locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (locked) unlocking = scope.launch { waitForUnlock() }
        button = FloatingButton(this, windows, ::lookUp, container.settings::setLookupButton).also { b ->
            style(b, container.settings.settings.value)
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
                addAction(HOME_OR_RECENTS)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            container.settings.settings.distinctUntilChangedBy { it.eInkMode to it.themeMode }.collect { s -> button?.let { style(it, s) } }
        }
        scope.launch {
            container.settings.settings.distinctUntilChangedBy { it.lookupWhere to it.lookupApps }.collect { updateButton() }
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
        val activity = isActivity(app, event.className?.toString().orEmpty())
        if (app in launchers) {
            front.launcherWindow(activity)
            closeOverlay()
        } else if (activity || app in container.settings.settings.value.lookupApps) {
            if (app != front.app) closeOverlay()
            front.appWindow(app)
        }
        updateButton()
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The frozen picture no longer fits a turned screen
        closeOverlay()
        val settings = container.settings.settings.value
        button?.let { style(it, settings, newConfig) }
        button?.moveTo(settings.lookupButton)
    }

    private fun style(button: FloatingButton, settings: AppSettings, configuration: Configuration = resources.configuration) =
        button.style(settings.eInkMode, isDarkTheme(settings.themeMode, configuration))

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
        val settings = container.settings.settings.value
        val visible = !locked && !verbaVisible && overlay == null && lookup?.isActive != true &&
            settings.lookupWhere.shows(front.inFront, settings.lookupApps)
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
                val app = front.app
                val opened = LookupOverlay(this@LookupService, windows, container, engine, shot, app, app?.let(::appLabel), ::closeOverlay)
                if (opened.show()) overlay = opened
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
            // No answer must not keep the button hidden
            val result = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) { takeScreenshot() }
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

    /** Not a popup, a toast or the like, which may belong to an app behind the one in front. */
    private fun isActivity(app: String, className: String): Boolean = try {
        packageManager.getActivityInfo(ComponentName(app, className), PackageManager.ComponentInfoFlags.of(0))
        true
    } catch (_: PackageManager.NameNotFoundException) {
        // Apps without an icon on the home screen are invisible to Verba
        !className.startsWith("android") && appLabel(app) == null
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

        /** Deprecated for sending only; the system sends it when Home or Recents is pressed. */
        @Suppress("DEPRECATION")
        private const val HOME_OR_RECENTS = Intent.ACTION_CLOSE_SYSTEM_DIALOGS
        private const val HOME_KEY = "homekey"

        /** Until the button is gone from the screen. */
        private const val SETTLE_MS = 60L
        private const val SCREENSHOT_ATTEMPTS = 2
        private const val SCREENSHOT_INTERVAL_MS = 350L
        private const val SCREENSHOT_TIMEOUT_MS = 2_000L
        private const val UNLOCK_CHECK_MS = 500L
    }
}
