package com.botcore.vox

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.AbsSeekBar
import android.widget.AdapterView
import android.widget.CompoundButton
import android.widget.EditText

/**
 * VOX design system.
 *
 * Material kinds, from quietest to loudest:
 *  - MATTE:  default card surface. Frosted, almost no colour.
 *  - LIQUID: hero surfaces (selected model, active controls). Pearl iridescent rim.
 *  - DEEP:   overlays (drawer, sheets). Nearly opaque so text always keeps contrast.
 *  - ACCENT: primary action. Filled with the user's accent colour.
 *  - DANGER: destructive action.
 *  - PEARL:  no fill, only a pearl iridescent rim. For surfaces that keep their own colour (chat bubbles).
 *
 * All drawing objects are allocated once per size change, never per frame.
 */
enum class VoxMaterial { MATTE, LIQUID, DEEP, ACCENT, DANGER, PEARL }

object VoxColors {
    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun lighten(color: Int, amount: Float): Int {
        val a = amount.coerceIn(0f, 1f)
        return Color.argb(
            Color.alpha(color),
            (Color.red(color) + (255 - Color.red(color)) * a).toInt(),
            (Color.green(color) + (255 - Color.green(color)) * a).toInt(),
            (Color.blue(color) + (255 - Color.blue(color)) * a).toInt()
        )
    }
}

class VoxGlassDrawable(
    private val radius: Float,
    private val material: VoxMaterial = VoxMaterial.MATTE,
    private val tint: Int = Color.rgb(170, 207, 207),
    private val strokeWidth: Float = 1f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = this@VoxGlassDrawable.strokeWidth }
    private val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = this@VoxGlassDrawable.strokeWidth }
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(30, 255, 255, 255) }
    private val box = RectF()
    private val rim = RectF()
    private val sheen = RectF()
    private val clip = Path()
    private var effectiveRadius = radius
    private var pressedState = false
    private val hasIris = material == VoxMaterial.LIQUID || material == VoxMaterial.PEARL

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        box.set(bounds)
        val half = strokeWidth / 2f
        rim.set(box.left + half, box.top + half, box.right - half, box.bottom - half)
        effectiveRadius = radius.coerceAtMost(minOf(box.width(), box.height()) / 2f)
        clip.reset()
        clip.addRoundRect(box, effectiveRadius, effectiveRadius, Path.Direction.CW)
        sheen.set(box.left, box.top, box.right, box.top + box.height() * 0.5f)
        buildShaders()
    }

    private fun buildShaders() {
        if (box.width() <= 0f || box.height() <= 0f) return
        val fill: IntArray
        val rimColors: IntArray
        val sheenAlpha: Int
        when (material) {
            VoxMaterial.MATTE -> {
                fill = intArrayOf(Color.argb(34, 255, 255, 255), Color.argb(12, 170, 180, 188))
                rimColors = intArrayOf(Color.argb(84, 240, 246, 250), Color.argb(26, 210, 220, 226))
                sheenAlpha = 16
            }
            VoxMaterial.LIQUID -> {
                fill = intArrayOf(Color.argb(74, 238, 246, 250), Color.argb(40, 140, 158, 168), Color.argb(26, 60, 70, 76))
                rimColors = intArrayOf(Color.argb(130, 255, 255, 255), Color.argb(44, 200, 214, 222))
                sheenAlpha = 30
            }
            VoxMaterial.DEEP -> {
                fill = intArrayOf(Color.argb(236, 25, 28, 34), Color.argb(242, 14, 16, 21))
                rimColors = intArrayOf(Color.argb(70, 235, 242, 247), Color.argb(30, 200, 210, 216))
                sheenAlpha = 10
            }
            VoxMaterial.ACCENT -> {
                fill = intArrayOf(VoxColors.withAlpha(VoxColors.lighten(tint, 0.10f), 128), VoxColors.withAlpha(tint, 62))
                rimColors = intArrayOf(VoxColors.withAlpha(VoxColors.lighten(tint, 0.55f), 200), VoxColors.withAlpha(tint, 74))
                sheenAlpha = 34
            }
            VoxMaterial.PEARL -> {
                fill = intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(0, 255, 255, 255))
                rimColors = intArrayOf(Color.argb(120, 255, 255, 255), Color.argb(38, 210, 220, 226))
                sheenAlpha = 14
            }
            VoxMaterial.DANGER -> {
                fill = intArrayOf(Color.argb(104, 222, 92, 92), Color.argb(50, 190, 70, 70))
                rimColors = intArrayOf(Color.argb(190, 255, 150, 150), Color.argb(70, 220, 90, 90))
                sheenAlpha = 22
            }
        }
        fillPaint.shader = LinearGradient(0f, box.top, 0f, box.bottom, fill, null, Shader.TileMode.CLAMP)
        rimPaint.shader = LinearGradient(0f, box.top, 0f, box.bottom, rimColors, null, Shader.TileMode.CLAMP)
        sheenPaint.shader = LinearGradient(
            0f, box.top, 0f, sheen.bottom,
            intArrayOf(Color.argb(sheenAlpha, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP
        )
        if (hasIris) {
            // Pearl iridescence: pale teal, rose, champagne, ice. Kept at low alpha so it reads as a reflection.
            irisPaint.shader = LinearGradient(
                box.left, 0f, box.right, 0f,
                intArrayOf(
                    Color.argb(0, 255, 255, 255),
                    Color.argb(78, 176, 232, 226),
                    Color.argb(72, 246, 208, 226),
                    Color.argb(72, 255, 236, 196),
                    Color.argb(78, 200, 226, 246),
                    Color.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.18f, 0.45f, 0.72f, 0.92f, 1f), Shader.TileMode.CLAMP
            )
        }
    }

    override fun draw(canvas: Canvas) {
        if (box.width() <= 0f || box.height() <= 0f) return
        val r = effectiveRadius
        canvas.drawRoundRect(box, r, r, fillPaint)
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawRect(sheen, sheenPaint)
        canvas.restore()
        if (pressedState) canvas.drawRoundRect(box, r, r, pressPaint)
        val rr = (r - strokeWidth / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(rim, rr, rr, rimPaint)
        if (hasIris) canvas.drawRoundRect(rim, rr, rr, irisPaint)
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        val nowPressed = state.contains(android.R.attr.state_pressed)
        if (nowPressed == pressedState) return false
        pressedState = nowPressed
        invalidateSelf()
        return true
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, effectiveRadius)
        outline.alpha = if (material == VoxMaterial.DEEP) 1f else 0.55f
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        sheenPaint.alpha = alpha
        rimPaint.alpha = alpha
        irisPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        sheenPaint.colorFilter = colorFilter
        rimPaint.colorFilter = colorFilter
        irisPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Motion language: short, decelerating, never bouncy beyond a small overshoot on confirmation. */
object VoxMotion {
    val emphasized = PathInterpolator(0.2f, 0f, 0f, 1f)

    private class PressTouch : View.OnTouchListener {
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (!v.isEnabled) return false
            val wide = v.width > v.resources.displayMetrics.density * 220f
            val pressed = if (wide) 0.986f else 0.95f
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(pressed).scaleY(pressed)
                    .setDuration(90L).setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(240L).setInterpolator(OvershootInterpolator(1.5f)).start()
            }
            return false
        }
    }

    /** Adds a press response to every clickable view in the tree that does not have one yet. */
    fun decorate(root: View) {
        if (root is ViewGroup) for (i in 0 until root.childCount) decorate(root.getChildAt(i))
        if (root.getTag(R.id.vx_press) != null) return
        if (root is EditText || root is AbsSeekBar || root is CompoundButton || root is AdapterView<*>) return
        if (!root.hasOnClickListeners()) return
        root.setTag(R.id.vx_press, true)
        root.setOnTouchListener(PressTouch())
    }

    /** Staggered entrance for the first few children of a screen. Uses ObjectAnimator so no start delay leaks into later animate() calls. */
    fun reveal(parent: ViewGroup, maxItems: Int = 8, stepMs: Long = 36L) {
        val density = parent.resources.displayMetrics.density
        val count = minOf(parent.childCount, maxItems)
        for (i in 0 until count) {
            val child = parent.getChildAt(i)
            child.alpha = 0f
            child.translationY = 14f * density
            ObjectAnimator.ofPropertyValuesHolder(
                child,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0f, 1f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 14f * density, 0f)
            ).apply {
                startDelay = i * stepMs
                duration = 320L
                interpolator = emphasized
                start()
            }
        }
    }

    /** One-shot entrance for a single view, e.g. a freshly added chat bubble. */
    fun enter(view: View, delayMs: Long = 0L) {
        val density = view.resources.displayMetrics.density
        view.alpha = 0f
        view.translationY = 12f * density
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.ALPHA, 0f, 1f),
            PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 12f * density, 0f),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.97f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.97f, 1f)
        ).apply { startDelay = delayMs; duration = 340L; interpolator = emphasized; start() }
    }

    /** Confirmation pulse: a quick squash and settle. */
    fun pop(view: View) {
        view.animate().cancel()
        view.scaleX = 0.9f
        view.scaleY = 0.9f
        view.animate().scaleX(1f).scaleY(1f).setDuration(340L).setInterpolator(OvershootInterpolator(2.2f)).start()
    }

    /** Collapses a row out of a list (fade, slide, shrink height) and then runs [onEnd]. */
    fun collapse(view: View, onEnd: () -> Unit) {
        val startHeight = view.height
        if (startHeight <= 0 || view.parent == null) { onEnd(); return }
        view.animate().alpha(0f).translationX(-26f * view.resources.displayMetrics.density)
            .setDuration(200L).setInterpolator(LinearInterpolator()).start()
        ValueAnimator.ofInt(startHeight, 0).apply {
            duration = 260L
            startDelay = 90L
            interpolator = emphasized
            addUpdateListener {
                val lp = view.layoutParams
                lp.height = it.animatedValue as Int
                view.layoutParams = lp
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { onEnd() }
            })
            start()
        }
    }
}

/**
 * Thin progress bar with a soft travelling highlight. The highlight animates only while a job is
 * actually in progress and the view is attached, so an idle screen costs nothing.
 */
class VoxGlowBar(context: Context, private var tint: Int) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(36, 255, 255, 255) }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val fillBox = RectF()
    private val shineMatrix = Matrix()
    private var shineShader: LinearGradient? = null
    private var shineWidth = 0f
    private var shift = 0f
    private var animator: ValueAnimator? = null

    var progress: Int = 0
        set(value) {
            val next = value.coerceIn(0, 100)
            if (next == field) return
            field = next
            updateShine()
            invalidate()
        }

    fun setTint(color: Int) { tint = color; onSizeChanged(width, height, width, height); invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        fillPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(VoxColors.withAlpha(tint, 190), VoxColors.lighten(VoxColors.withAlpha(tint, 255), 0.45f)),
            null, Shader.TileMode.CLAMP
        )
        shineWidth = w * 0.32f
        shineShader = LinearGradient(
            0f, 0f, shineWidth, 0f,
            intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(96, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null, Shader.TileMode.CLAMP
        )
        shinePaint.shader = shineShader
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); updateShine() }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun updateShine() {
        val running = progress in 1..99 && isAttachedToWindow
        if (running && animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1500L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { shift = it.animatedFraction; invalidate() }
                start()
            }
        } else if (!running && animator != null) {
            animator?.cancel()
            animator = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h / 2f
        box.set(0f, 0f, w, h)
        canvas.drawRoundRect(box, r, r, trackPaint)
        if (progress <= 0) return
        fillBox.set(0f, 0f, (w * progress / 100f).coerceAtLeast(h), h)
        canvas.drawRoundRect(fillBox, r, r, fillPaint)
        val shader = shineShader ?: return
        if (animator != null) {
            canvas.save()
            canvas.clipRect(fillBox)
            shineMatrix.setTranslate(-shineWidth + (fillBox.width() + shineWidth) * shift, 0f)
            shader.setLocalMatrix(shineMatrix)
            canvas.drawRoundRect(fillBox, r, r, shinePaint)
            canvas.restore()
        }
    }
}
