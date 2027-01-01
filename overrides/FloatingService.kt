package com.botcore.vox

import android.Manifest
import android.app.Service
import android.app.Dialog
import android.widget.ImageButton
import com.botcore.vox.VoxControls.Icon
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.widget.EditText
import android.widget.FrameLayout
import android.text.InputType
import java.util.Calendar
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import android.animation.ObjectAnimator
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.net.Uri
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class FloatingService : Service() {
    private var wm: WindowManager? = null
    private var island: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var speech: SpeechRecognizer? = null
    private var listening = false
    private var moved = false
    private var downX = 0
    private var downY = 0
    private var startX = 0
    private var startY = 0
    private var stateLabel: TextView? = null
    private var mic: ImageButton? = null
    private var titleLabel: TextView? = null
    private var commandDialog: Dialog? = null
    private val controls by lazy { VoxControls(this, Color.rgb(170,207,207)) }
    private var pixelOrbit: RainbowPixelOrbitView? = null
    private var islandBorder: IslandRainbowBorderDrawable? = null
    private var shuttingDown = false
    private val commandScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commandRouter by lazy(LazyThreadSafetyMode.NONE) {
        VoxCommandRouter(applicationContext, object : IslandHost {
            override fun setThinking(active: Boolean) {
                setState(if (active) "ДУМАЮ" else "ГОТОВ")
            }

            override fun showIslandBanner(title: String, subtitle: String?, durationMs: Long) {
                setState(if (subtitle.isNullOrBlank()) title else "$title · $subtitle")
            }

            override fun scheduleIslandAlarm(triggerAtMillis: Long, label: String) {
                val time = Calendar.getInstance().apply { timeInMillis = triggerAtMillis }
                val alarm = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, time.get(Calendar.HOUR_OF_DAY))
                    .putExtra(AlarmClock.EXTRA_MINUTES, time.get(Calendar.MINUTE))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    if (alarm.resolveActivity(packageManager) != null) startActivity(alarm)
                    else setState("ПРИЛОЖЕНИЕ ЧАСЫ НЕ НАЙДЕНО")
                } catch (_: Exception) { setState("НЕ УДАЛОСЬ ОТКРЫТЬ ЧАСЫ") }
            }

            override fun cancelPendingActions() {
                val count = VoxScheduleManager.cancelAll(this@FloatingService)
                setState(if (count == 0) "ЗАПЛАНИРОВАННЫХ КОМАНД НЕТ" else "ОТМЕНЕНО: $count")
            }
        })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun black(radius: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radius).toFloat()
        setColor(Color.rgb(0, 0, 0))
        setStroke(dp(1), Color.rgb(37, 39, 41))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_APPEARANCE_CHANGED) {
            if (island != null) applyIslandAppearance() else stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SET_THINKING) {
            if (island != null) {
                val active = intent.getBooleanExtra(EXTRA_THINKING, false)
                setState(if (active) "ДУМАЮ" else "ГОТОВ")
                pixelOrbit?.setActive(active && IslandPrefs(this).load().pixelOrbitEnabled)
            } else stopSelf(startId)
            return START_NOT_STICKY
        }
        val scheduled = intent?.getStringExtra("vox_scheduled_command")
        if (!scheduled.isNullOrBlank()) {
            val scheduledId = intent?.getIntExtra("vox_scheduled_id", intent?.getIntExtra("id", -1) ?: -1) ?: -1
            if (island != null) {
                handleCommand(scheduled) { VoxScheduleManager.complete(this, scheduledId) }
                return START_STICKY
            }
            if (!startScheduledForeground()) { stopSelf(startId); return START_NOT_STICKY }
            handleCommand(scheduled) {
                VoxScheduleManager.complete(this, scheduledId)
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        if (island != null) return START_STICKY
        if (!Settings.canDrawOverlays(this)) { stopSelf(startId); return START_NOT_STICKY }
        if (!startIslandForeground(false)) { stopSelf(startId); return START_NOT_STICKY }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = black(30)
            elevation = dp(4).toFloat()
            alpha = 0f
            scaleX = .88f
            scaleY = .88f
        }
        val markContainer = FrameLayout(this)
        val mark = TextView(this).apply {
            text = "V"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(19, 20, 21))
                setStroke(dp(1), Color.rgb(55, 57, 59))
            }
        }
        markContainer.addView(mark, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        pixelOrbit = RainbowPixelOrbitView(this)
        markContainer.addView(pixelOrbit, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        markContainer.apply {
            contentDescription = "Ввести команду текстом"
            tooltipText = contentDescription
            background = controls.press(24)
            isFocusable = true
            setOnClickListener { showTextInput() }
        }
        mark.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        root.addView(markContainer, LinearLayout.LayoutParams(dp(48),dp(48)))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(7), 0)
        }
        titleLabel = TextView(this).apply {
            text = "VOX"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        textCol.addView(titleLabel)
        stateLabel = TextView(this).apply {
            text = "ГОТОВ"
            textSize = 12f
            setTextColor(Color.rgb(201,209,218))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        textCol.addView(stateLabel)
        root.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        mic = controls.iconButton(Icon.MIC, "Голосовой ввод") {
            if (listening) stopListening() else startListening()
        }
        root.addView(mic, LinearLayout.LayoutParams(dp(48),dp(48)))
        val close = controls.iconButton(Icon.CLOSE, "Выключить островок") { stopSelf() }
        root.addView(close, LinearLayout.LayoutParams(dp(48),dp(48)))

        root.setOnClickListener { if (listening) stopListening() else startListening() }
        root.setOnLongClickListener { showTextInput(); true }
        root.contentDescription = "VOX. Нажми для голоса, удерживай для ввода текста"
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
                    // The island is fixed in place. Movement only cancels click detection.
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) showTextInput()
                        else root.performClick()
                    }
                    true
                }
                else -> true
            }
        }

        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(
            minOf(dp(276),resources.displayMetrics.widthPixels - dp(16)), WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = dp(12) }
        try {
            islandBorder = IslandRainbowBorderDrawable(dp(30).toFloat())
            root.foreground = islandBorder
            wm?.addView(root, params)
            island = root
            applyIslandAppearance()
            if (!scheduled.isNullOrBlank()) root.postDelayed({ handleCommand(scheduled) }, 350)
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(DecelerateInterpolator()).start()
        } catch (_: Exception) { stopSelf() }
        return START_STICKY
    }


    private fun applyIslandAppearance() {
        val root = island ?: return
        val config = IslandPrefs(this).load()
        val opacity = config.glassOpacity.coerceIn(45, 230)
        val bg = when (config.style) {
            IslandStyle.MATTE_GLASS, IslandStyle.FROSTED_GLASS -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(opacity, 62, 70, 76), Color.argb((opacity - 22).coerceAtLeast(35), 20, 27, 32))
            ).apply { cornerRadius = dp(30).toFloat(); setStroke(dp(1), Color.argb(54, 220, 232, 238)) }
            IslandStyle.TRANSPARENT_GLASS -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb((opacity * .52f).toInt(), 88, 102, 110), Color.argb((opacity * .35f).toInt(), 22, 30, 36))
            ).apply { cornerRadius = dp(30).toFloat(); setStroke(dp(1), Color.argb(34, 220, 232, 238)) }
            IslandStyle.DISTORTED_GLASS -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb((opacity * .68f).toInt(), 105, 121, 128), Color.argb((opacity * .42f).toInt(), 28, 38, 45), Color.argb((opacity * .58f).toInt(), 76, 91, 100))
            ).apply { cornerRadius = dp(30).toFloat(); setStroke(dp(1), Color.argb(62, 225, 239, 244)) }
            IslandStyle.TINTED_GLASS -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb((opacity * .72f).toInt(), 57, 91, 96), Color.argb((opacity * .55f).toInt(), 20, 42, 48))
            ).apply { cornerRadius = dp(30).toFloat(); setStroke(dp(1), Color.argb(48, 180, 224, 225)) }
            IslandStyle.CLASSIC_GLASS -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb((opacity * .72f).toInt(), 46, 53, 58), Color.argb((opacity * .58f).toInt(), 17, 22, 26))
            ).apply { cornerRadius = dp(30).toFloat(); setStroke(dp(1), Color.argb(34, 208, 220, 226)) }
            IslandStyle.APPLE_GLASS, IslandStyle.LIQUID_GLASS -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb(opacity, 84, 99, 106), Color.argb((opacity * .74f).toInt(), 37, 49, 56), Color.argb((opacity * .62f).toInt(), 16, 25, 31))
            ).apply { cornerRadius = dp(30).toFloat(); setStroke(dp(1), Color.argb(82, 226, 238, 242)) }
            IslandStyle.GRAPHITE -> GradientDrawable().apply {
                cornerRadius = dp(30).toFloat(); setColor(Color.rgb(43, 48, 53)); setStroke(dp(1), Color.rgb(91, 101, 109))
            }
            IslandStyle.CLASSIC_BLACK -> GradientDrawable().apply {
                cornerRadius = dp(30).toFloat(); setColor(Color.BLACK); setStroke(dp(1), Color.rgb(37, 39, 41))
            }
            IslandStyle.LIGHT_MINIMAL -> GradientDrawable().apply {
                cornerRadius = dp(30).toFloat(); setColor(Color.argb(238, 225, 232, 236)); setStroke(dp(1), Color.rgb(190, 202, 209))
            }
            IslandStyle.NEON -> GradientDrawable().apply {
                cornerRadius = dp(30).toFloat(); setColor(Color.rgb(12, 17, 22)); setStroke(dp(1), Color.rgb(119, 178, 190))
            }
        }
        val light = config.style == IslandStyle.LIGHT_MINIMAL
        val content = if (light) Color.rgb(22,27,34) else Color.WHITE
        titleLabel?.setTextColor(content)
        stateLabel?.setTextColor(if (light) Color.rgb(40,52,60) else Color.rgb(220,228,237))
        mic?.setImageDrawable(controls.icon(Icon.MIC, content))
        (root.getChildAt(3) as? ImageButton)?.setImageDrawable(controls.icon(Icon.CLOSE, content))
        // Preserve the selected finish. A local scrim keeps controls legible on
        // bright apps without blurring the other app's entire window.
        root.background = if (light || config.style == IslandStyle.CLASSIC_BLACK) bg else
            android.graphics.drawable.LayerDrawable(arrayOf(bg, controls.surface(30,Color.argb(148,10,14,19))))
        islandBorder?.setOptions(config.thinkingBorderEnabled, config.rainbowEdgeEnabled,
            config.conversationColorEnabled, config.glowIntensity, config.animationSpeed)
        islandBorder?.setEnabled(config.thinkingBorderEnabled)
        islandBorder?.setHoliday(
            config.holidaySnowEnabled,
            config.holidayGarlandEnabled,
            config.holidaySparklesEnabled,
            config.holidayPalette,
            config.holidaySnowIntensity,
            config.holidaySnowSpeed,
            config.holidaySnowAccumulation,
            config.holidayGarlandBlinkSpeed,
            config.holidayGarlandBulbSize,
            config.holidayGarlandBlinkIntervalMs,
            config.holidaySnowClearToken
        )
        islandBorder?.setActive(listening || stateLabel?.text?.toString().equals("Думаю",true))
        pixelOrbit?.setOrbitEnabled(config.pixelOrbitEnabled)
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setState("НУЖЕН МИКРОФОН")
            return
        }
        if (Build.VERSION.SDK_INT >= 34 && !startIslandForeground(true)) {
            setState("ОТКРОЙ VOX ДЛЯ МИКРОФОНА")
            launchMainForListening()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setState("НЕТ РАСПОЗНАВАНИЯ")
            return
        }
        try {
            speech?.destroy()
            speech = if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            else SpeechRecognizer.createSpeechRecognizer(this)
            speech?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { listening = true; setState("СЛУШАЮ"); animateMic(true) }
                override fun onBeginningOfSpeech() { listening = true; setState("ГОВОРИ"); animateMic(true) }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { setState("ОБРАБОТКА"); animateMic(false) }
                override fun onError(error: Int) {
                    listening = false
                    animateMic(false)
                    setState(if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "НЕТ ДОСТУПА" else "ГОТОВ")
                    releaseSpeech()
                    if (!shuttingDown) startIslandForeground(false)
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    animateMic(false)
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    releaseSpeech()
                    if (!shuttingDown) startIslandForeground(false)
                    if (spoken.isNullOrBlank()) setState("НЕ РАССЛЫШАЛ")
                    else handleCommand(spoken)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            listening = true
            setState("СЛУШАЮ")
            animateMic(true)
            speech?.startListening(request)
        } catch (_: Exception) {
            listening = false
            animateMic(false)
            setState("ОШИБКА МИКРОФОНА")
            releaseSpeech()
        }
    }

    private fun stopListening() {
        try { speech?.cancel() } catch (_: Exception) {}
        listening = false
        animateMic(false)
        setState("ГОТОВ")
        releaseSpeech()
        if (!shuttingDown) startIslandForeground(false)
    }

    private fun releaseSpeech() {
        try { speech?.destroy() } catch (_: Exception) {}
        speech = null
    }

    private fun setState(value: String) {
        stateLabel?.text = if (value.length < 36 && value == value.uppercase(Locale("ru"))) {
            value.lowercase(Locale("ru")).replaceFirstChar { it.uppercase() }
        } else value
        mic?.contentDescription = if (listening) "Остановить голосовой ввод" else "Голосовой ввод"
        island?.contentDescription = "VOX. $value. Нажмите для голосового ввода."
        islandBorder?.setActive(value == "СЛУШАЮ" || value == "ГОВОРИ" || value == "ОБРАБОТКА" || value == "ДУМАЮ" || value == "ВЫПОЛНЯЮ")
    }

    private inner class IslandRainbowBorderDrawable(private val radius: Float) : android.graphics.drawable.Drawable() {
        private val colors = intArrayOf(Color.rgb(66,210,255),Color.rgb(86,115,255),Color.rgb(177,91,255),Color.rgb(255,104,173),Color.rgb(255,190,91),Color.rgb(112,224,153),Color.rgb(66,210,255))
        private val paint = android.graphics.Paint(3).apply { style=android.graphics.Paint.Style.STROKE; strokeWidth=dp(2).toFloat() }
        private val glow = android.graphics.Paint(3).apply { style=android.graphics.Paint.Style.STROKE; strokeWidth=dp(6).toFloat(); alpha=145; maskFilter=android.graphics.BlurMaskFilter(dp(5).toFloat(),android.graphics.BlurMaskFilter.Blur.NORMAL) }
        private val snowPaint = android.graphics.Paint(3).apply { color=Color.WHITE; alpha=235 }
        private val garlandWirePaint = android.graphics.Paint(3).apply { style=android.graphics.Paint.Style.STROKE; strokeWidth=dp(1).toFloat() }
        private val bulbPaint = android.graphics.Paint(3).apply { style=android.graphics.Paint.Style.FILL }
        private val sparklePaint = android.graphics.Paint(3).apply { color=Color.rgb(255,231,174); alpha=220 }
        private val rect=android.graphics.RectF()
        private val matrix=android.graphics.Matrix()
        private val gradient=android.graphics.SweepGradient(0f,0f,colors,null)
        private val snowX=FloatArray(180) { ((it*47)%179)/179f }
        private val snowY=FloatArray(180) { 0f }
        private var snowInitialized=false
        private var snowDepth=0f
        private var lastFrame=0L
        private var angle=0f
        private var active=false
        private var enabled=true
        private var rainbowEnabled=true
        private var conversationColorEnabled=true
        private var glowIntensity=38
        private var animationSpeed=100
        private var snow=false
        private var garland=false
        private var sparkles=false
        private var palette=0
        private var snowIntensity=55
        private var snowSpeed=100
        private var snowAccumulation=45
        private var blinkSpeed=3
        private var blinkIntervalMs=1000
        private var bulbSize=3
        private var clearToken=0
        private var holidayAnimating=false
        private val animator=ValueAnimator.ofFloat(0f,360f).apply {
            duration=2600L; repeatCount=ValueAnimator.INFINITE
            interpolator=android.view.animation.LinearInterpolator()
            addUpdateListener { angle=it.animatedValue as Float; invalidateSelf() }
        }
        fun setEnabled(v:Boolean) { enabled=v; if(!v)setActive(false) }
        fun setOptions(edge:Boolean, rainbow:Boolean, colorDuring:Boolean, glowValue:Int, speedValue:Int) {
            enabled=edge
            rainbowEnabled=rainbow
            conversationColorEnabled=colorDuring
            glowIntensity=glowValue.coerceIn(0,100)
            animationSpeed=speedValue.coerceIn(30,250)
            animator.duration=(2600L*100L/animationSpeed).coerceIn(900L,8000L)
            if (!enabled) setActive(false)
            else if (active || holidayAnimating) { if (!animator.isStarted) animator.start() }
            invalidateSelf()
        }
        fun setHoliday(snowEnabled:Boolean, garlandEnabled:Boolean, sparkleEnabled:Boolean, colorPalette:Int,
                       intensity:Int, speed:Int, accumulation:Int, blink:Int, size:Int, blinkInterval:Int, resetToken:Int) {
            snow=snowEnabled; garland=garlandEnabled; sparkles=sparkleEnabled; palette=colorPalette.coerceIn(0,8)
            snowIntensity=intensity.coerceIn(5,100); snowSpeed=speed.coerceIn(30,250)
            snowAccumulation=accumulation.coerceIn(0,100); blinkSpeed=blink.coerceIn(1,5); blinkIntervalMs=blinkInterval.coerceIn(250,3000); bulbSize=size.coerceIn(1,5)
            if (resetToken != clearToken) { clearToken=resetToken; snowDepth=0f; snowInitialized=false }
            val shouldAnimate=snow || garland || sparkles
            holidayAnimating=shouldAnimate
            if (shouldAnimate || active) { if (!animator.isStarted) animator.start() }
            else animator.cancel()
            invalidateSelf()
        }
        fun setActive(v:Boolean) {
            val next=v && enabled
            if(active==next)return
            active=next
            if(next || holidayAnimating) { if(!animator.isStarted)animator.start() }
            else animator.cancel()
            invalidateSelf()
        }
        private fun bulbColors():IntArray = when(palette) {
            1 -> intArrayOf(Color.rgb(255,65,65),Color.rgb(255,245,230))
            2 -> intArrayOf(Color.rgb(68,205,126),Color.rgb(255,202,75),Color.rgb(224,244,218))
            3 -> intArrayOf(Color.rgb(255,190,65),Color.rgb(255,239,166),Color.rgb(255,126,40))
            4 -> intArrayOf(Color.rgb(160,218,255),Color.rgb(245,250,255),Color.rgb(93,165,255))
            5 -> intArrayOf(Color.rgb(255,75,75),Color.rgb(255,213,74),Color.rgb(90,230,142),Color.rgb(95,174,255),Color.rgb(238,115,255))
            6 -> intArrayOf(Color.rgb(255,112,25),Color.rgb(255,48,35))
            7 -> intArrayOf(Color.rgb(255,45,55),Color.rgb(55,125,255))
            8 -> intArrayOf(Color.rgb(255,177,70),Color.rgb(255,226,165),Color.rgb(255,119,45))
            else -> intArrayOf(Color.rgb(255,60,55),Color.rgb(255,190,55),Color.rgb(70,220,140),Color.rgb(70,160,255),Color.rgb(205,90,255))
        }
        private fun drawGarland(canvas:android.graphics.Canvas, now:Long) {
            // The wire follows a slightly irregular rounded path, with visible loops beyond the island edge.
            val inset=dp(1).toFloat()
            val wireRect=android.graphics.RectF(rect.left-inset,rect.top-inset,rect.right+inset,rect.bottom+inset)
            val basePath=android.graphics.Path().apply {
                addRoundRect(wireRect, radius+dp(2), radius+dp(2), android.graphics.Path.Direction.CW)
            }
            val baseMeasure=android.graphics.PathMeasure(basePath,false)
            val total=baseMeasure.length
            val point=FloatArray(2); val tangent=FloatArray(2)
            val wirePath=android.graphics.Path()
            val samples=96
            for(step in 0..samples) {
                val distance=total*step/samples
                baseMeasure.getPosTan(distance,point,tangent)
                val wave=(kotlin.math.sin(step*0.63)+0.48*kotlin.math.sin(step*1.37+1.1)).toFloat()*dp(3).toFloat()
                val nx=-tangent[1]; val ny=tangent[0]
                val x=point[0]+nx*wave; val y=point[1]+ny*wave
                if(step==0) wirePath.moveTo(x,y) else wirePath.lineTo(x,y)
            }
            garlandWirePaint.color=Color.rgb(67,61,49)
            garlandWirePaint.strokeWidth=dp(1).toFloat()
            canvas.drawPath(wirePath,garlandWirePaint)
            val measure=android.graphics.PathMeasure(wirePath,false)
            val length=measure.length
            val colors=bulbColors()
            val count=32
            val interval=blinkIntervalMs.coerceIn(250,3000).toLong()
            for(i in 0 until count) {
                measure.getPosTan(length*i/count,point,tangent)
                val tick=(now/interval+i.toLong())%colors.size
                val pulse=(kotlin.math.sin(now.toDouble()/(interval*0.48)+i*1.1)+1.0)*0.5
                bulbPaint.color=colors[tick.toInt()]
                bulbPaint.alpha=(75+180*pulse).toInt().coerceIn(0,255)
                val radiusPx=dp(bulbSize).toFloat()
                bulbPaint.setShadowLayer(dp(2+bulbSize/2).toFloat(),0f,0f,bulbPaint.color)
                canvas.drawCircle(point[0],point[1],radiusPx,bulbPaint)
                bulbPaint.clearShadowLayer()
            }
        }
        private fun drawSnow(canvas:android.graphics.Canvas, now:Long) {
            val dt=if(lastFrame==0L)0f else ((now-lastFrame).coerceIn(0L,50L)/1000f)
            val activeCount=(snowIntensity*1.8f).toInt().coerceIn(8,180)
            if(!snowInitialized) {
                for(i in 0 until activeCount) {
                    snowY[i]=rect.top+rect.height()*(((i*97)%activeCount).toFloat()/activeCount)
                }
                snowInitialized=true
            }
            val fallSpeed=dp((snowSpeed*0.34f).toInt().coerceAtLeast(8)).toFloat()
            val floor=rect.bottom-snowDepth
            for(i in 0 until activeCount) {
                val drift=(kotlin.math.sin(now/1150.0+i*1.71)+0.35*kotlin.math.sin(now/640.0+i*0.43)).toFloat()*dp(2).toFloat()
                val x=rect.left+snowX[i]*rect.width()+drift
                snowY[i]+=fallSpeed*dt*(0.78f+(i%7)*0.075f)
                if(snowY[i]>=floor) {
                    if(snowAccumulation>0) {
                        val gain=dp(1).toFloat()*0.045f*(snowAccumulation/45f)*(0.65f+(i%4)*0.12f)
                        snowDepth=(snowDepth+gain).coerceAtMost(rect.height()*.36f)
                    }
                    snowY[i]=rect.top-dp(2+(i*19)%28).toFloat()
                }
                val radius=dp(1).toFloat()*(.65f+(i%4)*.24f)
                snowPaint.alpha=(165+(i%4)*22).coerceIn(0,245)
                canvas.drawCircle(x.coerceIn(rect.left+radius,rect.right-radius),snowY[i],radius,snowPaint)
            }
            if(snowDepth>dp(1)) {
                val bank=android.graphics.Path()
                val base=rect.bottom
                bank.moveTo(rect.left,base)
                bank.lineTo(rect.left,base-snowDepth*.55f)
                val segments=18
                for(i in 0..segments) {
                    val x=rect.left+rect.width()*i/segments
                    val wave=kotlin.math.sin(i*1.8+now/1500.0).toFloat()*dp(2).toFloat()
                    bank.lineTo(x,base-snowDepth*.72f+wave)
                }
                bank.lineTo(rect.right,base)
                bank.close()
                snowPaint.alpha=225
                canvas.drawPath(bank,snowPaint)
            }
        }
        override fun draw(canvas:android.graphics.Canvas) {
            if(bounds.isEmpty || (!active && !holidayAnimating))return
            rect.set(bounds.left+dp(2).toFloat(),bounds.top+dp(2).toFloat(),bounds.right-dp(2).toFloat(),bounds.bottom-dp(2).toFloat())
            val path=android.graphics.Path().apply { addRoundRect(rect,radius,radius,android.graphics.Path.Direction.CW) }
            val save=canvas.save()
            canvas.clipPath(path)
            val now=System.currentTimeMillis()
            if(snow) drawSnow(canvas,now)
            if(sparkles) {
                for(i in 0..5) {
                    val x=rect.left+rect.width()*(.12f+i*.15f)
                    val y=rect.bottom-dp(7)-(i%2)*dp(3)
                    val pulse=0.55f+0.45f*kotlin.math.sin(now/230.0+i*1.7).toFloat()
                    sparklePaint.alpha=(120+130*pulse).toInt().coerceIn(0,250)
                    canvas.drawCircle(x,y,dp(1).toFloat(),sparklePaint)
                }
            }
            canvas.restoreToCount(save)
            if(garland) drawGarland(canvas,now)
            if(active && enabled) {
                if (rainbowEnabled) {
                    matrix.setRotate(angle,rect.centerX(),rect.centerY())
                    gradient.setLocalMatrix(matrix)
                    paint.shader=gradient; glow.shader=gradient
                } else {
                    paint.shader=null; glow.shader=null
                    val edgeColor=if (conversationColorEnabled) Color.rgb(157,205,207) else Color.rgb(135,151,157)
                    paint.color=edgeColor
                    glow.color=edgeColor
                }
                paint.alpha=if (rainbowEnabled) 245 else 150
                glow.alpha=(glowIntensity*1.35f).toInt().coerceIn(0,135)
                if (glowIntensity>0) canvas.drawPath(path,glow)
                canvas.drawPath(path,paint)
            }
            lastFrame=now
        }
        override fun setAlpha(a:Int) { paint.alpha=a; glow.alpha=a; invalidateSelf() }
        override fun setColorFilter(filter:android.graphics.ColorFilter?) { paint.colorFilter=filter; glow.colorFilter=filter; invalidateSelf() }
        override fun getOpacity()=PixelFormat.TRANSLUCENT
    }

    private fun animateMic(active: Boolean) {
        val target = mic ?: return
        target.animate().cancel()
        target.animate().scaleX(if (active) 1.08f else 1f).scaleY(if (active) 1.08f else 1f).setDuration(140).start()
        target.background = controls.press(24, if (active) Color.argb(65,145,204,205) else Color.TRANSPARENT)
    }

    private fun startIslandForeground(includeMicrophone: Boolean): Boolean {
        return try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel("vox_island", "Плавающий остров VOX", NotificationManager.IMPORTANCE_LOW))
            val launch = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val content = PendingIntent.getActivity(this, 770, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, "vox_island")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("VOX · плавающий остров")
                .setContentText(if (includeMicrophone) "Голосовой ввод активен" else "Остров готов к командам")
                .setOngoing(true).setContentIntent(content).build()
            if (Build.VERSION.SDK_INT >= 34) {
                var type = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (includeMicrophone) type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(770, notification, type)
            } else startForeground(770, notification)
            true
        } catch (error: Exception) {
            android.util.Log.e("VOX-FloatingService", "Не удалось запустить foreground service", error)
            false
        }
    }

    private fun launchMainForListening() {
        try {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("vox_listen_now", true))
        } catch (error: Exception) {
            android.util.Log.e("VOX-FloatingService", "Не удалось открыть VOX для голосового ввода", error)
        }
    }

    private fun startScheduledForeground(): Boolean {
        return try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel("vox_scheduled", "Запланированные действия VOX", NotificationManager.IMPORTANCE_LOW))
            val launch = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val content = PendingIntent.getActivity(this, 771, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, "vox_scheduled")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("VOX выполняет запланированное действие")
                .setContentText("Обрабатываю твою команду").setOngoing(true).setContentIntent(content).build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(771, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else startForeground(771, notification)
            true
        } catch (error: Exception) {
            android.util.Log.e("VOX-FloatingService", "Не удалось запустить scheduled foreground service", error)
            false
        }
    }

    private fun showTextInput() {
        if (commandDialog?.isShowing == true) return
        try {
            val field = EditText(this).apply {
                hint = "Команда или «в 10:40 …»"
                setTextColor(Color.WHITE)
                setHintTextColor(Color.rgb(195,202,212))
                textSize = 16f
                minHeight = dp(52)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setPadding(dp(14),dp(12),dp(14),dp(12))
                background = controls.field()
            }
            commandDialog = controls.prompt("Команда VOX", "", "Выполнить", input = field, overlay = true) {
                val value = field.text.toString().trim()
                if (value.isNotEmpty()) handleCommand(value)
            }.apply {
                setOnDismissListener {
                    commandDialog = null
                    if (!shuttingDown && stateLabel?.text.toString().equals("Ввод текста",true)) setState("ГОТОВ")
                }
            }
            field.requestFocus()
            field.post {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            setState("ВВОД ТЕКСТА")
        } catch (_: Exception) { setState("НЕ УДАЛОСЬ ОТКРЫТЬ ВВОД") }
    }

    private fun scheduleIfRequested(raw: String): Boolean {
        val match = Regex("(?i)\\bв\\s+(\\d{1,2}):(\\d{2})\\b").find(raw) ?: return false
        val hour = match.groupValues[1].toIntOrNull() ?: return false
        val minute = match.groupValues[2].toIntOrNull() ?: return false
        if (hour !in 0..23 || minute !in 0..59) { setState("НЕВЕРНОЕ ВРЕМЯ"); return true }
        val command = raw.removeRange(match.range).trim()
        if (command.isBlank()) { setState("ДОБАВЬ КОМАНДУ"); return true }
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        try {
            val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
            VoxScheduleManager.schedule(this, id, calendar.timeInMillis, hour, minute, command)
            setState("ЗАПЛАНИРОВАНО НА %02d:%02d".format(hour, minute))
            return true
        } catch (_: Exception) { setState("НЕ УДАЛОСЬ ЗАПЛАНИРОВАТЬ"); return true }
    }

    private fun handleCommand(raw: String, onComplete: (() -> Unit)? = null) {
        if (scheduleIfRequested(raw)) {
            onComplete?.invoke()
            return
        }
        commandScope.launch {
            try {
                val results = commandRouter.execute(raw)
                if (results.isEmpty()) {
                    handleCommandLegacy(raw)
                } else {
                    results.forEach { result ->
                        when (result) {
                            is CommandResult.Ok -> setState(result.message)
                            is CommandResult.Cancelled -> setState(result.message)
                            is CommandResult.NeedsAiOrSearch -> {
                                if (!scheduleIfRequested(result.rawQuery)) handleCommandLegacy(result.rawQuery)
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                android.util.Log.e("VOX-FloatingService", "Ошибка общего маршрутизатора команд", error)
                setState("НЕ УДАЛОСЬ ВЫПОЛНИТЬ")
            } finally {
                onComplete?.invoke()
            }
        }
    }

    private fun handleCommandLegacy(raw: String) {
        val c = raw.lowercase(Locale("ru")).trim()
        setState("ВЫПОЛНЯЮ")
        try {
            when {
                c.contains("следующ") || c.contains("дальше") -> {
                    sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT); setState("СЛЕДУЮЩИЙ ТРЕК")
                }
                c.contains("предыдущ") || c.contains("назад трек") -> {
                    sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS); setState("ПРЕДЫДУЩИЙ ТРЕК")
                }
                c.contains("пауза") -> {
                    sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE); setState("ПАУЗА")
                }
                c.contains("продолж") || c == "плей" -> {
                    sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY); setState("ВОСПРОИЗВЕДЕНИЕ")
                }
                (c.contains("музык") || c.contains("песн") || c.contains("трек")) &&
                    (c.contains("включи") || c.contains("вруби") || c.contains("поставь") || c.contains("найди") || c.contains("послушай") || c.contains("воспроизведи")) -> {
                    setState(commandRouter.search(raw, VoxSearch.App.YOUTUBE_MUSIC))
                }
                (c.contains("telegram") || c.contains("телеграм") || c.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(c)) &&
                    (c.contains("напиши") || c.contains("отправь") || c.contains("сообщение")) -> {
                    val msg = (Regex("(?i)(напиши|отправь|сообщение)").find(raw)?.let { raw.substring(it.range.last + 1) } ?: "").trim()
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, msg.ifBlank { raw })
                        setPackage("org.telegram.messenger")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (packageManager.resolveActivity(send, 0) != null) {
                        startActivity(send)
                        setState("ВЫБЕРИ ЧАТ И ОТПРАВЬ")
                    } else setState("TELEGRAM НЕ НАЙДЕН")
                }
                c.contains("telegram") || c.contains("телеграм") || c.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(c) ->
                    launchPackage("org.telegram.messenger", "TELEGRAM")
                c.contains("whatsapp") || c.contains("вотсап") -> launchPackage("com.whatsapp", "WHATSAPP")
                c.contains("youtube") || c.contains("ютуб") -> {
                    if (VoxSearch.openYouTubeOnly(raw)) launchPackage("com.google.android.youtube", "YOUTUBE")
                    else setState(commandRouter.search(raw, VoxSearch.App.YOUTUBE))
                }
                c.contains("открой настройки") || c.contains("запусти настройки") -> {
                    startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("НАСТРОЙКИ")
                }
                c.contains("wi-fi") || c.contains("вайфай") || c.contains("вай фай") -> {
                    startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("WI-FI")
                }
                c.contains("bluetooth") || c.contains("блютуз") -> {
                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("BLUETOOTH")
                }
                c.contains("мобильн") && (c.contains("интернет") || c.contains("сеть")) -> {
                    startActivity(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("МОБИЛЬНАЯ СЕТЬ")
                }
                c.contains("экран") || c.contains("яркост") -> {
                    startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("НАСТРОЙКИ ЭКРАНА")
                }
                c.contains("звук") || c.contains("громкост") || c.contains("без звука") -> {
                    startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("НАСТРОЙКИ ЗВУКА")
                }
                c.contains("батаре") || c.contains("энергосбереж") -> {
                    startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("БАТАРЕЯ")
                }
                c.contains("открой камеру") || c.contains("запусти камеру") || c == "камера" -> {
                    startActivity(Intent("android.media.action.IMAGE_CAPTURE").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("КАМЕРА")
                }
                c.contains("карты") || c.contains("навигатор") || c.contains("маршрут") -> {
                    val query = raw.replace(Regex("(?i)(открой|запусти|построй|покажи)?\\s*(карты|навигатор|маршрут( до)?)"), "").trim()
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query.ifBlank { "рядом" }))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    setState("КАРТЫ")
                }
                c.contains("поставь таймер") || c.contains("таймер на") -> {
                    val mins = Regex("(\\d+)\\s*(?:минут|мин)").find(c)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val secs = Regex("(\\d+)\\s*(?:секунд|сек)").find(c)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    if (mins + secs <= 0) { setState("НЕ УКАЗАНО ВРЕМЯ"); return }
                    startActivity(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, mins * 60 + secs)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, "VOX").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    setState("ТАЙМЕР")
                }
                c.contains("найди") || c.contains("поищи") || c.contains("поиск") || c.contains("загугли") -> {
                    setState(commandRouter.search(raw))
                }
                c.contains("открой браузер") || c.contains("интернет") -> {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://yandex.ru")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    setState("БРАУЗЕР")
                }
                c.contains("который час") || c.contains("сколько времени") -> {
                    setState("СЕЙЧАС " + java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date()))
                }
                c.contains("какая дата") || c.contains("какое сегодня число") -> {
                    setState(java.text.SimpleDateFormat("d MMM yyyy", Locale("ru")).format(java.util.Date()).uppercase(Locale("ru")))
                }
                c.contains("открой календарь") || c.contains("запусти календарь") -> {
                    startActivity(Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_CALENDAR").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("КАЛЕНДАРЬ")
                }
                c.contains("открой контакты") -> {
                    startActivity(Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("КОНТАКТЫ")
                }
                c.contains("позвони") || c.contains("набери номер") -> {
                    val number = Regex("[+0-9][+0-9 ()-]{5,}").find(raw)?.value?.trim()
                    if (number.isNullOrBlank()) setState("НАЗОВИ НОМЕР")
                    else { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); setState("НАБОР НОМЕРА") }
                }
                else -> {
                    val app = findApp(raw)
                    if (app != null) {
                        startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        setState("ОТКРЫВАЮ")
                    } else {
                        setState(commandRouter.search(raw))
                    }
                }
            }
        } catch (_: Exception) {
            setState("НЕ УДАЛОСЬ ВЫПОЛНИТЬ")
        }
    }


    private fun sendMediaKey(keyCode: Int) {
        val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val now = android.os.SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun launchPackage(pkg: String, label: String) {
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch == null) { setState("$label НЕ НАЙДЕН"); return }
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        setState("ОТКРЫВАЮ $label")
    }

    private fun findApp(spoken: String): Intent? {
        val key = spoken.lowercase(Locale("ru"))
            .replace(Regex("^(открой|запусти|включи)\\s+"), "").trim()
        if (key.isBlank()) return null
        val common = mapOf(
            "телефон" to "com.google.android.dialer",
            "звонилку" to "com.google.android.dialer",
            "калькулятор" to "com.google.android.calculator",
            "почту" to "com.google.android.gm",
            "gmail" to "com.google.android.gm",
            "фото" to "com.google.android.photos",
            "галерею" to "com.google.android.apps.photos"
        )
        common[key]?.let { packageManager.getLaunchIntentForPackage(it)?.let { intent -> return intent } }
        val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        for (app in apps) {
            val name = packageManager.getApplicationLabel(app).toString().lowercase(Locale("ru"))
            if (name == key || name.contains(key) || key.contains(name)) {
                packageManager.getLaunchIntentForPackage(app.packageName)?.let { return it }
            }
        }
        return null
    }

    override fun onDestroy() {
        shuttingDown = true
        commandDialog?.dismiss()
        commandDialog = null
        pixelOrbit?.setActive(false)
        islandBorder?.setActive(false)
        stopListening()
        island?.let { view ->
            view.animate().alpha(0f).scaleX(.9f).scaleY(.9f).setDuration(120).withEndAction {
                try { wm?.removeView(view) } catch (_: Exception) {}
            }.start()
        }
        island = null
        commandScope.cancel()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_SET_THINKING = "com.botcore.vox.action.SET_THINKING"
        const val ACTION_APPEARANCE_CHANGED = "com.botcore.vox.action.APPEARANCE_CHANGED"
        const val EXTRA_THINKING = "thinking"
    }
}
