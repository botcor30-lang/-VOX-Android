package com.botcore.vox

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** Единый стиль VOX: стеклянные или обычные матовые поверхности. */
object VoxSkin {
    fun isGlass(c: Context) = c.getSharedPreferences("vox_skin", 0).getBoolean("glass", true)
    fun toggle(c: Context) = c.getSharedPreferences("vox_skin", 0).edit().putBoolean("glass", !isGlass(c)).apply()
    private fun px(c: Context, v: Float) = v * c.resources.displayMetrics.density

    fun surface(c: Context, radius: Int, fill: Int = 30) = GradientDrawable().apply {
        if (isGlass(c)) {
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = intArrayOf(Color.argb(fill + 22, 255, 255, 255), Color.argb(fill, 255, 255, 255), Color.argb(fill, 255, 255, 255))
            setStroke(px(c, 1f).toInt(), Color.argb(72, 255, 255, 255))
        } else {
            setColor(Color.rgb(40, 42, 44))
            setStroke(px(c, 1f).toInt(), Color.rgb(62, 65, 68))
        }
        cornerRadius = px(c, radius.toFloat())
    }

    fun dialog(d: AlertDialog) {
        val c = d.context
        d.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.rgb(28, 29, 32))
            cornerRadius = px(c, 28f)
            setStroke(px(c, 1f).toInt(), Color.argb(if (isGlass(c)) 80 else 30, 255, 255, 255))
        })
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { id ->
            d.getButton(id)?.apply {
                background = surface(c, 99)
                setTextColor(Color.WHITE)
                isAllCaps = false
                (layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.marginStart = px(c, 8f).toInt(); layoutParams = it }
            }
        }
    }

    private var pressed: View? = null

    /** Упругое нажатие для любой кнопки на экране. */
    fun press(root: View, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = find(root, e.rawX.toInt(), e.rawY.toInt())
                pressed?.animate()?.scaleX(0.95f)?.scaleY(0.95f)?.setDuration(90)?.start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressed?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(180)?.start()
                pressed = null
            }
        }
    }

    private fun find(v: View, x: Int, y: Int): View? {
        val r = Rect()
        if (!v.isShown || !v.getGlobalVisibleRect(r)) return null
        val at = IntArray(2)
        v.rootView.getLocationOnScreen(at)
        r.offset(at[0], at[1])
        if (!r.contains(x, y)) return null
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) find(v.getChildAt(i), x, y)?.let { return it }
        // Крупные панели не масштабируем.
        return v.takeIf { it.isClickable && it.height <= px(it.context, 72f) }
    }

    fun icon(c: Context, kind: String): Drawable = object : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = px(c, 1.8f); strokeCap = Paint.Cap.ROUND
        }
        override fun draw(canvas: Canvas) {
            val s = px(c, 20f) / 24f
            canvas.save()
            canvas.translate(bounds.exactCenterX() - 12 * s, bounds.exactCenterY() - 12 * s)
            canvas.scale(s, s)
            p.strokeWidth = 2f
            when (kind) {
                "plus" -> { canvas.drawLine(12f, 5f, 12f, 19f, p); canvas.drawLine(5f, 12f, 19f, 12f, p) }
                "mic" -> {
                    canvas.drawRoundRect(9f, 3f, 15f, 14f, 3f, 3f, p)
                    canvas.drawArc(5f, 4f, 19f, 18f, 0f, 180f, false, p)
                    canvas.drawLine(12f, 18f, 12f, 21f, p)
                }
                else -> { canvas.drawRoundRect(3f, 6f, 21f, 19f, 3f, 3f, p); canvas.drawCircle(12f, 12.5f, 3.5f, p) }
            }
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(filter: ColorFilter?) { p.colorFilter = filter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}

/** Поле ввода с радужной оконтовкой, которая следует за пальцем. */
class VoxRainbowLayout(context: Context) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d }
    private var x0 = 0f
    private var y0 = 0f
    private var active = false

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        x0 = e.x; y0 = e.y
        active = e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
        super.dispatchTouchEvent(e)
        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!active) return
        val colors = intArrayOf(0xFFEA4335.toInt(), 0xFFFBBC04.toInt(), 0xFF34A853.toInt(), 0xFF4285F4.toInt(), 0xFFA142F4.toInt(), 0xFFEA4335.toInt())
        val spot = RadialGradient(x0, y0, 130 * d, intArrayOf(Color.WHITE, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        paint.shader = ComposeShader(SweepGradient(x0, y0, colors, null), spot, PorterDuff.Mode.DST_IN)
        val i = paint.strokeWidth / 2
        canvas.drawRoundRect(i, i, width - i, height - i, height / 2f, height / 2f, paint)
    }
}
