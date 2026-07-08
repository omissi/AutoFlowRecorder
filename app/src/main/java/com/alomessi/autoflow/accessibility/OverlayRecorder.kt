package com.alomessi.autoflow.accessibility

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.alomessi.autoflow.data.MacroStep
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Full-screen transparent recorder layer + small floating circular status icon.
 *
 * Android does not allow reading raw touch coordinates behind another app without
 * an active accessibility/overlay capture layer. لذلك نستخدم طبقة شفافة جدًا لتسجيل
 * الإحداثيات، ثم نخفيها لحظة قصيرة ونرسل نفس الحركة للتطبيق الحقيقي عبر Accessibility.
 */
class OverlayRecorder(
    private val service: AutoFlowAccessibilityService,
    private val onStepCaptured: (MacroStep, () -> Unit) -> Unit,
    private val onStop: () -> Unit
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var root: FrameLayout? = null
    private var bubbleView: TextView? = null
    private var counterView: TextView? = null
    private var stepCount = 0
    private var isTemporarilyHidden = false

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastStepTime = 0L

    fun show() {
        if (root != null || isTemporarilyHidden) return

        val view = buildView()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        root = view
        windowManager.addView(view, params)
    }

    fun remove() {
        isTemporarilyHidden = false
        root?.let { existing -> runCatching { windowManager.removeView(existing) } }
        root = null
        bubbleView = null
        counterView = null
    }

    fun updateCounter(count: Int) {
        stepCount = count
        counterView?.text = count.toString()
        bubbleView?.text = "REC\n$count"
    }

    fun setDispatchingState(isDispatching: Boolean) {
        bubbleView?.text = if (isDispatching) "RUN\n$stepCount" else "REC\n$stepCount"
    }

    private fun buildView(): FrameLayout {
        val frame = object : FrameLayout(service) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                handleTouch(event)
                return true
            }
        }.apply {
            // Very low opacity: layer is active for recording but does not disturb the user visually.
            setBackgroundColor(Color.argb(3, 250, 204, 21))
            isClickable = true
            isFocusable = false
        }

        val bubble = TextView(service).apply {
            text = "REC\n$stepCount"
            gravity = Gravity.CENTER
            textSize = 10f
            setTextColor(Color.argb(215, 255, 255, 255))
            setPadding(0, 0, 0, 0)
            background = circularBackground(
                fill = Color.argb(125, 15, 23, 42),
                stroke = Color.argb(145, 250, 204, 21)
            )
            elevation = dp(8).toFloat()
            isClickable = true
            isFocusable = false
            setOnClickListener { onStop() }
        }
        bubbleView = bubble

        val count = TextView(service).apply {
            text = stepCount.toString()
            visibility = View.GONE
        }
        counterView = count

        val bubbleParams = FrameLayout.LayoutParams(dp(54), dp(54)).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(92)
            rightMargin = dp(14)
        }
        frame.addView(bubble, bubbleParams)
        frame.addView(count, FrameLayout.LayoutParams(1, 1))

        return frame
    }

    private fun handleTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                downTime = SystemClock.uptimeMillis()
            }

            MotionEvent.ACTION_UP -> {
                val upX = event.rawX
                val upY = event.rawY
                val now = SystemClock.uptimeMillis()
                val duration = (now - downTime).coerceAtLeast(50L)
                val distance = hypot((upX - downX).toDouble(), (upY - downY).toDouble())
                val delay = if (lastStepTime == 0L) 450L else (downTime - lastStepTime).coerceAtLeast(80L)
                lastStepTime = now

                val step = if (distance < TAP_DISTANCE_THRESHOLD) {
                    MacroStep(
                        type = MacroStep.TYPE_TAP,
                        startX = upX,
                        startY = upY,
                        endX = upX,
                        endY = upY,
                        durationMs = 70L,
                        delayBeforeMs = delay
                    )
                } else {
                    MacroStep(
                        type = MacroStep.TYPE_SWIPE,
                        startX = downX,
                        startY = downY,
                        endX = upX,
                        endY = upY,
                        durationMs = duration.coerceIn(120L, 1800L),
                        delayBeforeMs = delay
                    )
                }

                temporarilyHideAndDispatch(step)
            }
        }
    }

    private fun temporarilyHideAndDispatch(step: MacroStep) {
        val existing = root ?: return
        isTemporarilyHidden = true
        root = null
        setDispatchingState(true)
        runCatching { windowManager.removeView(existing) }

        onStepCaptured(step) {
            if (isTemporarilyHidden) {
                isTemporarilyHidden = false
                mainHandler.postDelayed({
                    show()
                    setDispatchingState(false)
                }, 90L)
            }
        }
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

    companion object {
        private const val TAP_DISTANCE_THRESHOLD = 45.0
    }
}
