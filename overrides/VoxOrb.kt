package com.botcore.vox

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.view.animation.LinearInterpolator

/**
 * Iridescent glass orb with a soft aura (the round button from the reference).
 *
 * Structure, outside in: aura (two offset glows, cool and warm) -> glass bezel -> colour body (conic cyan / azure /
 * violet / rose) -> glossy highlight -> edge shading. The colour body rotates slowly, but only while
 * [setSpinning] is on and the drawable is visible, so an idle or hidden orb costs nothing.
 */
class VoxOrbDrawable(private val aura: Boolean = true, private val spill: Boolean = false) : Drawable() {

    private val density = android.content.res.Resources.getSystem().displayMetrics.density
    private val auraCoolPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auraWarmPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bezelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(44, 255, 255, 255) }
    private val bezelRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * density }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyMatrix = Matrix()
    private var bodyShader: SweepGradient? = null

    private var cx = 0f
    private var cy = 0f
    private var halfSize = 0f
    private var auraR = 0f
    private var ringR = 0f
    private var orbR = 0f
    private var angle = 0f
    private var live = true
    private var spinWanted = false
    private var animator: ValueAnimator? = null
    private var alphaMul = 1f

    private val grayFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.12f) })

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        cx = bounds.exactCenterX()
        cy = bounds.exactCenterY()
        halfSize = minOf(bounds.width(), bounds.height()) / 2f
        if (halfSize <= 0f) return
        // spill: the orb fills its view and the aura is drawn outside it (the parent must not clip children).
        ringR = if (aura && !spill) halfSize * 0.64f else halfSize * 0.97f
        orbR = ringR * 0.80f
        auraR = if (spill) ringR * 1.5f else halfSize * 0.98f

        if (aura) {
            val r = auraR
            auraCoolPaint.shader = RadialGradient(cx + auraR * 0.16f, cy - auraR * 0.16f, r,
                intArrayOf(Color.argb(150, 96, 196, 255), Color.argb(70, 120, 150, 255), Color.argb(0, 120, 150, 255)),
                floatArrayOf(ringR / r * 0.7f, 0.62f, 1f), Shader.TileMode.CLAMP)
            auraWarmPaint.shader = RadialGradient(cx - auraR * 0.18f, cy + auraR * 0.2f, r,
                intArrayOf(Color.argb(120, 255, 130, 200), Color.argb(54, 210, 120, 255), Color.argb(0, 210, 120, 255)),
                floatArrayOf(ringR / r * 0.7f, 0.62f, 1f), Shader.TileMode.CLAMP)
        }
        bodyShader = SweepGradient(cx, cy,
            intArrayOf(Color.rgb(118, 226, 255), Color.rgb(74, 138, 255), Color.rgb(168, 112, 250), Color.rgb(255, 148, 214), Color.rgb(118, 226, 255)),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f))
        glossPaint.shader = RadialGradient(cx - orbR * 0.34f, cy - orbR * 0.46f, orbR * 0.95f,
            intArrayOf(Color.argb(200, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP)
        shadePaint.shader = RadialGradient(cx, cy, orbR,
            intArrayOf(Color.argb(0, 20, 30, 110), Color.argb(0, 20, 30, 110), Color.argb(96, 20, 30, 110)),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        bezelRim.shader = LinearGradient(0f, cy - ringR, 0f, cy + ringR,
            intArrayOf(Color.argb(210, 255, 255, 255), Color.argb(46, 255, 255, 255)), null, Shader.TileMode.CLAMP)
        applyRotation()
    }

    private fun applyRotation() {
        val shader = bodyShader ?: return
        bodyMatrix.reset()
        bodyMatrix.postRotate(angle, cx, cy)
        shader.setLocalMatrix(bodyMatrix)
        bodyPaint.shader = shader
    }

    override fun draw(canvas: Canvas) {
        if (halfSize <= 0f) return
        val a = (255 * alphaMul).toInt()
        if (aura && live) {
            val auraAlpha = if (spill) (a * 0.65f).toInt() else a
            auraCoolPaint.alpha = auraAlpha
            auraWarmPaint.alpha = auraAlpha
            canvas.drawCircle(cx, cy, auraR, auraCoolPaint)
            canvas.drawCircle(cx, cy, auraR, auraWarmPaint)
        }
        bezelFill.alpha = (44 * alphaMul).toInt()
        canvas.drawCircle(cx, cy, ringR, bezelFill)
        bodyPaint.alpha = a
        bodyPaint.colorFilter = if (live) null else grayFilter
        canvas.drawCircle(cx, cy, orbR, bodyPaint)
        shadePaint.alpha = a
        canvas.drawCircle(cx, cy, orbR, shadePaint)
        glossPaint.alpha = if (live) a else (a * 0.55f).toInt()
        canvas.drawCircle(cx, cy, orbR, glossPaint)
        bezelRim.alpha = a
        canvas.drawCircle(cx, cy, ringR - bezelRim.strokeWidth / 2f, bezelRim)
    }

    /** Colours: vivid when [on], desaturated and without aura when off (disabled controls). */
    fun setLive(on: Boolean) {
        if (live == on) return
        live = on
        invalidateSelf()
    }

    fun setSpinning(on: Boolean) {
        spinWanted = on
        if (on) startSpin() else { animator?.cancel(); animator = null }
    }

    private fun startSpin() {
        if (animator != null || !spinWanted || !isVisible) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 9000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                // The owning view is gone (screen rebuilt): stop instead of spinning for nobody.
                if (callback == null) { it.cancel(); animator = null; return@addUpdateListener }
                angle = it.animatedValue as Float; applyRotation(); invalidateSelf()
            }
            start()
        }
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible) { animator?.cancel(); animator = null } else if (spinWanted) startSpin()
        return changed
    }

    override fun setAlpha(alpha: Int) { alphaMul = alpha / 255f; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { invalidateSelf() }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
