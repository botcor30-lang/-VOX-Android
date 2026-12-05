package com.botcore.vox

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class FloatingService : Service() {
    private var wm: WindowManager? = null
    private var island: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var downX = 0
    private var downY = 0
    private var startX = 0
    private var startY = 0
    private var moved = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (island != null) return START_STICKY
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(7), dp(15), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(Color.rgb(13, 15, 17))
                setStroke(dp(1), Color.argb(210, 116, 157, 158))
            }
            elevation = dp(12).toFloat()
        }
        val mark = TextView(this).apply {
            text = "V"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(190, 225, 222))
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(31, 42, 43))
                setStroke(dp(1), Color.argb(170, 125, 190, 187))
            }
        }
        root.addView(mark, LinearLayout.LayoutParams(dp(32), dp(32)))
        val title = TextView(this).apply {
            text = "VOX"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(dp(10), 0, dp(9), 0)
        }
        root.addView(title)
        val mic = TextView(this).apply {
            text = "●"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(174, 220, 216))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(32, 43, 44))
            }
        }
        root.addView(mic, LinearLayout.LayoutParams(dp(30), dp(30)))

        root.setOnClickListener {
            if (!moved) {
                val launch = packageManager.getLaunchIntentForPackage(packageName)
                launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                launch?.putExtra("vox_listen_now", true)
                if (launch != null) startActivity(launch)
            }
        }
        root.setOnLongClickListener { stopSelf(); true }
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    moved = false
                    downX = event.rawX.toInt()
                    downY = event.rawY.toInt()
                    startX = params?.x ?: 0
                    startY = params?.y ?: 0
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX.toInt() - downX
                    val dy = event.rawY.toInt() - downY
                    if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) moved = true
                    params?.let { p ->
                        p.x = (startX - dx).coerceAtLeast(0)
                        p.y = (startY + dy).coerceAtLeast(0)
                        try { wm?.updateViewLayout(root, p) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) root.performClick()
                    true
                }
                else -> true
            }
        }

        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(
            dp(142), dp(48), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = dp(12) }
        try {
            wm?.addView(root, params)
            island = root
        } catch (_: Exception) { stopSelf() }
        return START_STICKY
    }

    override fun onDestroy() {
        island?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        island = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}