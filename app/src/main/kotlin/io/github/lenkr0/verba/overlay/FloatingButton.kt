package io.github.lenkr0.verba.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import io.github.lenkr0.verba.R
import io.github.lenkr0.verba.settings.ButtonPlace
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The small round button over other apps: tap to look up, drag to move. */
// Pixel positions on the screen count from the left in every language
@SuppressLint("ViewConstructor", "RtlHardcoded")
internal class FloatingButton(
    context: Context,
    private val windows: WindowManager,
    private val onTap: () -> Unit,
    private val onMoved: (ButtonPlace) -> Unit,
) : ImageView(context) {
    private val density = resources.displayMetrics.density
    private val size = (SIZE_DP * density).roundToInt()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var place = ButtonPlace()
    private var attached = false

    // The mark of the app icon
    private val letter = requireNotNull(context.getDrawable(R.drawable.ic_mark_letter)).mutate()
    private val dot = requireNotNull(context.getDrawable(R.drawable.ic_mark_dot)).mutate()

    private val params = WindowManager.LayoutParams(
        size,
        size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Verba button"
    }

    // Finger and window position when the drag began
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    init {
        setImageDrawable(LayerDrawable(arrayOf(letter, dot)))
        contentDescription = context.getString(R.string.overlay_button)
        setOnClickListener { onTap() }
    }

    /** Black on white or white on black, like the app. */
    fun style(eInk: Boolean, dark: Boolean) {
        val ink = when {
            eInk -> if (dark) Color.WHITE else Color.BLACK
            else -> if (dark) PAPER else INK
        }
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when {
                    eInk -> if (dark) Color.BLACK else Color.WHITE
                    else -> if (dark) INK else Color.WHITE
                },
            )
            val border = if (dark) BORDER_DARK else BORDER_LIGHT
            setStroke(((if (eInk) 2f else 1f) * density).roundToInt(), if (eInk) ink else border)
        }
        background = InsetDrawable(circle, (INSET_DP * density).roundToInt())
        // After the background, which brings its own padding
        val padding = (ICON_PADDING_DP * density).roundToInt()
        setPadding(padding, padding, padding, padding)
        letter.setTint(ink)
        dot.setTint(
            when {
                eInk -> ink
                dark -> MARKER_DARK
                else -> MARKER_LIGHT
            },
        )
        alpha = if (eInk) 1f else RESTING_ALPHA
    }

    /** Puts the button at its [place] of the current screen (also after turning the device). */
    fun moveTo(place: ButtonPlace) {
        this.place = place
        val area = area()
        params.x = if (place.right) area.right - size else area.left
        params.y = area.top + (place.height * (area.height() - size)).roundToInt()
        update()
    }

    /** The screen without system bars and camera cutout, whether or not the bars are hidden right now. */
    private fun area(): Rect {
        val metrics = windows.currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return Rect(
            bars.left,
            bars.top,
            metrics.bounds.width() - bars.right,
            metrics.bounds.height() - bars.bottom,
        )
    }

    fun show() {
        if (attached) return
        // Refused now and then (e.g. while the service is being connected): try again
        // with the next window change instead of crashing the service
        try {
            windows.addView(this, params)
            attached = true
        } catch (e: RuntimeException) {
            Log.w(LookupSession.TAG, "button not shown", e)
        }
    }

    fun hide() {
        if (!attached) return
        attached = false
        try {
            windows.removeViewImmediate(this)
        } catch (e: IllegalArgumentException) {
            Log.w(LookupSession.TAG, "button was already gone", e)
        }
    }

    private fun update() {
        if (attached) windows.updateViewLayout(this, params)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
                isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && hypot(dx, dy) > slop) {
                    dragging = true
                    isPressed = false
                }
                if (dragging) {
                    val area = area()
                    params.x = (startX + dx).roundToInt().coerceIn(area.left, area.right - size)
                    params.y = (startY + dy).roundToInt().coerceIn(area.top, area.bottom - size)
                    update()
                }
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                if (dragging) snap() else performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                if (dragging) snap()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun snap() {
        val area = area()
        val place = ButtonPlace(
            right = params.x + size / 2 > area.centerX(),
            height = (params.y - area.top).toFloat() / (area.height() - size).coerceAtLeast(1),
        )
        moveTo(place)
        onMoved(place)
    }

    private companion object {
        const val SIZE_DP = 52f
        const val INSET_DP = 4f
        const val ICON_PADDING_DP = 12f
        const val RESTING_ALPHA = 0.9f
        val INK = Color.rgb(0x12, 0x13, 0x15)
        val PAPER = Color.rgb(0xFA, 0xF9, 0xF6)
        val BORDER_LIGHT = Color.rgb(0xC7, 0xC7, 0xC4)
        val BORDER_DARK = Color.rgb(0x6A, 0x6C, 0x70)

        /** The amber of marked words. */
        val MARKER_LIGHT = Color.rgb(0xDB, 0x9E, 0x33)
        val MARKER_DARK = Color.rgb(0xF0, 0xC0, 0x69)
    }
}
