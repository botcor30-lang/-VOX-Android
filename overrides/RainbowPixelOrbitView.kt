package com.botcore.vox

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class RainbowPixelOrbitView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var angle = 0f
    private var orbitEnabled = true
    private var active = false
    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1900L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            angle = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        visibility = GONE
    }

    fun setOrbitEnabled(enabled: Boolean) {
        orbitEnabled = enabled
        if (!enabled) setActive(false)
    }

    fun setActive(value: Boolean) {
        active = value && orbitEnabled
        visibility = if (active) VISIBLE else GONE
        if (active) {
            if (!animator.isStarted) animator.start()
        } else {
            animator.cancel()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active || !orbitEnabled) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) * 0.39f
        val base = Math.toRadians(angle.toDouble())
        for (i in 5 downTo 0) {
            val a = base - i * 0.20
            val x = cx + cos(a).toFloat() * radius
            val y = cy + sin(a).toFloat() * radius
            val hue = ((angle - i * 34f) % 360f + 360f) % 360f
            val alpha = (255 - i * 30).coerceIn(70, 255)
            paint.color = Color.HSVToColor(alpha, floatArrayOf(hue, 0.78f, 1f))
            val size = (resources.displayMetrics.density * (if (i == 0) 4.5f else 3.2f - i * 0.22f)).coerceAtLeast(1f)
            val rect = RectF(x - size / 2f, y - size / 2f, x + size / 2f, y + size / 2f)
            if (i == 0) paint.setShadowLayer(size * 1.8f, 0f, 0f, paint.color) else paint.clearShadowLayer()
            canvas.drawRoundRect(rect, size * 0.22f, size * 0.22f, paint)
        }
        paint.clearShadowLayer()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}