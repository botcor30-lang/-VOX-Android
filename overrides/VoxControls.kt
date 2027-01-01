package com.botcore.vox

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.os.Build
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

/** Shared materials for the activity and the editable floating window. Keep
 * Android in charge of input, accessibility, dragging, focus and key events. */
internal class VoxControls(private val context: Context, private val tint: Int) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private val foregroundColor = Color.rgb(242, 245, 248)
    private val ink = Color.rgb(12, 19, 23)
    private val rail = Color.rgb(111, 121, 136)
    val danger = Color.rgb(255, 158, 158)
    private val checked = intArrayOf(android.R.attr.state_checked)
    private val focused = intArrayOf(android.R.attr.state_focused)
    private val normal = intArrayOf()

    fun surface(radius: Int, fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
    }

    private fun states(flag: IntArray, on: Drawable, off: Drawable) = StateListDrawable().apply {
        addState(flag, on)
        addState(normal, off)
    }

    fun field() = states(focused,
        surface(13, Color.rgb(36, 43, 51)).apply { setStroke(dp(2), tint) },
        surface(13, Color.rgb(42, 46, 54)).apply { setStroke(dp(1), rail) })

    fun press(radius: Int, fill: Int = Color.TRANSPARENT): RippleDrawable {
        val focusColor = if (fill == tint) ink else tint
        val content = states(focused, surface(radius, fill).apply { setStroke(dp(2), focusColor) },
            surface(radius, fill))
        return RippleDrawable(ColorStateList.valueOf(if (fill == tint) 0x30000000 else 0x26ffffff),
            content, surface(radius, Color.WHITE))
    }

    fun sheet() = surface(23, Color.argb(246, 26, 30, 36)).apply {
        setStroke(1, Color.argb(52, 235, 244, 255))
    }

    fun prepare(window: Window?, bottom: Boolean = false) {
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.46f)
            // PhoneWindow applies blur directly to its decor, created by setContentView.
            // Keep the readable tinted sheet when cross-window blur is unavailable.
            if (Build.VERSION.SDK_INT >= 31 && peekDecorView() != null &&
                windowManager.isCrossWindowBlurEnabled) {
                setBackgroundBlurRadius(dp(if (bottom) 16 else 10))
            }
            if (bottom) setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    fun toggle(view: Switch) = view.apply {
        showText = false
        splitTrack = false
        switchMinWidth = dp(48)
        switchPadding = dp(12)
        background = press(12)
        thumbTintList = null
        trackTintList = null
        fun knob(color: Int) = InsetDrawable(surface(12, color).apply {
            setSize(dp(22), dp(22))
            setStroke(1, 0x27000000)
        }, dp(3))
        thumbDrawable = states(checked, knob(ink), knob(foregroundColor))
        fun track(color: Int) = surface(16, color).apply { setSize(dp(52), dp(28)) }
        trackDrawable = states(checked, track(tint), track(rail))
        setPadding(dp(4), dp(8), dp(4), dp(8))
        minHeight = dp(56)
        isFocusable = true
    }

    private inner class Mark(private val radio: Boolean, private val active: Boolean) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path().apply { moveTo(7f,12f); lineTo(10.5f,15.5f); lineTo(17f,8.5f) }
        override fun getIntrinsicWidth() = dp(24)
        override fun getIntrinsicHeight() = dp(24)
        override fun getOpacity() = PixelFormat.TRANSLUCENT
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
        override fun draw(canvas: Canvas) {
            val save = canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width()/24f, bounds.height()/24f)
            paint.color = if (active) tint else Color.rgb(157, 167, 180)
            paint.style = if (active && !radio) Paint.Style.FILL else Paint.Style.STROKE
            paint.strokeWidth = 1.8f
            if (radio) {
                canvas.drawCircle(12f,12f,9f,paint)
                if (active) { paint.style = Paint.Style.FILL; canvas.drawCircle(12f,12f,5f,paint) }
            } else {
                canvas.drawRoundRect(2.5f,2.5f,21.5f,21.5f,6f,6f,paint)
                if (active) { paint.style = Paint.Style.STROKE; paint.color = ink; paint.strokeWidth = 2.2f; canvas.drawPath(path,paint) }
            }
            canvas.restoreToCount(save)
        }
    }

    fun mark(view: CompoundButton) {
        val radio = view is RadioButton
        view.buttonTintList = null
        view.buttonDrawable = states(checked, Mark(radio, true), Mark(radio, false))
        view.minHeight = dp(52)
        view.setPaddingRelative(dp(8), dp(8), dp(8), dp(8))
        view.background = press(12)
        view.isFocusable = true
    }

    fun meter(view: ProgressBar) {
        fun bar(color: Int) = surface(4, color).apply { setSize(dp(20),dp(6)) }
        val progress = ClipDrawable(bar(tint), Gravity.START, ClipDrawable.HORIZONTAL)
        view.progressTintList = null
        view.progressBackgroundTintList = null
        view.progressDrawable = LayerDrawable(arrayOf(bar(rail),progress)).apply {
            setId(0,android.R.id.background)
            setId(1,android.R.id.progress)
            for (i in 0..1) {
                setLayerGravity(i,Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
                setLayerHeight(i,dp(6))
            }
        }
        view.minimumHeight = dp(6)
    }

    fun slider(view: SeekBar) {
        meter(view)
        view.apply {
            val knob = surface(12, foregroundColor).apply {
                setSize(dp(24),dp(24))
                setStroke(dp(2),tint)
            }
            thumbTintList = null
            thumb = knob
            thumbOffset = dp(12)
            splitTrack = false
            background = states(focused, surface(12, Color.TRANSPARENT).apply { setStroke(dp(2),tint) },
                ColorDrawable(Color.TRANSPARENT))
            setPadding(dp(14),0,dp(14),0)
            isFocusable = true
        }
    }

    enum class Icon { BACK, NEXT, UP, DOWN, CLOSE, DELETE, MENU, MIC, ADD, TYPE }

    fun icon(which: Icon, color: Int = foregroundColor) = object : Drawable() {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 1.8f
        }
        private val path = Path().apply {
            when (which) {
                Icon.BACK -> { moveTo(15f,5f); lineTo(8f,12f); lineTo(15f,19f) }
                Icon.NEXT -> { moveTo(9f,6f); lineTo(15f,12f); lineTo(9f,18f) }
                Icon.UP, Icon.DOWN -> {
                    moveTo(6f,10f); lineTo(12f,4f); lineTo(18f,10f); moveTo(12f,4f); lineTo(12f,20f)
                }
                Icon.ADD -> { moveTo(5f,12f); lineTo(19f,12f); moveTo(12f,5f); lineTo(12f,19f) }
                Icon.CLOSE -> { moveTo(6f,6f); lineTo(18f,18f); moveTo(18f,6f); lineTo(6f,18f) }
                Icon.DELETE -> {
                    moveTo(4f,6f); lineTo(20f,6f); moveTo(9f,6f); lineTo(9f,3.5f); lineTo(15f,3.5f); lineTo(15f,6f)
                    moveTo(6f,6f); lineTo(7f,20f); lineTo(17f,20f); lineTo(18f,6f)
                    moveTo(10f,10f); lineTo(10.5f,16f); moveTo(14f,10f); lineTo(13.5f,16f)
                }
                Icon.MIC -> {
                    addRoundRect(9f,3f,15f,14f,3f,3f,Path.Direction.CW)
                    moveTo(5f,11f); cubicTo(5f,20f,19f,20f,19f,11f)
                    moveTo(12f,18f); lineTo(12f,21f)
                }
                Icon.TYPE -> {
                    addRoundRect(2f,5f,22f,19f,3f,3f,Path.Direction.CW)
                    for (x in 6..18 step 4) { moveTo(x.toFloat(),10f); lineTo(x+.1f,10f) }
                    moveTo(8f,14f); lineTo(16f,14f)
                }
                Icon.MENU -> for (x in 5..19 step 7) addCircle(x.toFloat(),12f,1f,Path.Direction.CW)
            }
        }
        override fun getIntrinsicWidth() = dp(22)
        override fun getIntrinsicHeight() = dp(22)
        override fun getOpacity() = PixelFormat.TRANSLUCENT
        override fun setAlpha(alpha: Int) { pen.alpha=alpha; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { pen.colorFilter=filter; invalidateSelf() }
        override fun draw(canvas: Canvas) {
            val saved = canvas.save()
            canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
            canvas.scale(bounds.width()/24f,bounds.height()/24f)
            if (which == Icon.DOWN) canvas.rotate(180f,12f,12f)
            canvas.drawPath(path,pen)
            canvas.restoreToCount(saved)
        }
    } as Drawable

    fun iconButton(which: Icon, name: String, color: Int = foregroundColor, action: () -> Unit) =
        ImageButton(context).apply {
            setImageDrawable(icon(which,color))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = name
            if (Build.VERSION.SDK_INT >= 26) tooltipText = name
            background = press(18)
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            isFocusable = true
            setOnClickListener { action() }
        }

    fun prompt(title: String, message: String, confirm: String, cancel: String? = "Отмена",
               destructive: Boolean = false, input: EditText? = null, overlay: Boolean = false,
               accept: () -> Unit): Dialog {
        val dialog = Dialog(context, android.R.style.Theme_Material_Dialog_NoActionBar)
        dialog.setTitle(title)
        if (overlay) dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        fun text(value: String, size: Float, primary: Boolean) = TextView(context).apply {
            text = value
            textSize = size
            setTextColor(if (primary) foregroundColor else Color.rgb(196, 203, 214))
            if (primary) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = sheet()
            setPadding(dp(20),dp(20),dp(20),dp(12))
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title,19f,true).apply { if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true })
            if (message.isNotBlank()) addView(text(message,15f,false).apply { setPadding(0,dp(8),0,dp(12)) })
            if (input != null) addView(input, LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12); bottomMargin=dp(12) })
        }
        fun action(label: String, main: Boolean, click: () -> Unit) = Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            gravity = Gravity.CENTER
            stateListAnimator = null
            background = press(13, if (main) (if (destructive) danger else tint) else Color.TRANSPARENT)
            setTextColor(if (main) ink else foregroundColor)
            minimumHeight = dp(48)
            setPadding(dp(8),dp(10),dp(8),dp(10))
            setOnClickListener { click() }
        }
        val confirmButton = action(confirm,true) { dialog.dismiss(); accept() }
        if (input != null) {
            confirmButton.isEnabled = false
            confirmButton.alpha = .48f
            input.addTextChangedListener(object: android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    confirmButton.isEnabled = !s.isNullOrBlank()
                    confirmButton.alpha = if (confirmButton.isEnabled) 1f else .48f
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        // Keep all actions reachable in landscape with an IME and large fonts.
        content.addView(confirmButton, LinearLayout.LayoutParams(-1,-2))
        if (cancel != null) content.addView(action(cancel,false) { dialog.dismiss() },
            LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(4) })
        root.addView(ScrollView(context).apply { addView(content); isVerticalScrollBarEnabled = false })
        dialog.setContentView(root)
        prepare(dialog.window)
        dialog.show()
        dialog.window?.setLayout(minOf(context.resources.displayMetrics.widthPixels - dp(32), dp(424)), -2)
        return dialog
    }
}
