package com.alomessi.autoflow.accessibility

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Small Accessibility overlay used only as a status/stop bubble.
 * It is not a full-screen overlay, so it does not block taps, swipes, or the keyboard.
 */
class FloatingStatusOverlay(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var onStop: (() -> Unit)? = null

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var moved = false

    fun show(text: String, onStop: (() -> Unit)? = null) {
        remove()
        this.onStop = onStop
        val bubble = TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 9f
            alpha = 0.60f
            setTextColor(Color.argb(225, 255, 255, 255))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(112, 15, 23, 42))
                setStroke(dp(1), Color.argb(150, 250, 204, 21))
            }
            elevation = dp(8).toFloat()
            setOnTouchListener { _, event -> handleTouch(event) }
        }

        val lp = WindowManager.LayoutParams(
            dp(46),
            dp(46),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            y = dp(86)
            x = dp(12)
        }

        view = bubble
        params = lp
        windowManager.addView(bubble, lp)
    }

    fun update(text: String) {
        view?.text = text
    }

    fun remove() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
        params = null
        onStop = null
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        val lp = params ?: return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initialX = lp.x
                initialY = lp.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - initialTouchX).roundToInt()
                val dy = (event.rawY - initialTouchY).roundToInt()
                if (abs(dx) > dp(5) || abs(dy) > dp(5)) moved = true
                lp.x = (initialX - dx).coerceAtLeast(0)
                lp.y = (initialY + dy).coerceAtLeast(0)
                view?.let { windowManager.updateViewLayout(it, lp) }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) onStop?.invoke()
                return true
            }
        }
        return true
    }

    private fun dp(value: Int): Int {
        return (value * context.resources.displayMetrics.density).roundToInt()
    }
}
