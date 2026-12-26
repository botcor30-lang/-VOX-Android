package com.botcore.vox

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Minimal black-and-white particle boot sequence. It never reports fake progress:
 * the final lock-up remains animated until the real initialization callback arrives.
 */
class VoxBootAnimationView(context: Context) : View(context) {
    var onFinished: (() -> Unit)? = null
    private val startedAt = SystemClock.elapsedRealtime()
    private var ready = false
    private var finishStartedAt = 0L
    private var finished = false
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 16_000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = 45
        maskFilter = android.graphics.BlurMaskFilter(5f, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        textSize = 42f * resources.displayMetrics.density
        letterSpacingCompat()
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(64, 151, 255)
        strokeWidth = 2f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }
    private val density = resources.displayMetrics.density
    private val particleCount = if (resources.configuration.smallestScreenWidthDp < 360) 125 else 210

    private fun Paint.letterSpacingCompat() { }

    fun markReady() {
        if (!ready) {
            ready = true
            // Do not cut the sequence off mid-transition.
            finishStartedAt = 0L
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)
        val now = SystemClock.elapsedRealtime()
        val elapsed = (now - startedAt) / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val scale = min(w, h) / 390f
        val dissolve = smooth((elapsed - 1.65f) / 1.35f)
        val vortex = smooth((elapsed - 2.45f) / 2.1f)
        val lockup = smooth((elapsed - 5.2f) / 1.1f)
        val textAlpha = (1f - dissolve).coerceIn(0f, 1f)
        val logoAlpha = lockup.coerceIn(0f, 1f)

        // The original wordmark dissolves into the same points that form the vortex.
        textPaint.textSize = 42f * density
        textPaint.alpha = (255f * textAlpha).toInt()
        canvas.drawText("VOX", cx, cy + 14f * scale, textPaint)

        val rotation = elapsed * 0.78f
        for (i in 0 until particleCount) {
            val seed = i.toFloat() / particleCount
            val angle = seed * (PI.toFloat() * 2f) * 5.0f + rotation * (0.65f + seed * 0.5f)
            val band = (i % 7) / 6f
            val radius = (20f + band * 82f) * scale
            val depth = sin(angle * 0.47f + seed * 19f)
            val ringX = cx + cos(angle) * radius * (1f + depth * 0.17f)
            val ringY = cy + sin(angle) * radius * 0.43f + depth * 17f * scale
            val startX = cx + (seed - 0.5f) * 118f * scale
            val startY = cy + sin(seed * 31f) * 21f * scale
            val x = startX + (ringX - startX) * vortex
            val y = startY + (ringY - startY) * vortex
            val finalRadius = (17f + band * 13f) * scale
            val finalAngle = angle * 0.42f + rotation * 0.18f
            val finalX = cx - 74f * scale + cos(finalAngle) * finalRadius
            val finalY = cy + sin(finalAngle) * finalRadius * 0.9f
            val px = x + (finalX - x) * lockup
            val py = y + (finalY - y) * lockup
            val alpha = (65f + (0.5f + 0.5f * sin(angle * 1.7f)) * 190f).toInt()
            val size = (0.65f + (i % 4) * 0.32f) * density
            dotPaint.alpha = alpha
            glowPaint.alpha = (alpha * 0.22f).toInt()
            canvas.drawCircle(px, py, size * 2.8f, glowPaint)
            canvas.drawCircle(px, py, size, dotPaint)
        }

        if (lockup > 0.01f) {
            textPaint.alpha = (255f * logoAlpha).toInt()
            textPaint.textSize = 39f * density
            canvas.drawText("VOX", cx + 31f * scale, cy + 13f * scale, textPaint)
            linePaint.alpha = (255f * logoAlpha).toInt()
            val lineWidth = 34f * scale
            canvas.drawLine(cx + 13f * scale, cy + 31f * scale, cx + 13f * scale + lineWidth, cy + 31f * scale, linePaint)
        }

        if (ready && elapsed >= 6.4f) {
            if (finishStartedAt == 0L) finishStartedAt = now
            val fade = ((now - finishStartedAt) / 620f).coerceIn(0f, 1f)
            alpha = 1f - fade
            if (fade >= 1f && !finished) {
                finished = true
                visibility = GONE
                onFinished?.invoke()
            }
        } else {
            alpha = 1f
        }
        if (!finished) postInvalidateOnAnimation()
    }

    private fun smooth(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}
