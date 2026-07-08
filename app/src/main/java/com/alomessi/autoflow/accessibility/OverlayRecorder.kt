package com.alomessi.autoflow.accessibility

import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.alomessi.autoflow.data.MacroStep
import kotlin.math.abs
import kotlin.math.hypot

class OverlayRecorder(
    private val service: AutoFlowAccessibilityService,
    private val onStepCaptured: (MacroStep, () -> Unit) -> Unit,
    private val onStop: () -> Unit
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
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
    }

    fun updateCounter(count: Int) {
        stepCount = count
        counterView?.text = "الخطوات: $count"
    }

    private fun buildView(): FrameLayout {
        val frame = object : FrameLayout(service) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                handleTouch(event)
                return true
            }
        }.apply {
            setBackgroundColor(Color.argb(18, 250, 204, 21))
            isClickable = true
        }

        val controls = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20, 14, 20, 14)
            setBackgroundColor(Color.argb(235, 17, 24, 39))
            isClickable = true
        }

        val title = TextView(service).apply {
            text = "تسجيل AutoFlow"
            setTextColor(Color.WHITE)
            textSize = 15f
        }
        counterView = TextView(service).apply {
            text = "الخطوات: $stepCount"
            setTextColor(Color.rgb(250, 204, 21))
            textSize = 14f
            setPadding(28, 0, 28, 0)
        }
        val stopButton = Button(service).apply {
            text = "إيقاف وحفظ"
            setOnClickListener { onStop() }
        }

        controls.addView(title)
        controls.addView(counterView)
        controls.addView(stopButton)

        val controlParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = 40
        }
        frame.addView(controls, controlParams)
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
        runCatching { windowManager.removeView(existing) }
        onStepCaptured(step) {
            if (isTemporarilyHidden) {
                isTemporarilyHidden = false
                mainHandler.postDelayed({ show() }, 120L)
            }
        }
    }

    companion object {
        private const val TAP_DISTANCE_THRESHOLD = 45.0
    }
}
