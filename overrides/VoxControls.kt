package com.botcore.vox

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

private val DENSITY get() = android.content.res.Resources.getSystem().displayMetrics.density

/** Round pearl handle for sliders and switches. When [checked] is true it gets a faint iridescent ring. */
class VoxPearlThumb(private val sizeDp: Float, private val withRing: Boolean = false) : Drawable() {
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * DENSITY }
    private var checked = false

    override fun getIntrinsicWidth() = (sizeDp * DENSITY).toInt()
    override fun getIntrinsicHeight() = (sizeDp * DENSITY).toInt()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val r = minOf(bounds.width(), bounds.height()) / 2f
        body.shader = RadialGradient(bounds.exactCenterX() - r * 0.3f, bounds.exactCenterY() - r * 0.4f, r * 1.5f,
            intArrayOf(Color.rgb(255, 255, 255), Color.rgb(226, 234, 240), Color.rgb(176, 188, 198)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        ring.shader = android.graphics.SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(),
            intArrayOf(Color.rgb(140, 230, 255), Color.rgb(255, 150, 214), Color.rgb(255, 232, 170), Color.rgb(140, 230, 255)), null)
    }

    override fun draw(canvas: Canvas) {
        val r = minOf(bounds.width(), bounds.height()) / 2f - 1.5f * DENSITY
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        canvas.drawCircle(cx, cy + 1.2f * DENSITY, r, shadow)
        canvas.drawCircle(cx, cy, r, body)
        if (withRing && checked) canvas.drawCircle(cx, cy, r, ring)
    }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val now = state.contains(android.R.attr.state_checked)
        if (now == checked) return false
        checked = now
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) { body.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { body.colorFilter = colorFilter }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Pill track for the switch: frosted when off, filled with the accent when on. */
class VoxSwitchTrack(private val accent: Int) : Drawable() {
    private val off = VoxGlassDrawable(40f * DENSITY, VoxMaterial.MATTE, accent)
    private val on = VoxGlassDrawable(40f * DENSITY, VoxMaterial.ACCENT, accent)
    private var checked = false

    override fun getIntrinsicWidth() = (50 * DENSITY).toInt()
    override fun getIntrinsicHeight() = (30 * DENSITY).toInt()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        off.bounds = bounds
        on.bounds = bounds
    }

    override fun draw(canvas: Canvas) { if (checked) on.draw(canvas) else off.draw(canvas) }
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val now = state.contains(android.R.attr.state_checked)
        if (now == checked) return false
        checked = now
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) { off.alpha = alpha; on.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { off.colorFilter = colorFilter; on.colorFilter = colorFilter }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Rounded checkbox: glass square, accent fill and a check mark when ticked. */
class VoxCheckDrawable(private val accent: Int) : Drawable() {
    private val glass = VoxGlassDrawable(8f * DENSITY, VoxMaterial.MATTE, accent)
    private val filled = VoxGlassDrawable(8f * DENSITY, VoxMaterial.ACCENT, accent)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f * DENSITY; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
    }
    private val path = Path()
    private var checked = false

    override fun getIntrinsicWidth() = (24 * DENSITY).toInt()
    override fun getIntrinsicHeight() = (24 * DENSITY).toInt()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val inset = (2 * DENSITY).toInt()
        val inner = Rect(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
        glass.bounds = inner
        filled.bounds = inner
        path.reset()
        val w = inner.width().toFloat()
        val h = inner.height().toFloat()
        path.moveTo(inner.left + w * 0.27f, inner.top + h * 0.53f)
        path.lineTo(inner.left + w * 0.44f, inner.top + h * 0.70f)
        path.lineTo(inner.left + w * 0.75f, inner.top + h * 0.32f)
    }

    override fun draw(canvas: Canvas) {
        if (checked) { filled.draw(canvas); canvas.drawPath(path, mark) } else glass.draw(canvas)
    }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val now = state.contains(android.R.attr.state_checked)
        if (now == checked) return false
        checked = now
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) { glass.alpha = alpha; filled.alpha = alpha; mark.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Restyles stock widgets that are already on screen, once each. Screens do not need to know about it:
 * the Activity runs it over the freshly built body, so every slider, switch, checkbox, dropdown and text
 * field in the app speaks the same material language.
 */
object VoxControls {
    fun restyle(root: View, accent: Int, white: Int, muted: Int) {
        if (root is ViewGroup) for (i in 0 until root.childCount) restyle(root.getChildAt(i), accent, white, muted)
        if (root.getTag(R.id.vx_styled) != null) return
        when (root) {
            is SeekBar -> { root.setTag(R.id.vx_styled, true); styleSeek(root, accent) }
            is Switch -> { root.setTag(R.id.vx_styled, true); styleSwitch(root, accent) }
            is CheckBox -> { root.setTag(R.id.vx_styled, true); styleCheck(root, accent) }
            is Spinner -> { root.setTag(R.id.vx_styled, true); styleSpinner(root, accent) }
            is EditText -> {
                val bg = root.background
                // Fields that already carry a VOX surface (or are deliberately transparent) keep it.
                if (bg is VoxGlassDrawable || (bg is ColorDrawable && bg.alpha == 0)) return
                root.setTag(R.id.vx_styled, true)
                styleField(root, accent, white, muted)
            }
        }
    }

    private fun dp(v: Float) = (v * DENSITY).toInt()

    private fun styleSeek(seek: SeekBar, accent: Int) {
        val track = GradientDrawable().apply {
            cornerRadius = dp(4f).toFloat()
            setColor(Color.argb(46, 255, 255, 255))
            setSize(-1, dp(4f))
        }
        val fill = ClipDrawable(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(VoxColors.withAlpha(accent, 210), VoxColors.lighten(VoxColors.withAlpha(accent, 255), 0.5f))).apply {
            cornerRadius = dp(4f).toFloat()
            setSize(-1, dp(4f))
        }, Gravity.START, ClipDrawable.HORIZONTAL)
        val layers = LayerDrawable(arrayOf(track, fill)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        seek.progressTintList = null
        seek.progressBackgroundTintList = null
        seek.thumbTintList = null
        seek.progressDrawable = layers
        seek.thumb = VoxPearlThumb(24f)
        seek.splitTrack = false
        seek.setPadding(dp(14f), seek.paddingTop, dp(14f), seek.paddingBottom)
    }

    private fun styleSwitch(sw: Switch, accent: Int) {
        sw.thumbTintList = null
        sw.trackTintList = null
        sw.thumbDrawable = VoxPearlThumb(24f, true)
        sw.trackDrawable = VoxSwitchTrack(accent)
        sw.showText = false
        sw.splitTrack = false
    }

    private fun styleCheck(box: CheckBox, accent: Int) {
        box.buttonTintList = null
        box.buttonDrawable = VoxCheckDrawable(accent)
    }

    private fun styleSpinner(spinner: Spinner, accent: Int) {
        spinner.background = VoxGlassDrawable(dp(14f).toFloat(), VoxMaterial.MATTE, accent, chevron = true)
        spinner.setPadding(dp(14f), dp(10f), dp(34f), dp(10f))
        spinner.setPopupBackgroundDrawable(VoxGlassDrawable(dp(16f).toFloat(), VoxMaterial.DEEP, accent))
        spinner.minimumHeight = dp(46f)
    }

    private fun styleField(field: EditText, accent: Int, white: Int, muted: Int) {
        field.background = VoxGlassDrawable(dp(16f).toFloat(), VoxMaterial.MATTE, accent)
        field.setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        field.setTextColor(white)
        field.setHintTextColor(muted)
        field.minimumHeight = dp(46f)
        val glass = field.background as VoxGlassDrawable
        val previous = field.onFocusChangeListener
        // Light travels around the rim while the field has focus.
        field.setOnFocusChangeListener { v, hasFocus ->
            glass.setSweep(hasFocus)
            previous?.onFocusChange(v, hasFocus)
        }
    }
}
