package com.alomessi.autoflow.accessibility

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Small non-touchable floating indicator used while a saved macro is being executed.
 */
class FloatingStatusOverlay(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: TextView? = null

    fun show(text: String) {
        remove()
        val bubble = TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 10f
            setTextColor(Color.argb(215, 255, 255, 255))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(115, 15, 23, 42))
                setStroke(dp(1), Color.argb(145, 250, 204, 21))
            }
            elevation = dp(8).toFloat()
        }

        val params = WindowManager.LayoutParams(
            dp(54),
            dp(54),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            y = dp(92)
            x = dp(14)
        }

        view = bubble
        windowManager.addView(bubble, params)
    }

    fun update(text: String) {
        view?.text = text
    }

    fun remove() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
    }

    private fun dp(value: Int): Int {
        return (value * context.resources.displayMetrics.density).roundToInt()
    }
}
