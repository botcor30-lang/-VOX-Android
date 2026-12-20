package com.botcore.vox

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

class GoogleAiBorderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val colors = intArrayOf(
        Color.parseColor("#66747A"),
        Color.parseColor("#A9C6CC"),
        Color.parseColor("#D5E0E2"),
        Color.parseColor("#718A91"),
        Color.parseColor("#B7D4DA"),
        Color.parseColor("#66747A")
    )

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(5.5f)
        alpha = 95
        maskFilter = BlurMaskFilter(dp(6f), BlurMaskFilter.Blur.NORMAL)
    }

    private val path = Path()
    private val rect = RectF()
    private val gradientMatrix = Matrix()
    private var shader: SweepGradient? = null
    private var angleDeg = 0f
    private var isThinking = false

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            angleDeg = it.animatedValue as Float
            invalidate()
        }
    }

    fun setThinking(thinking: Boolean) {
        if (isThinking == thinking) return
        isThinking = thinking
        visibility = if (thinking) VISIBLE else GONE
        if (thinking) {
            if (!animator.isStarted) animator.start()
        } else {
            animator.cancel()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = dp(2f)
        rect.set(inset, inset, w - inset, h - inset)
        val radius = rect.height() / 2f
        path.reset()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)

        shader = SweepGradient(w / 2f, h / 2f, colors, null)
        borderPaint.shader = shader
        glowPaint.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        if (!isThinking || shader == null) return
        gradientMatrix.reset()
        gradientMatrix.setRotate(angleDeg, width / 2f, height / 2f)
        shader?.setLocalMatrix(gradientMatrix)

        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, borderPaint)
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}