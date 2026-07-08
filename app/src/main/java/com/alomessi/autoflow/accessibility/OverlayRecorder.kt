package com.alomessi.autoflow.accessibility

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
 * Floating controller for recording.
 *
 * V5 لا يستخدم SYSTEM_ALERT_WINDOW ولا يضع طبقة شفافة على كامل الشاشة.
 * يستخدم TYPE_ACCESSIBILITY_OVERLAY كفقاعة صغيرة فقط؛ لذلك لا يحجب الكيبورد ولا يجمد
 * نقرات التطبيقات. الفقاعة تلتقط اللمس داخل حدودها فقط، ويمكن سحبها أو الضغط عليها للإيقاف.
 */
class OverlayRecorder(
    private val service: AutoFlowAccessibilityService,
    private val onStop: () -> Unit
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var bubbleView: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var moved = false

    fun show() {
        if (bubbleView != null) return

        val bubble = TextView(service).apply {
            text = "REC\n0"
            gravity = Gravity.CENTER
            textSize = 9f
            alpha = 0.68f
            setTextColor(Color.argb(225, 255, 255, 255))
            background = circularBackground(
                fill = Color.argb(120, 15, 23, 42),
                stroke = Color.argb(155, 250, 204, 21)
            )
            elevation = dp(8).toFloat()
            setOnTouchListener { _, event -> handleBubbleTouch(event) }
        }

        val layoutParams = WindowManager.LayoutParams(
            dp(46),
            dp(46),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(86)
        }

        bubbleView = bubble
        params = layoutParams
        windowManager.addView(bubble, layoutParams)
    }

    fun remove() {
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        params = null
    }

    fun updateCounter(count: Int) {
        bubbleView?.text = "REC\n$count"
    }

    private fun handleBubbleTouch(event: MotionEvent): Boolean {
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
                bubbleView?.let { windowManager.updateViewLayout(it, lp) }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) onStop()
                return true
            }
        }
        return true
    }

    private fun circularBackground(fill: Int, stroke: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun dp(value: Int): Int {
        return (value * service.resources.displayMetrics.density).roundToInt()
    }
}
