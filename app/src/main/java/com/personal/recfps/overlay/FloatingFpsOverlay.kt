package com.personal.recfps.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView

data class OverlayStyle(
    val textSizeSp: Float = 14f,
    val textColor: Int = Color.GREEN,
    val bgColor: Int = Color.argb(170, 15, 15, 15),
    val cornerRadiusDp: Float = 8f,
    val showLabel: Boolean = true
)

class FloatingFpsOverlay(
    private val context: Context,
    private var fpsSource: FpsSource
) {
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var badgeView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isShowing = false
    private var style = OverlayStyle()

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val fps = fpsSource.readFps()
            badgeView?.text = if (style.showLabel) "$fps FPS" else "$fps"
            mainHandler.postDelayed(this, 250L)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (isShowing) return

        val density = context.resources.displayMetrics.density
        val padH = (10 * density).toInt()
        val padV = (5 * density).toInt()

        val tv = TextView(context).apply {
            text = "60 FPS"
            typeface = Typeface.MONOSPACE
            setPadding(padH, padV, padH, padV)
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (24 * density).toInt()
            y = (80 * density).toInt()
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        tv.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(tv, params)
                    true
                }
                else -> false
            }
        }

        badgeView = tv
        layoutParams = params
        applyStyle(style)

        windowManager.addView(tv, params)
        isShowing = true
        mainHandler.post(updateRunnable)
    }

    fun applyStyle(newStyle: OverlayStyle) {
        style = newStyle
        val tv = badgeView ?: return
        val density = context.resources.displayMetrics.density
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.textSizeSp)
        tv.setTextColor(style.textColor)
        tv.background = GradientDrawable().apply {
            setColor(style.bgColor)
            cornerRadius = style.cornerRadiusDp * density
        }
    }

    fun setFpsSource(newSource: FpsSource) {
        fpsSource.close()
        fpsSource = newSource
    }

    fun hide() {
        if (!isShowing) return
        isShowing = false
        mainHandler.removeCallbacks(updateRunnable)
        badgeView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        badgeView = null
        layoutParams = null
    }
}
