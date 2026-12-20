package com.botcore.vox

import android.Manifest
import android.app.Service
import android.app.AlertDialog
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.widget.EditText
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
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.KeyEvent
import android.media.AudioManager
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCharacteristics
import android.content.ClipboardManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.CalendarContract
import java.util.Locale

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
    private var mic: TextView? = null
    private var pulse: AnimatorSet? = null
    private var idleAnim: AnimatorSet? = null
    private var micIdleAnim: ObjectAnimator? = null
    private var torchOn = false
    private var isPressedDown = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun black(radius: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radius).toFloat()
        setColor(Color.rgb(0, 0, 0))
        setStroke(dp(1), Color.rgb(37, 39, 41))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val scheduled = intent?.getStringExtra("vox_scheduled_command")
        if (!scheduled.isNullOrBlank()) startScheduledForeground()
        if (island != null) {
            if (!scheduled.isNullOrBlank()) handleCommand(scheduled)
            return START_STICKY
        }
        if (!scheduled.isNullOrBlank() && !Settings.canDrawOverlays(this)) {
            handleCommand(scheduled)
            stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(11), dp(7))
            background = black(30)
            elevation = dp(16).toFloat()
            alpha = 0f
            scaleX = .88f
            scaleY = .88f
        }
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
        root.addView(mark, LinearLayout.LayoutParams(dp(32), dp(32)))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(7), 0)
        }
        textCol.addView(TextView(this).apply {
            text = "VOX"
            textSize = 12f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = .08f
        })
        stateLabel = TextView(this).apply {
            text = "ГОТОВ"
            textSize = 8f
            setTextColor(Color.rgb(145, 148, 151))
            letterSpacing = .10f
        }
        textCol.addView(stateLabel)
        root.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        mic = TextView(this).apply {
            text = "●"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(22, 23, 24))
                setStroke(dp(1), Color.rgb(62, 64, 66))
            }
        }
        root.addView(mic, LinearLayout.LayoutParams(dp(32), dp(32)))
        val close = TextView(this).apply {
            text = "×"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(155, 158, 160))
            contentDescription = "Выключить островок"
            setOnClickListener { stopSelf() }
        }
        root.addView(close, LinearLayout.LayoutParams(dp(24), dp(32)))

        root.setOnClickListener { if (listening) stopListening() else startListening() }
        root.setOnLongClickListener { showTextInput(); true }
        root.contentDescription = "VOX. Нажми для голоса, удерживай для ввода текста"
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    isPressedDown = true
                    moved = false
                    downX = event.rawX.toInt()
                    downY = event.rawY.toInt()
                    startX = params?.x ?: 0
                    startY = params?.y ?: 0
                    pauseIdleAnimation()
                    root.animate().cancel()
                    root.animate().scaleX(0.92f).scaleY(0.92f).alpha(0.96f)
                        .setDuration(90).setInterpolator(DecelerateInterpolator()).start()
                    mic?.animate()?.scaleX(1.12f)?.scaleY(1.12f)?.alpha(1f)
                        ?.setDuration(90)?.start()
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
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isPressedDown = false
                    root.animate().cancel()
                    root.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(260).setInterpolator(OvershootInterpolator(2.2f))
                        .withEndAction { if (!listening && !isPressedDown) startIdleAnimation() }
                        .start()
                    if (!listening) {
                        mic?.animate()?.scaleX(1f)?.scaleY(1f)?.alpha(1f)?.setDuration(180)?.start()
                    }
                    if (event.action == MotionEvent.ACTION_UP && !moved) {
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
            dp(176), dp(50), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = dp(12) }
        try {
            wm?.addView(root, params)
            island = root
            if (!scheduled.isNullOrBlank()) root.postDelayed({ handleCommand(scheduled) }, 350)
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { startIdleAnimation() }
                .start()
        } catch (_: Exception) { stopSelf() }
        return START_STICKY
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setState("НУЖЕН МИКРОФОН")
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
                override fun onReadyForSpeech(params: Bundle?) { listening = true; pauseIdleAnimation(); island?.scaleX = 1f; island?.scaleY = 1f; island?.alpha = 1f; setState("СЛУШАЮ"); animateMic(true) }
                override fun onBeginningOfSpeech() { listening = true; setState("ГОВОРИ"); animateMic(true) }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { setState("ОБРАБОТКА"); animateMic(false) }
                override fun onError(error: Int) {
                    listening = false
                    animateMic(false)
                    setState(if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "НЕТ ДОСТУПА" else "ГОТОВ")
                    releaseSpeech()
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    animateMic(false)
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    releaseSpeech()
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
    }

    private fun releaseSpeech() {
        try { speech?.destroy() } catch (_: Exception) {}
        speech = null
    }

    private fun setState(value: String) {
        stateLabel?.text = value
    }

    private fun animateMic(active: Boolean) {
        pulse?.cancel()
        pulse = null
        val target = mic ?: return
        if (active) {
            val x = ObjectAnimator.ofFloat(target, "scaleX", 1f, 1.16f).apply {
                duration = 520; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            }
            val y = ObjectAnimator.ofFloat(target, "scaleY", 1f, 1.16f).apply {
                duration = 520; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            }
            pulse = AnimatorSet().apply { playTogether(x, y); start() }
        } else {
            target.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            if (!isPressedDown) startIdleAnimation()
        }
    }

    private fun startIdleAnimation() {
        val root = island ?: return
        if (idleAnim?.isRunning == true || isPressedDown) return
        pauseIdleAnimation()
        val sx = ObjectAnimator.ofFloat(root, "scaleX", 1f, 1.032f).apply {
            duration = 2400
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val sy = ObjectAnimator.ofFloat(root, "scaleY", 1f, 1.032f).apply {
            duration = 2400
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val al = ObjectAnimator.ofFloat(root, "alpha", 0.95f, 1f).apply {
            duration = 2400
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        idleAnim = AnimatorSet().apply {
            playTogether(sx, sy, al)
            start()
        }
        if (!listening) {
            mic?.let { dot ->
                micIdleAnim = ObjectAnimator.ofFloat(dot, "alpha", 0.68f, 1f).apply {
                    duration = 1600
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }
        }
    }

    private fun pauseIdleAnimation() {
        idleAnim?.cancel()
        idleAnim = null
        micIdleAnim?.cancel()
        micIdleAnim = null
    }



    private fun startScheduledForeground() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel("vox_scheduled", "Запланированные действия VOX", NotificationManager.IMPORTANCE_LOW))
            }
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            val content = launch?.let {
                PendingIntent.getActivity(this, 771, it, PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))
            }
            val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "vox_scheduled")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("VOX выполняет запланированное действие")
                .setContentText("Обрабатываю твою команду")
                .setOngoing(true).setContentIntent(content).build()
            else Notification.Builder(this).setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("VOX выполняет запланированное действие")
                .setContentText("Обрабатываю твою команду").setOngoing(true).build()
            startForeground(771, notification)
        } catch (_: Exception) {}
    }

    private fun showTextInput() {
        try {
            val field = EditText(this).apply {
                hint = "Команда или: в 10:40 ..."
                setTextColor(Color.WHITE)
                setHintTextColor(Color.LTGRAY)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = black(14)
            }
            val dialog = AlertDialog.Builder(this)
                .setTitle("Команда VOX")
                .setView(field)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Выполнить") { _, _ ->
                    val value = field.text?.toString()?.trim().orEmpty()
                    if (value.isNotBlank()) handleCommand(value)
                }.create()
            dialog.window?.setType(if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE)
            dialog.show()
            dialog.window?.setType(if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE)
            dialog.window?.setLayout(dp(320), -2)
            field.requestFocus()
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
            val alarmIntent = Intent(this, ScheduledActionReceiver::class.java).putExtra("command", command).putExtra("id", id)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val pending = PendingIntent.getBroadcast(this, id, alarmIntent, flags)
            val alarms = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, calendar.timeInMillis, pending)
            getSharedPreferences("vox_scheduled", Context.MODE_PRIVATE).edit().putString(id.toString(), "$hour:$minute|$command").apply()
            setState("ЗАПЛАНИРОВАНО НА %02d:%02d".format(hour, minute))
            return true
        } catch (_: Exception) { setState("НЕ УДАЛОСЬ ЗАПЛАНИРОВАТЬ"); return true }
    }

    private fun handleCommand(raw: String) {
        if (scheduleIfRequested(raw)) return
        val parts = splitMultiCommands(raw)
        if (parts.size > 1) {
            parts.forEachIndexed { idx, part ->
                val delay = idx * 450L
                val view = island
                if (view != null && delay > 0L) view.postDelayed({ executeSingleFloatingCommand(part) }, delay)
                else executeSingleFloatingCommand(part)
            }
            return
        }
        executeSingleFloatingCommand(raw)
    }

    private fun executeSingleFloatingCommand(raw: String) {
        val c = raw.lowercase(Locale("ru")).trim()
        setState("ВЫПОЛНЯЮ")
        try {
            when {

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
                tryHandleMusicCommand(raw) -> Unit
                tryHandleSmartDeviceCommand(c, raw) -> Unit
                c.contains("telegram") || c.contains("телеграм") || c.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(c) ->
                    launchPackage("org.telegram.messenger", "TELEGRAM")
                c.contains("whatsapp") || c.contains("вотсап") -> launchPackage("com.whatsapp", "WHATSAPP")
                c.contains("youtube") || c.contains("ютуб") -> launchPackage("com.google.android.youtube", "YOUTUBE")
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
                    val q = raw.replace(Regex("(?i)(найди|поищи|поиск|загугли)"), "").trim()
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://yandex.ru/search/?text=" + Uri.encode(q))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    setState("ПОИСК")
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
                isWebSearchRequest(c) -> {
                    openWebSearch(raw)
                }
                else -> {
                    val app = findApp(raw)
                    if (app != null) {
                        startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        setState("ОТКРЫВАЮ")
                    } else {
                        openWebSearch(raw)
                    }
                }
            }
        } catch (_: Exception) {
            setState("НЕ УДАЛОСЬ ВЫПОЛНИТЬ")
        }
    }

    private fun isWebSearchRequest(command: String): Boolean {
        val c = command.trim().lowercase(Locale("ru"))
        return listOf(
            "найди", "поищи", "поиск", "загугли", "найди в интернете",
            "что такое ", "кто такой ", "кто такая ", "сколько стоит ",
            "сколько сейчас стоит ", "как ", "почему ", "когда ",
            "какие ", "какая ", "какой ", "где находится ",
            "новости ", "что произошло "
        ).any { c.startsWith(it) }
    }

    private fun parseMusicQuery(raw: String): Pair<Boolean, String> {
        val pattern = Regex("(?i)^\\s*(?:пожалуйста[\\s,]+)?(?:включи|включить|поставь|запусти|открой)\\s+(?:мне\\s+)?музык[уиа](?:[\\s,:-]+(.*))?$")
        val match = pattern.find(raw.trim().trimEnd('.', '!', '?')) ?: return false to ""
        val query = match.groupValues.getOrNull(1)
            ?.trim()
            ?.trim('"', '«', '»', '.', '!', '?')
            .orEmpty()
        return true to query
    }

    private fun openUrlInDefaultBrowser(url: String): Boolean {
        val uri = Uri.parse(url)
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val browserPackage = try {
            packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo
                ?.packageName
                ?.takeIf { it.isNotBlank() && it != "android" }
        } catch (_: Exception) {
            null
        }
        val intents = buildList {
            if (browserPackage != null) {
                add(Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    setPackage(browserPackage)
                })
            }
            add(Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
        for (intent in intents) {
            try {
                startActivity(intent)
                return true
            } catch (_: android.content.ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            } catch (_: Exception) {
                continue
            }
        }
        return false
    }

    private fun tryHandleMusicCommand(raw: String): Boolean {
        val (matched, query) = parseMusicQuery(raw)
        if (!matched) return false
        val encoded = if (query.isNotEmpty()) Uri.encode(query) else ""
        val primaryUrl = if (query.isEmpty()) "https://music.youtube.com/" else "https://music.youtube.com/search?q=$encoded"
        val fallbackUrl = if (query.isEmpty()) "https://www.youtube.com/" else "https://www.youtube.com/results?search_query=$encoded"
        when {
            openUrlInDefaultBrowser(primaryUrl) -> {
                setState(if (query.isEmpty()) "YOUTUBE MUSIC" else "ПОИСК МУЗЫКИ")
            }
            openUrlInDefaultBrowser(fallbackUrl) -> {
                setState(if (query.isEmpty()) "YOUTUBE" else "YOUTUBE ПОИСК")
            }
            else -> {
                setState("БРАУЗЕР НЕ НАЙДЕН")
            }
        }
        return true
    }

    private fun isNetworkAvailable(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= 23) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun splitMultiCommands(raw: String): List<String> {
        val text = raw.trim()
        val explicit = Regex("(?i)\\s+(?:и потом|а потом|потом|затем)\\s+").split(text)
            .map { it.trim().trimEnd('.', '!', '?') }
            .filter { it.isNotBlank() }
        return if (explicit.size > 1) explicit else listOf(text)
    }

    private fun setFlashlight(enable: Boolean): Boolean {
        return try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false
            cm.setTorchMode(cameraId, enable)
            torchOn = enable
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun sendMediaKey(keyCode: Int): Boolean {
        return try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun evaluateSimpleCalc(raw: String): String? {
        val pct = Regex("(?i)(\\d+(?:[.,]\\d+)?)\\s*%\\s*(?:от|of)\\s*(\\d+(?:[.,]\\d+)?)").find(raw)
        if (pct != null) {
            val p = pct.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
            val b = pct.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
            val res = b * p / 100.0
            return if (res % 1.0 == 0.0) res.toLong().toString() else String.format(Locale.US, "%.2f", res)
        }
        val expr = Regex("(?i)(\\d+(?:[.,]\\d+)?)\\s*([+\\-*/×÷])\\s*(\\d+(?:[.,]\\d+)?)").find(raw) ?: return null
        val a = expr.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val op = expr.groupValues[2]
        val b = expr.groupValues[3].replace(',', '.').toDoubleOrNull() ?: return null
        val res = when (op) {
            "+" -> a + b
            "-" -> a - b
            "*", "×" -> a * b
            "/", "÷" -> if (b == 0.0) return "на ноль делить нельзя" else a / b
            else -> return null
        }
        return if (res % 1.0 == 0.0) res.toLong().toString() else String.format(Locale.US, "%.2f", res)
    }

    private fun tryHandleSmartDeviceCommand(c: String, raw: String): Boolean {
        // Flashlight
        if (c.contains("фонарик")) {
            val turnOff = c.contains("выключи") || c.contains("отключи") || c.contains("погаси")
            val target = if (turnOff) false else if (c.contains("включи") || c.contains("зажги")) true else !torchOn
            setState(if (setFlashlight(target)) (if (target) "ФОНАРИК ВКЛ" else "ФОНАРИК ВЫКЛ") else "НЕТ ФОНАРИКА")
            return true
        }
        // Volume controls
        if (c.contains("громче") || c.contains("прибавь звук") || c.contains("увеличь громкост")) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            setState("ГРОМЧЕ")
            return true
        }
        if (c.contains("тише") || c.contains("убавь звук") || c.contains("уменьши громкост")) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            setState("ТИШЕ")
            return true
        }
        if (c.contains("выключи звук") || c.contains("без звука")) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
            setState("ЗВУК ВЫКЛ")
            return true
        }
        Regex("громкост[ьи]?\\s*(?:на\\s*)?(\\d{1,3})\\s*%?").find(c)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: 50
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * pct / 100f).toInt(), AudioManager.FLAG_SHOW_UI)
            setState("ГРОМКОСТЬ $pct%")
            return true
        }
        // Media controls
        when {
            c == "пауза" || c.contains("поставь на паузу") || c.contains("останови музык") || c == "стоп" -> {
                setState(if (sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)) "ПАУЗА" else "ОШИБКА МЕДИА"); return true
            }
            c == "продолжи" || c.contains("возобнови") || c == "играй" -> {
                setState(if (sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)) "ВОСПРОИЗВЕДЕНИЕ" else "ОШИБКА МЕДИА"); return true
            }
            c.contains("следующий трек") || c.contains("переключи трек") || c.contains("дальше трек") -> {
                setState(if (sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)) "СЛЕД. ТРЕК" else "ОШИБКА МЕДИА"); return true
            }
            c.contains("предыдущий трек") || c.contains("прошлый трек") || c.contains("назад трек") -> {
                setState(if (sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)) "ПРЕД. ТРЕК" else "ОШИБКА МЕДИА"); return true
            }
        }
        // Alarm
        if (c.contains("будильник")) {
            val tm = Regex("(\\d{1,2})[:\\s](\\d{2})").find(c)
            val hourOnly = Regex("на\\s+(\\d{1,2})\\s*(утра|вечера|дня|ночи)?").find(c)
            val hour = tm?.groupValues?.get(1)?.toIntOrNull()
                ?: hourOnly?.groupValues?.get(1)?.toIntOrNull()?.let { h ->
                    val mod = hourOnly.groupValues[2]
                    if ((mod == "вечера" || mod == "дня") && h < 12) h + 12 else h
                }
            val minute = tm?.groupValues?.get(2)?.toIntOrNull() ?: 0
            if (hour != null && hour in 0..23 && minute in 0..59) {
                try {
                    startActivity(
                        Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, hour)
                            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                            .putExtra(AlarmClock.EXTRA_MESSAGE, "VOX")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    setState(String.format(Locale.getDefault(), "БУДИЛЬНИК %02d:%02d", hour, minute))
                } catch (_: Exception) { setState("ОШИБКА БУДИЛЬНИКА") }
            } else {
                setState("УКАЖИ ВРЕМЯ")
            }
            return true
        }
        // Calendar event
        if (c.contains("добавь встречу") || c.contains("добавь событие") || c.contains("напоминание") || c.contains("создай встречу")) {
            val title = raw.replace(Regex("(?i)(добавь встречу|добавь событие|создай встречу|создай напоминание|напоминание)"), "").trim()
            try {
                startActivity(
                    Intent(Intent.ACTION_INSERT)
                        .setData(CalendarContract.Events.CONTENT_URI)
                        .putExtra(CalendarContract.Events.TITLE, title.ifBlank { "Событие VOX" })
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                setState("КАЛЕНДАРЬ")
            } catch (_: Exception) { setState("КАЛЕНДАРЬ НЕ НАЙДЕН") }
            return true
        }
        // Clipboard
        if (c.contains("что в буфере") || c.contains("прочитай буфер")) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            setState(if (clip.isBlank()) "БУФЕР ПУСТ" else clip.take(24).uppercase(Locale("ru")))
            return true
        }
        // Calculator
        if (c.contains("сколько будет") || c.contains("посчитай") || Regex("\\d+\\s*%\\s*от\\s*\\d+").containsMatchIn(c)) {
            evaluateSimpleCalc(raw)?.let { result ->
                setState("= $result")
                return true
            }
        }
        return false
    }

    private fun openWebSearch(raw: String) {
        val query = raw.trim()
        if (query.isBlank()) {
            setState("СКАЖИ, ЧТО НАЙТИ")
            return
        }
        if (!isNetworkAvailable()) {
            setState("НЕТ ИНТЕРНЕТА")
            return
        }
        try {
            val uri = Uri.parse("https://yandex.ru/search/?text=" + Uri.encode(query))
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            setState("ПОИСК В ИНТЕРНЕТЕ")
        } catch (_: Exception) {
            setState("НЕ УДАЛОСЬ ОТКРЫТЬ БРАУЗЕР")
        }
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
        pauseIdleAnimation()
        stopListening()
        island?.let { view ->
            view.animate().alpha(0f).scaleX(.9f).scaleY(.9f).setDuration(120).withEndAction {
                try { wm?.removeView(view) } catch (_: Exception) {}
            }.start()
        }
        island = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
