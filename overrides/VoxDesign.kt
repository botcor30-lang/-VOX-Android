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
import android.graphics.SweepGradient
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

    fun darken(color: Int, amount: Float): Int {
        val k = 1f - amount.coerceIn(0f, 1f)
        return Color.argb(Color.alpha(color), (Color.red(color) * k).toInt(), (Color.green(color) * k).toInt(), (Color.blue(color) * k).toInt())
    }

    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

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

/**
 * Liquid glass surface, modelled on the iOS 26 reference:
 *  - a lens body that is lighter at the top and bottom edges and clearer in the middle,
 *  - a rim that catches light at the top-left and bottom-right (angular sweep, so pills and circles read the same),
 *  - a few soft rings inside the rim that fake glass thickness,
 *  - tiny chromatic flecks on the bright points of the rim (pearl iridescence),
 *  - optional travelling light on the rim ([setSweep]) and a liquid fill that rises while a primary surface is pressed.
 * Everything is allocated on size change; draw() creates nothing.
 */
class VoxGlassDrawable(
    private val radius: Float,
    private val material: VoxMaterial = VoxMaterial.MATTE,
    private val tint: Int = Color.rgb(170, 207, 207),
    strokeOverride: Float = 0f,
    private val iridescent: Boolean = material == VoxMaterial.LIQUID || material == VoxMaterial.PEARL,
    private val chevron: Boolean = false
) : Drawable() {

    private class Look(val fill: IntArray, val bright: Int, val dim: Int, val band: Int, val sheen: Int)

    private val density = android.content.res.Resources.getSystem().displayMetrics.density
    private val stroke = if (strokeOverride > 1.5f) strokeOverride else 1.15f * density
    private val look: Look = when (material) {
        VoxMaterial.MATTE -> Look(intArrayOf(Color.argb(40, 255, 255, 255), Color.argb(12, 255, 255, 255), Color.argb(24, 205, 214, 222)),
            Color.argb(170, 244, 248, 252), Color.argb(40, 214, 222, 228), 30, 14)
        VoxMaterial.LIQUID -> Look(intArrayOf(Color.argb(78, 240, 247, 252), Color.argb(26, 150, 165, 175), Color.argb(44, 210, 222, 230)),
            Color.argb(225, 255, 255, 255), Color.argb(56, 205, 216, 224), 48, 26)
        VoxMaterial.DEEP -> Look(intArrayOf(Color.argb(238, 28, 31, 38), Color.argb(240, 17, 19, 25), Color.argb(244, 22, 25, 31)),
            Color.argb(120, 235, 242, 247), Color.argb(34, 200, 210, 216), 18, 8)
        VoxMaterial.ACCENT -> Look(intArrayOf(VoxColors.withAlpha(VoxColors.lighten(tint, 0.22f), 178), VoxColors.withAlpha(tint, 104), VoxColors.withAlpha(VoxColors.darken(tint, 0.1f), 146)),
            VoxColors.withAlpha(VoxColors.lighten(tint, 0.7f), 235), VoxColors.withAlpha(tint, 90), 44, 34)
        VoxMaterial.DANGER -> Look(intArrayOf(Color.argb(150, 232, 110, 110), Color.argb(80, 190, 70, 70), Color.argb(110, 200, 80, 80)),
            Color.argb(230, 255, 170, 170), Color.argb(80, 220, 90, 90), 36, 24)
        VoxMaterial.PEARL -> Look(intArrayOf(0, 0, 0), Color.argb(200, 255, 255, 255), Color.argb(46, 210, 220, 226), 0, 12)
    }
    private val inkTint: Int? = when (material) {
        VoxMaterial.ACCENT -> tint
        VoxMaterial.DANGER -> Color.rgb(222, 92, 92)
        else -> null
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke * 1.15f }
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(30, 255, 255, 255) }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val inkEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = Color.argb(120, 255, 255, 255) }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * density; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.argb(200, 235, 240, 244) }

    private val box = RectF()
    private val rim = RectF()
    private val sheen = RectF()
    private val bandRect = RectF()
    private val clip = Path()
    private val inkPath = Path()
    private val chevronPath = Path()
    private val rimMatrix = Matrix()
    private var rimShader: SweepGradient? = null
    private var irisShader: SweepGradient? = null
    private var effectiveRadius = radius
    private var pressedState = false
    private var alphaMul = 1f

    private var sweepAngle = 0f
    private var sweepWanted = false
    private var sweepAnimator: ValueAnimator? = null
    private var inkLevel = 0f
    private var inkAlpha = 0f
    private var inkAnimator: ValueAnimator? = null

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        box.set(bounds)
        val half = stroke / 2f
        rim.set(box.left + half, box.top + half, box.right - half, box.bottom - half)
        effectiveRadius = radius.coerceAtMost(minOf(box.width(), box.height()) / 2f)
        clip.reset()
        clip.addRoundRect(box, effectiveRadius, effectiveRadius, Path.Direction.CW)
        sheen.set(box.left, box.top, box.right, box.top + box.height() * 0.46f)
        buildShaders()
    }

    private fun buildShaders() {
        val w = box.width()
        val h = box.height()
        if (w <= 0f || h <= 0f) return
        fillPaint.shader = LinearGradient(0f, box.top, 0f, box.bottom, look.fill, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        sheenPaint.shader = LinearGradient(0f, box.top, 0f, sheen.bottom,
            intArrayOf(Color.argb(look.sheen, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, Shader.TileMode.CLAMP)
        bandPaint.shader = LinearGradient(0f, box.top, 0f, box.bottom,
            intArrayOf(Color.argb(255, 255, 255, 255), Color.argb(70, 255, 255, 255)), null, Shader.TileMode.CLAMP)
        bandPaint.strokeWidth = minOf(h * 0.07f, 2.2f * density) * 1.15f

        val cx = box.centerX()
        val cy = box.centerY()
        val mid = VoxColors.mix(look.bright, look.dim, 0.5f)
        // 0° is 3 o'clock and angles grow clockwise: 45° is bottom-right, 225° is top-left.
        rimShader = SweepGradient(cx, cy, intArrayOf(mid, look.bright, look.dim, look.bright, look.dim, mid),
            floatArrayOf(0f, 0.125f, 0.375f, 0.625f, 0.875f, 1f))
        rimPaint.shader = rimShader
        if (iridescent) {
            val none = Color.argb(0, 255, 255, 255)
            val rose = Color.argb(170, 255, 168, 224)
            val cyan = Color.argb(170, 150, 232, 255)
            val gold = Color.argb(110, 255, 232, 168)
            irisShader = SweepGradient(cx, cy,
                intArrayOf(none, none, rose, none, none, none, cyan, none, none, gold, none, none),
                floatArrayOf(0f, 0.08f, 0.125f, 0.17f, 0.5f, 0.57f, 0.625f, 0.68f, 0.8f, 0.875f, 0.93f, 1f))
            irisPaint.shader = irisShader
        }
        if (inkTint != null) {
            inkPaint.shader = LinearGradient(0f, box.top, 0f, box.bottom,
                intArrayOf(VoxColors.withAlpha(VoxColors.lighten(inkTint, 0.7f), 235), VoxColors.withAlpha(inkTint, 215), VoxColors.withAlpha(VoxColors.darken(inkTint, 0.25f), 240)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        updateRimMatrix()
        if (chevron) {
            val r = box.right - 18f * density
            val y = box.centerY()
            chevronPath.reset()
            chevronPath.moveTo(r - 4.5f * density, y - 2.2f * density)
            chevronPath.lineTo(r, y + 2.4f * density)
            chevronPath.lineTo(r + 4.5f * density, y - 2.2f * density)
        }
    }

    // The sweep is computed in a circle and stretched over the pill, so caps and corners light up the same way on any shape.
    private fun updateRimMatrix() {
        val h = box.height()
        if (h <= 0f) return
        rimMatrix.reset()
        rimMatrix.postRotate(sweepAngle, box.centerX(), box.centerY())
        rimMatrix.postScale(box.width() / h, 1f, box.centerX(), box.centerY())
        rimShader?.setLocalMatrix(rimMatrix)
        irisShader?.setLocalMatrix(rimMatrix)
        rimPaint.shader = rimShader
        irisPaint.shader = irisShader
    }

    override fun draw(canvas: Canvas) {
        if (box.width() <= 0f || box.height() <= 0f) return
        val r = effectiveRadius
        fillPaint.alpha = (255 * alphaMul).toInt()
        canvas.drawRoundRect(box, r, r, fillPaint)
        canvas.save()
        canvas.clipPath(clip)
        sheenPaint.alpha = (255 * alphaMul).toInt()
        canvas.drawRect(sheen, sheenPaint)
        if (look.band > 0) {
            val step = minOf(box.height() * 0.07f, 2.2f * density)
            val factors = floatArrayOf(1f, 0.55f, 0.25f)
            for (k in 0..2) {
                val inset = stroke + step * (k + 0.5f)
                bandRect.set(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset)
                if (bandRect.width() <= 0f || bandRect.height() <= 0f) break
                val rr = (r - inset).coerceAtLeast(0f)
                bandPaint.alpha = (look.band * factors[k] * alphaMul).toInt()
                canvas.drawRoundRect(bandRect, rr, rr, bandPaint)
            }
        }
        drawInk(canvas)
        canvas.restore()
        if (pressedState) canvas.drawRoundRect(box, r, r, pressPaint)
        val rr = (r - stroke / 2f).coerceAtLeast(0f)
        rimPaint.alpha = (255 * alphaMul).toInt()
        canvas.drawRoundRect(rim, rr, rr, rimPaint)
        if (iridescent) {
            irisPaint.alpha = (255 * alphaMul).toInt()
            canvas.drawRoundRect(rim, rr, rr, irisPaint)
        }
        if (chevron) canvas.drawPath(chevronPath, chevronPaint)
    }

    private fun drawInk(canvas: Canvas) {
        if (inkTint == null || inkAlpha <= 0.01f || inkLevel <= 0.001f) return
        val w = box.width()
        val h = box.height()
        val amp = h * 0.07f
        val level = box.bottom - (h + amp * 2f) * inkLevel
        val k = (2.0 * Math.PI / (w * 0.9f)).toFloat()
        val phase = inkLevel * 14f
        val step = maxOf(6f, w / 48f)
        inkPath.reset()
        inkPath.moveTo(box.left, box.bottom)
        var x = 0f
        while (x <= w) {
            val y = level + amp * Math.sin((k * x + phase).toDouble()).toFloat() + amp * 0.45f * Math.sin((2.3f * k * x - phase * 1.3f).toDouble()).toFloat()
            if (x == 0f) inkPath.lineTo(box.left, y) else inkPath.lineTo(box.left + x, y)
            x += step
        }
        inkPath.lineTo(box.right, box.bottom)
        inkPath.close()
        inkPaint.alpha = (255 * inkAlpha * alphaMul).toInt()
        canvas.drawPath(inkPath, inkPaint)
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        val nowPressed = state.contains(android.R.attr.state_pressed)
        if (nowPressed == pressedState) return false
        pressedState = nowPressed
        if (inkTint != null) { if (nowPressed) startInk() else releaseInk() }
        invalidateSelf()
        return true
    }

    private fun startInk() {
        inkAnimator?.cancel()
        inkAlpha = 1f
        inkAnimator = ValueAnimator.ofFloat(inkLevel, 1f).apply {
            duration = ((1f - inkLevel) * 520f + 60f).toLong()
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { inkLevel = it.animatedValue as Float; invalidateSelf() }
            start()
        }
    }

    private fun releaseInk() {
        inkAnimator?.cancel()
        inkAnimator = ValueAnimator.ofFloat(inkAlpha, 0f).apply {
            duration = 340L
            addUpdateListener { inkAlpha = it.animatedValue as Float; invalidateSelf() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { inkLevel = 0f }
            })
            start()
        }
    }

    /** Light travels around the rim. Use while an input is focused or an answer is being generated, never permanently. */
    fun setSweep(active: Boolean) {
        sweepWanted = active
        if (active) startSweep() else {
            sweepAnimator?.cancel()
            sweepAnimator = null
            sweepAngle = 0f
            updateRimMatrix()
            invalidateSelf()
        }
    }

    private fun startSweep() {
        if (sweepAnimator != null || !sweepWanted || !isVisible) return
        sweepAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 3400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                if (callback == null) { it.cancel(); sweepAnimator = null; return@addUpdateListener }
                sweepAngle = it.animatedValue as Float; updateRimMatrix(); invalidateSelf()
            }
            start()
        }
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible) {
            sweepAnimator?.cancel(); sweepAnimator = null
            inkAnimator?.cancel(); inkAnimator = null
            inkLevel = 0f; inkAlpha = 0f
        } else if (sweepWanted) startSweep()
        return changed
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, effectiveRadius)
        outline.alpha = if (material == VoxMaterial.DEEP) 1f else 0.55f
    }

    override fun setAlpha(alpha: Int) {
        alphaMul = alpha / 255f
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        sheenPaint.colorFilter = colorFilter
        rimPaint.colorFilter = colorFilter
        irisPaint.colorFilter = colorFilter
        bandPaint.colorFilter = colorFilter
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
