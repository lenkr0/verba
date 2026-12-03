package io.github.lenkr0.verba.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.lenkr0.verba.AppContainer
import io.github.lenkr0.verba.MainActivity
import io.github.lenkr0.verba.R
import io.github.lenkr0.verba.capture.CaptureActivity
import io.github.lenkr0.verba.ocr.OcrEngine
import io.github.lenkr0.verba.ui.theme.VerbaTheme
import io.github.lenkr0.verba.ui.theme.isDarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The window with the frozen screen, over the app in front. */
internal class LookupOverlay(
    private val context: Context,
    private val windows: WindowManager,
    private val container: AppContainer,
    private val engine: OcrEngine,
    private val screenshot: Screenshot,
    private val sourceApp: String?,
    private val sourceAppLabel: String?,
    private val onClose: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val owner = Owner()
    private val session = MutableStateFlow<LookupSession?>(null)
    private val root = Root(ContextThemeWrapper(context, R.style.Theme_Verba))

    private val metrics = windows.currentWindowMetrics
    private val screen = metrics.bounds
    /** Bars the app in front has hidden. */
    private val hiddenBars = listOf(WindowInsets.Type.statusBars(), WindowInsets.Type.navigationBars())
        .filterNot(metrics.windowInsets::isVisible)
        .fold(0) { all, bar -> all or bar }

    /** The navigation bar stays free, so Back, Home and Recents keep working. */
    private val free = metrics.windowInsets.getInsets(WindowInsets.Type.navigationBars())

    /** False when Android refused the window. */
    fun show(): Boolean {
        scope.launch {
            container.ocrModels.installed.first { it }
            session.value = LookupSession(
                screenshot.image, engine, container.dictionaryLookup, container.vocabulary, container.settings,
                sourceApp, sourceAppLabel, scope,
            )
        }
        owner.start()
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        val picture = screenshot.picture.asImageBitmap()
        val view = ComposeView(root.context)
        view.setContent {
            val settings by container.settings.settings.collectAsState()
            val current by session.collectAsState()
            VerbaTheme(darkTheme = isDarkTheme(settings.themeMode), eInk = settings.eInkMode) {
                LookupScreen(
                    session = current,
                    models = container.ocrModels,
                    picture = picture,
                    origin = Offset(free.left.toFloat(), 0f),
                    scale = screenshot.image.width.toFloat() / screen.width(),
                    onMore = ::openSheet,
                    onGetDictionaries = ::openDictionaries,
                    onClose = onClose,
                )
            }
        }
        root.addView(view)
        return try {
            windows.addView(root, params())
            true
        } catch (e: RuntimeException) {
            Log.w(LookupSession.TAG, "overlay not shown", e)
            release()
            false
        }
    }

    // The picture is placed by screen pixels, which count from the left in every language
    @SuppressLint("RtlHardcoded")
    private fun params() = WindowManager.LayoutParams(
        screen.width() - free.left - free.right,
        screen.height() - free.bottom,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.OPAQUE,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        x = free.left
        y = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        // The picture is the screen itself: any window animation would show
        windowAnimations = 0
        title = "Verba lookup"
    }

    fun close() {
        release()
        try {
            windows.removeViewImmediate(root)
        } catch (e: IllegalArgumentException) {
            Log.w(LookupSession.TAG, "overlay was already gone", e)
        }
    }

    private fun release() {
        session.value?.close()
        scope.cancel()
        owner.stop()
    }

    /** The full sheet, with the word chosen: to edit it, pick the book or read the whole entry. */
    private fun openSheet(word: ChosenWord) {
        onClose()
        context.startActivity(
            Intent(context, CaptureActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .putExtra(Intent.EXTRA_TEXT, word.text)
                .putExtra(CaptureActivity.EXTRA_WORD_AT, word.range.first)
                .putExtra(CaptureActivity.EXTRA_SOURCE_APP, sourceApp)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
    }

    private fun openDictionaries() {
        onClose()
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_DICTIONARIES)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    /** Back closes the word first, then the overlay. */
    private fun back() {
        val current = session.value
        if (current?.uiState?.value?.word != null) current.closeWord() else onClose()
    }

    private inner class Root(context: Context) : FrameLayout(context) {
        private val backCallback = OnBackInvokedCallback { back() }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
            // In full-screen apps (readers) the bars stay hidden, as in the picture
            if (hiddenBars != 0) {
                windowInsetsController?.apply {
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(hiddenBars)
                }
            }
        }

        override fun onDetachedFromWindow() {
            findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(backCallback)
            super.onDetachedFromWindow()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    companion object {
        private const val WARM_UP_MS = 800L

        /** Composes the overlay once without showing it, see [LookupWarmUp]. */
        suspend fun warmUp(context: Context, windows: WindowManager) {
            val owner = Owner()
            owner.start()
            val view = ComposeView(ContextThemeWrapper(context, R.style.Theme_Verba))
            view.setViewTreeLifecycleOwner(owner)
            view.setViewTreeSavedStateRegistryOwner(owner)
            view.setContent { VerbaTheme { LookupWarmUp() } }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                alpha = 0f
                windowAnimations = 0
                title = "Verba warm-up"
            }
            windows.addView(view, params)
            try {
                delay(WARM_UP_MS)
            } finally {
                owner.stop()
                windows.removeViewImmediate(view)
            }
        }
    }

    /** Compose needs a lifecycle, which windows outside activities don't have. */
    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

        fun start() {
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}
