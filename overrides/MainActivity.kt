package com.botcore.vox

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val prefs by lazy { getSharedPreferences("vox_local", Context.MODE_PRIVATE) }
    private val bg = Color.rgb(10, 11, 12)
    private val surface = Color.rgb(22, 24, 26)
    private val surface2 = Color.rgb(29, 32, 34)
    private val line = Color.rgb(65, 69, 72)
    private val white = Color.rgb(240, 242, 243)
    private val muted = Color.rgb(151, 158, 162)
    private val accent = Color.rgb(170, 207, 207)
    private lateinit var body: LinearLayout
    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var currentTab = "home"
    private var statusText = "Готов к работе"
    private var isListening = false
    private var mainOrb: TextView? = null
    private var chatDrawer: PopupWindow? = null
    private var showingChatId: String? = null
    private val promptHandler = Handler(Looper.getMainLooper())
    private var promptRunnable: Runnable? = null
    private var hourlyPromptRunnable: Runnable? = null
    private var homePromptView: TextView? = null
    private var commandFieldView: EditText? = null
    private var micButtonView: TextView? = null
    private var sendButtonView: TextView? = null
    private var voiceDictationActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        tts = TextToSpeech(this, this)
        refreshHomePrompt(force = true)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(18), dp(14), dp(18), dp(12)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER; setPadding(0, 0, 0, dp(12)) }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(24)
            setPadding(dp(9), dp(7), dp(8), dp(7))
            elevation = dp(3).toFloat()
        }
        val commandField = EditText(this).apply {
            hint = "Напиши команду VOX..."
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            maxLines = 3
            minLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setPadding(dp(9), dp(8), dp(6), dp(8))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                    val value = text.toString().trim()
                    if (value.isNotBlank()) { text.clear(); execute(value) }
                    true
                } else false
            }
        }
        commandFieldView = commandField
        composer.addView(commandField, LinearLayout.LayoutParams(0, -2, 1f))
        val micButton = TextView(this).apply {
            text = "●"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(white)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(37,40,42)); setStroke(dp(1), Color.argb(65,220,235,235)) }
            setOnClickListener { if (isListening) stopListening() else startListening() }
        }
        micButtonView = micButton
        composer.addView(micButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        val sendButton = TextView(this).apply {
            text = "↑"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(accent)
            setPadding(dp(8), 0, dp(4), 0)
            setOnClickListener {
                val value = commandField.text.toString().trim()
                if (value.isNotBlank()) { commandField.text.clear(); execute(value) }
            }
        }
        sendButtonView = sendButton
        sendButton.visibility = View.GONE
        commandField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                sendButton.visibility = if (!voiceDictationActive && !isListening && !s.isNullOrBlank()) View.VISIBLE else View.GONE
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        composer.addView(sendButton, LinearLayout.LayoutParams(dp(38), dp(44)))
        root.addView(composer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = glass(22)
            setPadding(dp(5), dp(6), dp(5), dp(6))
            elevation = dp(4).toFloat()
        }
        dock.addView(navItem("◉", "Разговор") { showConversation() }, weightLp())
        dock.addView(navItem("⌘", "Команды") { showCommands() }, weightLp())
        dock.addView(navItem("▤", "Планы") { showPlans() }, weightLp())
        dock.addView(navItem("↗", "Открыть") { openAppsDialog() }, weightLp())
        dock.addView(navItem("+", "Создать") { createCommandDialog() }, weightLp())
        dock.addView(navItem("⚙", "Голос") { showVoiceSettings() }, weightLp())
        root.addView(dock, LinearLayout.LayoutParams(-1, dp(66)))
        setContentView(root); showConversation()
    }

    private fun promptOptions(): List<String> = listOf(
        "Какие планы?", "Чем займёмся?", "О чём думаешь?", "Что делаем?",
        "С чего начнём?", "Есть идеи?", "Что у тебя на уме?",
        "Куда направим энергию?", "Что сегодня создаём?", "Готов что-нибудь замутить?"
    )

    private fun refreshHomePrompt(force: Boolean = false) {
        val hourKey = SimpleDateFormat("yyyyMMddHH", Locale.getDefault()).format(Date())
        val savedHour = prefs.getString("home_prompt_hour", "") ?: ""
        if (force || savedHour != hourKey) {
            val previous = prefs.getString("home_prompt", "") ?: ""
            val choices = promptOptions().filter { it != previous }
            val next = choices.randomOrNull() ?: promptOptions().first()
            prefs.edit().putString("home_prompt", next).putString("home_prompt_hour", hourKey).apply()
            homePromptView?.let { view ->
                if (view.isAttachedToWindow && currentTab == "conversation") {
                    view.animate().alpha(0f).setDuration(180).withEndAction {
                        view.text = next
                        view.animate().alpha(1f).setDuration(260).start()
                    }.start()
                }
            }
        }
    }

    private fun scheduleHourlyPromptRefresh() {
        hourlyPromptRunnable?.let { promptHandler.removeCallbacks(it) }
        val nextHour = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.HOUR_OF_DAY, 1)
        }.timeInMillis
        val task = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                refreshHomePrompt()
                scheduleHourlyPromptRefresh()
            }
        }
        hourlyPromptRunnable = task
        promptHandler.postDelayed(task, (nextHour - System.currentTimeMillis()).coerceAtLeast(1000L))
    }

    override fun onResume() {
        super.onResume()
        refreshHomePrompt()
        scheduleHourlyPromptRefresh()
    }

    private fun showHome() {
        showConversation()
    }

    private fun showConversation() {
        currentTab = "conversation"
        promptRunnable?.let { promptHandler.removeCallbacks(it) }
        homePromptView = null
        refreshHomePrompt()
        body.removeAllViews()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(12))
        }
        top.addView(label("☰", 23f, white, true).apply {
            gravity = Gravity.CENTER
            background = selectableGlass()
            setPadding(dp(13), dp(8), dp(13), dp(8))
            setOnClickListener { showChatDrawer() }
        })
        body.addView(top, fullLp(bottom = 8))

        val prompt = label(prefs.getString("home_prompt", "Какие планы?") ?: "Какие планы?", 25f, white, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(dp(12), dp(110), dp(12), dp(110))
            alpha = 1f
        }
        homePromptView = prompt
        body.addView(prompt, fullLp(top = 8, bottom = 8))
        val recent = currentChat().optJSONArray("messages") ?: JSONArray()
        val from = (recent.length() - 4).coerceAtLeast(0)
        for (i in from until recent.length()) {
            val msg = recent.optJSONObject(i) ?: continue
            val userMessage = msg.optString("role") == "user"
            body.addView(card().apply {
                addView(label(if (userMessage) "ТЫ" else "VOX", 9f, accent, true))
                addView(label(msg.optString("text"), 13f, white).apply { setPadding(0, dp(5), 0, 0) })
            }, fullLp(bottom = 7))
        }
        animateScreen()
    }

    private fun showPlans() {
        currentTab = "plans"
        body.removeAllViews()
        body.addView(label("ПЛАНИРОВАНИЕ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(10)) })
        body.addView(label("Планы на сегодня", 28f, white, true).apply { setPadding(0, 0, 0, dp(14)) })
        val plans = plansForToday()
        if (plans.isEmpty()) {
            body.addView(card().apply {
                addView(label("Пока день свободен", 15f, white, true))
                addView(label("Продиктуй «Запиши план на сегодня: …» или отправь /план …", 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
            }, fullLp(bottom = 10))
        } else {
            plans.forEach { plan ->
                val id = plan.optString("id")
                body.addView(card().apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val done = CheckBox(this@MainActivity).apply {
                        buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                        isChecked = plan.optBoolean("done", false)
                        setOnCheckedChangeListener { _, checked -> updatePlanDone(id, checked) }
                    }
                    addView(done)
                    addView(label(plan.optString("text"), 14f, white, !plan.optBoolean("done", false)).apply {
                        if (plan.optBoolean("done", false)) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(label("×", 21f, muted).apply {
                        setPadding(dp(10), dp(4), dp(4), dp(4))
                        setOnClickListener { deletePlan(id); showPlans() }
                    })
                }, fullLp(bottom = 8))
            }
        }
        body.addView(actionChip("+ ДОБАВИТЬ ПЛАН") { addPlanDialog() }, fullLp(top = 12))
        animateScreen()
    }

    private fun showHistory() {
        currentTab = "history"
        body.removeAllViews()
        body.addView(label("АКТИВНОСТЬ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(12)) })
        body.addView(label("История", 30f, white, true).apply { setPadding(0, 0, 0, dp(14)) })
        val entries = prefs.getString("history", "")?.lines()?.filter { it.isNotBlank() } ?: emptyList()
        if (entries.isEmpty()) body.addView(label("Здесь появятся выполненные команды.", 14f, muted))
        else entries.forEach { entry -> body.addView(quickCard(entry, "Локальная запись") {}, fullLp(bottom = 8)) }
        body.addView(actionChip("ОЧИСТИТЬ ИСТОРИЮ") { prefs.edit().remove("history").apply(); showHistory() }, fullLp(top = 12))
        animateScreen()
    }

    private fun animateComposerMic(active: Boolean, level: Float = 0f) {
        val mic = micButtonView ?: return
        if (active) {
            val scale = (1.05f + (level.coerceIn(0f, 10f) / 10f) * .22f).coerceIn(1.05f, 1.27f)
            mic.animate().scaleX(scale).scaleY(scale).setDuration(110).start()
            mic.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(34, 53, 54))
                setStroke(dp(1), accent)
            }
        } else {
            mic.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            mic.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(37,40,42))
                setStroke(dp(1), Color.argb(65,220,235,235))
            }
        }
    }

    private fun putDictation(text: String) {
        val field = commandFieldView ?: return
        if (text.isBlank()) return
        field.setText(text)
        field.setSelection(field.text.length)
    }

    private fun stopListening() {
        try { speech?.stopListening(); speech?.cancel(); speech?.destroy() } catch (_: Exception) {}
        speech = null
        isListening = false
        animateComposerMic(false)
        setStatus("Прослушивание остановлено")
        mainOrb?.text = "◉"
    }

    private fun showCommands() {
        currentTab = "commands"
        body.removeAllViews()
        body.addView(label("КОМАНДЫ И ВОЗМОЖНОСТИ", 10f, accent, true).apply {
            setPadding(0, dp(10), 0, dp(8))
        })
        body.addView(label("Встроенные действия", 22f, white, true).apply {
            setPadding(0, 0, 0, dp(12))
        })
        val examples = listOf(
            "«Открой ТГ / телегу / Telegram»" to "Запускает Telegram",
            "«Открой WhatsApp / YouTube»" to "Запускает установленное приложение",
            "«Открой Instagram / TikTok / VK»" to "Ищет приложение по названию",
            "«Открой камеру»" to "Запускает камеру",
            "«Открой карты» или «Маршрут до дома»" to "Открывает карты",
            "«Открой Wi-Fi / Bluetooth»" to "Переходит в системные настройки",
            "«Открой настройки экрана / звука»" to "Открывает нужный раздел настроек",
            "«Открой календарь / контакты / файлы»" to "Открывает системное приложение",
            "«Позвони +номер»" to "Открывает набор номера без автоматического звонка",
            "«Поставь таймер на 5 минут»" to "Передаёт таймер приложению часов",
            "«Поставь будильник на 07:30»" to "Создаёт будильник в системных часах",
            "«Который час?» или «Какая дата?»" to "Отвечает голосом",
            "«Найди погоду в Осло»" to "Ищет запрос в Яндексе",
            "«Запиши план на сегодня: ...»" to "Сохраняет план на телефоне",
            "«Какие у меня планы?»" to "Зачитывает планы на сегодня"
        )
        examples.forEach { (title, desc) -> body.addView(card().apply {
            addView(label(title, 15f, white, true))
            addView(label(desc, 12f, muted).apply { setPadding(0, dp(5), 0, 0) })
        }, fullLp(bottom = 8)) }

        body.addView(label("МОИ КОМАНДЫ", 10f, muted, true).apply {
            setPadding(0, dp(20), 0, dp(9))
        })
        val commands = loadCommands()
        if (commands.length() == 0) {
            body.addView(card().apply {
                addView(label("Пока нет своих команд", 14f, white, true))
                addView(label("Создай команду через кнопку «Создать» снизу. Например: «Открой рабочее» → запуск нужного приложения.", 12f, muted).apply {
                    setPadding(0, dp(6), 0, 0)
                })
            }, fullLp(bottom = 10))
        } else {
            for (i in 0 until commands.length()) {
                val item = commands.optJSONObject(i) ?: continue
                body.addView(card().apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val textCol = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                    textCol.addView(label(item.optString("phrase"), 14f, white, true))
                    textCol.addView(label(actionDescription(item), 11f, muted).apply { setPadding(0, dp(4), 0, 0) })
                    addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(label("×", 22f, muted).apply {
                        setPadding(dp(12), dp(4), dp(4), dp(4))
                        setOnClickListener { deleteCommand(i); showCommands() }
                    })
                }, fullLp(bottom = 8))
            }
        }
        body.addView(label("ПЛАВАЮЩАЯ КНОПКА", 10f, muted, true).apply {
            setPadding(0, dp(20), 0, dp(9))
        })
        body.addView(card().apply {
            addView(label("Быстрый доступ поверх приложений", 14f, white, true))
            addView(label("Android отдельно спросит разрешение на отображение поверх других окон.", 12f, muted).apply {
                setPadding(0, dp(5), 0, dp(12))
            })
            addView(actionChip("Включить плавающую кнопку") { enableFloating() })
        }, fullLp(bottom = 12))
        body.addView(label("ИСТОРИЯ", 10f, muted, true).apply {
            setPadding(0, dp(16), 0, dp(8))
        })
        body.addView(card().apply {
            addView(label(prefs.getString("history", "Пока команд нет")?.ifBlank { "Пока команд нет" } ?: "Пока команд нет", 12f, muted))
            addView(actionChip("Очистить историю") {
                prefs.edit().remove("history").apply()
                showCommands()
            }.apply { setPadding(0, dp(12), 0, 0) })
        }, fullLp(bottom = 12))
        animateScreen()
    }

    private fun animateScreen() {
        body.alpha = 0f
        body.translationY = dp(10).toFloat()
        body.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun navItem(icon: String, title: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        background = selectableGlass()
        elevation = 0f
        setPadding(dp(2), dp(5), dp(2), dp(5))
        addView(label(icon, 23f, white, true).apply { gravity = Gravity.CENTER })
        addView(label(title, 10f, muted, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
        setOnClickListener { action() }
    }

    private fun quickCard(title: String, desc: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        elevation = 0f
        setPadding(dp(10), dp(12), dp(10), dp(12))
        isClickable = true
        isFocusable = true
        addView(label(title, 14f, white, true))
        addView(label(desc, 11f, muted).apply { setPadding(0, dp(5), 0, 0) })
        setOnClickListener { action() }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(22)
        elevation = dp(1).toFloat()
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun actionChip(text: String, action: () -> Unit) = label(text, 13f, white, true).apply {
        gravity = Gravity.CENTER
        background = glass(16)
        elevation = 0f
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setTextColor(accent)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun startListening() {
        voiceDictationActive = true
        sendButtonView?.visibility = View.GONE
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceDictationActive = false
            sendButtonView?.visibility = if (commandFieldView?.text.isNullOrBlank()) View.GONE else View.VISIBLE
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
            setStatus("Нужно разрешение на микрофон")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceDictationActive = false
            sendButtonView?.visibility = if (commandFieldView?.text.isNullOrBlank()) View.GONE else View.VISIBLE
            setStatus("На телефоне не найден сервис распознавания речи. Проверь Google Speech Services.")
            speak("Не найден сервис распознавания речи")
            return
        }
        try {
            speech?.cancel()
            speech?.destroy()
            speech = SpeechRecognizer.createSpeechRecognizer(this)
            speech?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { isListening = true; mainOrb?.text = "■"; animateComposerMic(true); setStatus("Слушаю… речь появится в поле ввода") }
                override fun onBeginningOfSpeech() { isListening = true; mainOrb?.text = "■"; animateComposerMic(true); setStatus("Говори…") }
                override fun onRmsChanged(rmsdB: Float) { if (isListening) animateComposerMic(true, rmsdB) }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { setStatus("Завершаю распознавание…") }
                override fun onError(error: Int) {
                    isListening = false
                    voiceDictationActive = false
                    sendButtonView?.visibility = if (commandFieldView?.text.isNullOrBlank()) View.GONE else View.VISIBLE
                    mainOrb?.text = "◉"
                    animateComposerMic(false)
                    val reason = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Ошибка аудио"
                        SpeechRecognizer.ERROR_CLIENT -> "Сбой распознавания"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет доступа к микрофону"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Проверь интернет или сервис распознавания"
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не расслышал команду. Нажми микрофон и повтори"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Распознавание занято. Повтори через секунду"
                        SpeechRecognizer.ERROR_SERVER -> "Сервис распознавания временно недоступен"
                        else -> "Ошибка распознавания: $error"
                    }
                    setStatus(reason)
                    try { speech?.destroy() } catch (_: Exception) {}
                    speech = null
                }
                override fun onResults(results: Bundle?) {
                    isListening = false
                    voiceDictationActive = false
                    mainOrb?.text = "◉"
                    animateComposerMic(false)
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (spoken.isNullOrBlank()) {
                        sendButtonView?.visibility = View.GONE
                        setStatus("Не удалось разобрать речь")
                    } else {
                        prefs.edit().putString("last_transcript", spoken).apply()
                        transcriptView?.text = spoken
                        commandFieldView?.text?.clear()
                        sendButtonView?.visibility = View.GONE
                        setStatus("Распознано. Выполняю…")
                        execute(spoken)
                    }
                    try { speech?.destroy() } catch (_: Exception) {}
                    speech = null
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!partial.isNullOrBlank()) {
                        putDictation(partial)
                        setStatus("Слушаю: $partial")
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            isListening = true
            animateComposerMic(true)
            setStatus("Слушаю… говори, текст появится здесь")
            speech?.startListening(intent)
        } catch (_: Exception) {
            isListening = false
            voiceDictationActive = false
            sendButtonView?.visibility = if (commandFieldView?.text.isNullOrBlank()) View.GONE else View.VISIBLE
            animateComposerMic(false)
            setStatus("Не удалось запустить микрофон")
        }
    }

    private fun execute(raw: String) {
        val command = raw.lowercase(Locale("ru")).trim()
        appendChatMessage("user", raw)
        when (prefs.getString("awaiting_telegram_step", "") ?: "") {
            "recipient" -> {
                prefs.edit().putString("telegram_recipient", raw.trim())
                    .putString("awaiting_telegram_step", "message").apply()
                setStatus("Что написать для " + raw.trim() + "?")
                speak("Что написать?")
                appendChatMessage("assistant", statusText)
                if (currentTab == "conversation") showConversation()
                return
            }
            "message" -> {
                val recipient = prefs.getString("telegram_recipient", "") ?: ""
                prefs.edit().remove("awaiting_telegram_step").remove("telegram_recipient").apply()
                prepareTelegramToRecipient(recipient, raw.trim(), raw)
                appendChatMessage("assistant", statusText)
                if (currentTab == "conversation") showConversation()
                return
            }
        }
        if (prefs.getBoolean("awaiting_plan_text", false) &&
            command != "/план" && !command.startsWith("запиши план") && !command.startsWith("добавь план")) {
            prefs.edit().putBoolean("awaiting_plan_text", false).apply()
            savePlan(raw)
            setStatus("Записал план на сегодня: $raw")
            speak("Записал план на сегодня")
            appendChatMessage("assistant", statusText)
            if (currentTab == "conversation") showConversation() else if (currentTab == "plans") showPlans()
            return
        }
        if (command == "/план" || command.startsWith("/план ") || command.startsWith("план на сегодня") ||
            command.startsWith("запиши план") || command.startsWith("добавь план") || command.startsWith("запланируй")) {
            val payload = raw.replace(Regex("(?i)^\\s*(?:/план|план на сегодня|запиши план(?: на сегодня)?|добавь план(?: на сегодня)?|запланируй)\\s*[:,—-]?\\s*"), "").trim()
            if (payload.isBlank()) {
                prefs.edit().putBoolean("awaiting_plan_text", true).apply()
                setStatus("Жду текст плана. Продиктуй или напиши, что нужно сделать.")
                speak("Что записать в план на сегодня?")
            } else {
                prefs.edit().putBoolean("awaiting_plan_text", false).apply()
                savePlan(payload)
                setStatus("Записал план на сегодня: $payload")
                speak("Записал план на сегодня")
                if (currentTab == "plans") showPlans()
            }
            appendChatMessage("assistant", statusText)
            if (currentTab == "conversation") showConversation()
            return
        }
        if ((command.contains("какие у меня") && (command.contains("план") || command.contains("сегодня"))) ||
            command.contains("мои планы") || command.contains("план на сегодня")) {
            val today = plansForToday()
            val answer = if (today.isEmpty()) "На сегодня планов пока нет." else
                "Твои планы на сегодня: " + today.mapIndexed { i, p -> "${i + 1}. ${p.optString("text")}" }.joinToString(". ")
            setStatus(answer)
            speak(answer)
            appendChatMessage("assistant", answer)
            if (currentTab == "conversation") showConversation()
            return
        }
        val custom = loadCommands()
        for (i in 0 until custom.length()) {
            val item = custom.optJSONObject(i) ?: continue
            val phrase = item.optString("phrase").lowercase(Locale("ru")).trim()
            if (phrase.isNotBlank() && command.contains(phrase)) {
                addHistory(raw, "Своя команда")
                runCustom(item, raw)
                appendChatMessage("assistant", statusText)
                if (currentTab == "conversation") showConversation()
                return
            }
        }
        when {
            (command.contains("telegram") || command.contains("телеграм") || command.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(command)) &&
                (command.contains("напиши") || command.contains("отправь") || command.contains("сообщение")) ->
                prepareTelegramMessage(raw)
            command.contains("напиши") || command.contains("отправь сообщение") -> prepareTelegramMessage(raw)
            command.contains("найди") || command.contains("поищи") || command.contains("поиск") || command.contains("загугли") ->
                searchYandex(raw)
            command.contains("яндекс") && (command.contains("открой") || command.contains("запусти")) ->
                openYandex()
            command.contains("telegram") || command.contains("телеграм") || command.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(command) -> launchTelegram()
            command.contains("whatsapp") || command.contains("вотсап") -> launchByName("whatsapp")
            command.contains("youtube") || command.contains("ютуб") -> launchByName("youtube")
            command.contains("браузер") || command.contains("chrome") || command.contains("интернет") -> launchByName("chrome")
            command.contains("калькулятор") -> launchByName("калькулятор")
            command.contains("открой камеру") || command.contains("запусти камеру") || command == "камера" -> {
                try { startActivity(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)); setStatus("Открываю камеру") }
                catch (_: Exception) { launchByName("камера") }
            }
            command.contains("карты") || command.contains("навигатор") || command.contains("маршрут") -> {
                val q = raw.replace(Regex("(?i)(открой|запусти|построй|покажи)?\\s*(карты|навигатор|маршрут( до)?)"), "").trim()
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q.ifBlank { "рядом" })))); setStatus("Открываю карты") }
                catch (_: Exception) { searchYandex(raw) }
            }
            command.contains("wi-fi") || command.contains("wifi") || command.contains("вайф") -> openSettings(Settings.ACTION_WIFI_SETTINGS, "Открываю Wi-Fi")
            command.contains("bluetooth") || command.contains("блютуз") -> openSettings(Settings.ACTION_BLUETOOTH_SETTINGS, "Открываю Bluetooth")
            command.contains("мобильн") && (command.contains("интернет") || command.contains("сеть")) -> openSettings(Settings.ACTION_DATA_ROAMING_SETTINGS, "Открываю настройки мобильной сети")
            command.contains("настройк") -> openSettings(Settings.ACTION_SETTINGS, "Открываю настройки")
            command.contains("экран") || command.contains("яркост") -> openSettings(Settings.ACTION_DISPLAY_SETTINGS, "Открываю настройки экрана")
            command.contains("звук") || command.contains("громкост") || command.contains("без звука") || command.contains("режим тишины") -> openSettings(Settings.ACTION_SOUND_SETTINGS, "Открываю настройки звука")
            command.contains("батаре") || command.contains("энергосбереж") -> openSettings(Settings.ACTION_BATTERY_SAVER_SETTINGS, "Открываю настройки батареи")
            command.contains("будильник") || command.contains("будиль") -> setAlarmFrom(command)
            command.contains("таймер") -> {
                val mins = Regex("(\\d+)\\s*(?:минут|мин)").find(command)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val secs = Regex("(\\d+)\\s*(?:секунд|сек)").find(command)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (mins + secs > 0) try { startActivity(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, mins * 60 + secs).putExtra(AlarmClock.EXTRA_MESSAGE, "VOX")); setStatus("Открываю таймер") }
                catch (_: Exception) { setStatus("Не удалось открыть таймер") }
                else { setStatus("Укажи длительность таймера"); speak("На сколько минут поставить таймер?") }
            }
            command.contains("который час") || command.contains("сколько времени") -> speak("Сейчас " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
            command.contains("какая дата") || command.contains("какое сегодня число") -> speak(SimpleDateFormat("d MMMM yyyy", Locale("ru")).format(Date()))
            command.contains("открой календарь") || command.contains("запусти календарь") -> {
                try { startActivity(Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_CALENDAR")); setStatus("Открываю календарь") }
                catch (_: Exception) { launchByName("календарь") }
            }
            command.contains("открой контакты") || command.contains("запусти контакты") -> {
                try { startActivity(Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI)); setStatus("Открываю контакты") }
                catch (_: Exception) { setStatus("Контакты недоступны") }
            }
            command.contains("открой файлы") || command.contains("файловый менеджер") || command.contains("открой загрузки") -> {
                try { startActivity(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)); setStatus("Открываю файлы") }
                catch (_: Exception) { setStatus("Файлы недоступны") }
            }
            command.contains("открой почту") || command.contains("почту") || command.contains("gmail") -> launchByName("gmail")
            command.contains("открой галерею") || command.contains("открой фото") || command.contains("фотографии") -> launchByName("фото")
            command.contains("открой заметки") || command.contains("запусти заметки") -> launchByName("замет")
            command.contains("открой музыку") || command.contains("включи музыку") -> launchByName("музык")
            command.contains("позвони") || command.contains("набери номер") -> {
                val number = Regex("[+0-9][+0-9 ()-]{5,}").find(raw)?.value?.trim()
                if (number != null) try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))); setStatus("Открываю набор номера") }
                catch (_: Exception) { setStatus("Не удалось открыть телефон") }
                else { setStatus("Назови номер телефона"); speak("Назови номер телефона") }
            }
            command.contains("мои команд") || command.contains("истори") -> { showCommands(); setStatus("Твои команды на этом телефоне") }
            command.startsWith("открой ") || command.startsWith("запусти ") || command.startsWith("включи ") -> {
                val appName = raw.replace(Regex("(?i)^\\s*(открой|запусти|включи)\\s+"), "").trim()
                if (appName.isNotBlank()) launchByName(appName)
                else { setStatus("Какое приложение открыть?"); speak("Какое приложение открыть?") }
            }
            else -> {
                val answer = conversationReply(raw)
                setStatus(answer)
                speak(answer)
            }
        }
        addHistory(raw, statusText)
        appendChatMessage("assistant", statusText)
        if (currentTab == "conversation") showConversation()
    }


    private fun conversationReply(raw: String): String {
        val q = raw.lowercase(Locale("ru")).trim().replace(Regex("[?!.,]+$"), "")
        val messages = currentChat().optJSONArray("messages") ?: JSONArray()
        val previousUser = (messages.length() - 3 downTo 0)
            .firstNotNullOfOrNull { i ->
                val item = messages.optJSONObject(i)
                if (item?.optString("role") == "user") item.optString("text") else null
            }.orEmpty()
        val previousAssistant = (messages.length() - 2 downTo 0)
            .firstNotNullOfOrNull { i ->
                val item = messages.optJSONObject(i)
                if (item?.optString("role") == "assistant") item.optString("text") else null
            }.orEmpty()
        fun pick(vararg variants: String): String = variants.random()
        fun has(vararg words: String) = words.any { q.contains(it) }
        val followUp = has("почему", "подробнее", "объясни", "а дальше", "и что", "как именно", "продолжай")
        val topic = when {
            has("бот", "сайт", "прилож", "стартап", "mini app", "мини апп", "проект", "botcore", "vox") -> "проект"
            has("работ", "бизнес", "клиент", "заказ", "деньги", "заработ") -> "работа"
            has("учёб", "учеб", "экзамен", "школ", "урок") -> "учёба"
            has("устал", "тяжело", "груст", "тревож", "злюсь", "пережива", "плохо") -> "состояние"
            has("иде", "придум", "создать", "разработ") -> "идея"
            else -> "общее"
        }

        if (followUp && previousUser.isNotBlank()) {
            return when (topic) {
                "проект" -> pick(
                    "Если продолжить про проект «$previousUser», я бы сначала проверил главный сценарий: какую одну задачу человек сможет решить быстрее, чем раньше. Остальное можно отложить.",
                    "Давай развернём эту мысль. Для «$previousUser» важны три вещи: кому это нужно, какую боль снимает и почему человек выберет именно этот вариант.",
                    "Тут есть смысл копнуть глубже: сначала собери простую рабочую версию, дай её нескольким людям и посмотри, где они застревают. Реальные действия полезнее десяти красивых гипотез."
                )
                "работа" -> pick(
                    "Если речь о «$previousUser», начни с процесса, который повторяется чаще всего. Его обычно проще всего автоматизировать или сократить.",
                    "Я бы разделил это на срочное, важное и то, что вообще можно выкинуть. Часто третий пункт неожиданно большой."
                )
                "учёба" -> pick(
                    "По теме «$previousUser» попробуй сначала объяснить материал своими словами, без подсказки. Где начинаешь путаться, там и пробел.",
                    "Давай разложим тему на маленькие части: основная идея, пример и короткая проверка себя. Так проще понять, что реально усвоено."
                )
                else -> pick(
                    "Продолжая нашу мысль: «$previousUser». Я бы уточнил цель и посмотрел, какие есть два-три реальных варианта.",
                    "Смотри, здесь важен контекст. Если опираться на то, что ты сказал раньше, следующий разумный шаг это проверить одну конкретную гипотезу, а не пытаться решить всё сразу."
                )
            }
        }

        return when {
            q.matches(Regex("^(привет|здравствуй|здравствуйте|хай|салют|доброе утро|добрый день|добрый вечер)(\\s.*)?$")) ->
                pick("Привет! Я здесь. Что сегодня будем разбирать?", "На связи. Есть задача, идея или просто хочется поговорить?", "Привет. Слушаю тебя, чем займёмся?")
            has("как дела", "как ты", "как настроение") ->
                pick("Работаю ровно, спасибо. А у тебя как день проходит?", "Всё стабильно: слушаю, разбираю команды и не требую кофе. Что у тебя нового?", "На связи и готов помогать. Что сейчас занимает голову?")
            has("кто ты", "что ты такое", "ты кто") ->
                "Я VOX, помощник на твоём телефоне. Выполняю команды, помогаю с планами и могу поддержать простой разговор. История диалогов хранится локально на устройстве."
            has("что ты умеешь", "твои возможности", "что можешь") ->
                "Могу открывать приложения и настройки, ставить таймеры и будильники, искать информацию, записывать планы, запускать команды и обсуждать идеи. Пока мои ответы формируются локальными сценариями, а не большой языковой моделью."
            has("спасибо", "благодарю", "красава") ->
                pick("Всегда пожалуйста.", "Обращайся. Для этого я и здесь.", "Рад, что пригодилось. Что дальше?")
            has("пока", "до встречи", "спокойной ночи") ->
                pick("До связи. Не забудь сохранить важные мысли.", "Хорошо, буду здесь, когда понадоблюсь.", "Спокойной ночи. Пусть хотя бы телефон сегодня не обновляется.")
            has("помоги", "мне нужна помощь", "не получается") ->
                pick("Давай спокойно разберём. Что именно не получается и какой результат ты хочешь получить?", "Помогу. Опиши, что уже пробовал и на каком месте всё ломается.", "Начнём с сути: что должно получиться в итоге? Потом найдём короткий путь.")
            has("мне скучно", "скучно") ->
                pick("Можем придумать небольшой проект, сыграть в словесную игру или разобрать странную идею. Я бы начал с чего-нибудь, что можно реально собрать.", "Есть вариант: придумать продукт за пять минут, найти ему аудиторию и проверить, не ерунда ли это.", "Тогда давай устроим мозговой штурм. Можно начать с идеи приложения, которое решает раздражающую бытовую проблему.")
            has("расскажи шутку", "пошути", "анекдот") ->
                pick("Разработчик сказал: «Сейчас быстро поправлю одну строчку». Через три часа он уже переименовывал проект и искал смысл жизни.", "Почему программист не любит природу? Там слишком много багов, и ни одного лога.", "Тестировщик зашёл в бар, заказал ноль напитков, один напиток и минус один напиток. Бармен записал это как успешный тест.")
            has("что думаешь", "как считаешь", "твоё мнение", "твое мнение", "стоит ли") -> when (topic) {
                "проект", "идея" -> pick(
                    "Моя оценка такая: идея имеет смысл, если решает одну понятную проблему и её можно проверить без огромного бюджета. Не начинай с десятков функций. Сделай один сценарий действительно удобным.",
                    "Я бы не спешил строить всё сразу. Сначала покажи рабочий прототип пяти потенциальным пользователям. Если они сами захотят вернуться, это хороший сигнал.",
                    "Сама задумка может сработать, но решит всё исполнение: понятная польза, быстрый первый запуск и причина пользоваться продуктом регулярно."
                )
                "работа" -> pick("Я бы посмотрел, сколько времени и денег это отнимает сейчас, а затем сравнил с более простым процессом. Если улучшение измеримо, его стоит тестировать.", "Сначала проверь спрос и стоимость выполнения. Красивый план без клиентов пока просто красивый документ.")
                "учёба" -> pick("Я бы выбрал короткие регулярные занятия и практику вместо попытки выучить всё за один вечер. Проверяй себя задачами, а не перечитыванием.", "Лучше понять базовую логику и решить несколько примеров самостоятельно. Это надёжнее механической зубрёжки.")
                else -> pick("Я могу предложить взгляд со стороны, но мне нужен сам предмет обсуждения. Что произошло и какие варианты ты рассматриваешь?", "Пока мало вводных. Расскажи чуть подробнее, и я помогу взвесить плюсы, минусы и риски.")
            }
            has("стартап", "бизнес-иде", "идею приложения", "идея приложения") ->
                pick("Для стартапа я бы искал повторяющуюся проблему у конкретной группы людей. Потом сделал бы минимальную версию, где решается только эта проблема. Кто первый пользователь?", "Сильная идея обычно начинается не с технологии, а с раздражающей проблемы. Что люди сейчас делают неудобно, долго или дорого?", "Проверка простая: можешь ли ты объяснить пользу продукта одним предложением и показать её за минуту? Если да, уже есть с чего начинать.")
            has("бот", "telegram", "телеграм", "mini app", "мини апп", "сайт", "приложен", "разработ") ->
                pick("В разработке лучше двигаться короткими итерациями: один экран, один основной сценарий, проверка на телефоне, затем следующий шаг. Что сейчас важнее всего довести до рабочего состояния?", "Я бы сначала описал путь пользователя от первого запуска до результата. На этом пути обычно сразу видны лишние экраны и недостающие действия.", "Для цифрового продукта важны скорость и ясность. Пользователь должен быстро понять, что нажать и какую пользу получит.")
            has("работ", "бизнес", "клиент", "заказ", "заработ") ->
                pick("Давай искать узкое место: где теряется больше всего времени, клиентов или денег? Обычно улучшение одного процесса даёт больше, чем десять новых функций.", "Я бы начал с простого учёта: откуда приходят клиенты, сколько стоит их привлечь и сколько времени занимает выполнение заказа.", "Если цель заработать, сначала проверь реальный спрос. Не трать недели на продукт, пока не поговорил с потенциальными покупателями.")
            has("учёб", "учеб", "экзамен", "школ", "урок") ->
                pick("Могу помочь разобрать тему, объяснить её проще, составить план подготовки или проверить знания вопросами. Назови предмет и тему.", "Для подготовки лучше чередовать короткое объяснение и практику. Просто читать конспект кажется продуктивным, но память так себе впечатляется.", "Давай разделим материал на небольшие блоки и начнём с самого непонятного.")
            has("устал", "тяжело", "груст", "тревож", "злюсь", "пережива", "плохо") ->
                pick("Понимаю, звучит непросто. Не обязательно прямо сейчас решать всё целиком. Расскажи, что сильнее всего давит, и разберём по частям.", "Жаль, что сейчас так. Давай без спешки: что именно случилось? Я помогу отделить то, на что можно повлиять, от остального.", "Иногда полезно сначала назвать проблему словами, не пытаясь немедленно её исправить. Я слушаю.")
            has("план", "расписание", "организовать день", "успеть") ->
                pick("Можем составить план. Назови три главные задачи на сегодня, а я помогу расставить их по порядку.", "Начни с одной обязательной задачи, одной полезной и одной небольшой. Так план остаётся реалистичным, а не превращается в список наказаний.")
            has("что делать", "с чего начать", "как начать") ->
                pick("Сначала определи результат, который хочешь получить. Затем выбери действие на 10–15 минут, которое приблизит к нему. Что за задача?", "Не пытайся охватить всё. Сформулируй ближайший проверяемый шаг, выполни его и только потом планируй следующий.")
            q in setOf("да", "нет", "понятно", "ясно", "ок", "окей", "ладно", "хорошо", "ага") ->
                pick("Хорошо. Можем двигаться дальше, когда появится следующая мысль.", "Принято. Если хочешь, продолжим предыдущую тему: $previousUser", "Понял. Я держу контекст этого диалога.")
            else ->
                pick(
                    "Интересно. Я понял это так: «$raw». Можешь чуть уточнить, что для тебя здесь самое важное?",
                    "Давай разберём. Что ты хочешь получить в итоге: объяснение, совет, конкретный план или просто обсудить мысль?",
                    "Я уловил основную мысль, но хочу точнее понять контекст. Что произошло до этого?",
                    "Есть несколько направлений, с которых можно подойти. Расскажи немного подробнее, и я попробую предложить решение."
                )
        }
    }

    private fun prepareTelegramMessage(raw: String) {
        val cleaned = raw.trim()
        val normalized = cleaned.replace(Regex("(?i)^\\s*(?:открой|запусти)\\s+(?:телеграмм?|telegram)\\s*(?:и\\s+)?"), "").trim()
        val favoriteMatch = Regex(
            "(?is)(?:напиши|отправь(?:\\s+сообщение)?)\\s+(?:мне\\s+)?(?:в\\s+)?(?:избранное|сохранённые сообщения|сохраненные сообщения)\\s*[:,]?\\s*(.*)"
        ).find(normalized)
        if (favoriteMatch != null) {
            val message = favoriteMatch.groupValues[1].trim().trim(' ', ',', '.', ':', ';')
            if (message.isBlank()) {
                prefs.edit().putString("telegram_recipient", "Избранное")
                    .putString("awaiting_telegram_step", "message").apply()
                setStatus("Что написать в Избранное?")
                speak("Что написать в избранное?")
            } else prepareTelegramToRecipient("Избранное", message, raw)
            return
        }
        val content = normalized.replace(Regex("(?i)^(?:напиши|отправь(?:\\s+сообщение)?)\\s*"), "").trim()
        if (content.isBlank()) {
            prefs.edit().putString("awaiting_telegram_step", "recipient").apply()
            setStatus("Кому написать в Telegram?")
            speak("Кому написать?")
            return
        }
        val match = Regex("(?is)^(.+?)(?:\\s*[:,]\\s*|\\s+(?:что|текст)\\s+)(.+)$").find(content)
        if (match != null) {
            val recipient = match.groupValues[1].trim().trim(',', '.', ' ')
            val message = match.groupValues[2].trim()
            if (recipient.isNotBlank() && message.isNotBlank()) {
                prepareTelegramToRecipient(recipient, message, raw)
                return
            }
        }
        val words = content.split(Regex("\\s+"), limit = 2)
        if (words.size == 2 && words[0].length > 1) {
            prepareTelegramToRecipient(words[0], words[1], raw)
        } else {
            prefs.edit().putString("awaiting_telegram_step", "recipient").apply()
            setStatus("Кому написать в Telegram?")
            speak("Кому написать?")
        }
    }

    private fun prepareTelegramToRecipient(recipient: String, message: String, originalCommand: String) {
        val toFavorites = recipient.equals("Избранное", ignoreCase = true)
        val raw = originalCommand
        if (message.isBlank()) {
            prefs.edit().putString("telegram_recipient", recipient)
                .putString("awaiting_telegram_step", "message").apply()
            setStatus("Что написать для $recipient?")
            speak("Что написать?")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Подтверди сообщение")
            .setMessage("Кому: $recipient\\n\\n$message\\n\\nVOX откроет Telegram с подготовленным текстом. Выбери нужный чат и нажми «Отправить».")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Продолжить") { _, _ ->
                try {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message)
                        setPackage("org.telegram.messenger")
                    }
                    if (sendIntent.resolveActivity(packageManager) != null) {
                        startActivity(sendIntent)
                        setStatus("Выбери чат $recipient и отправь текст")
                        addHistory(originalCommand, "Подготовлено сообщение: $recipient")
                    } else {
                        setStatus("Не найдено приложение Telegram")
                        speak("Не найдено приложение Telegram")
                    }
                } catch (_: Exception) {
                    setStatus("Не удалось открыть отправку в Telegram")
                }
            }
            .show()
    }

    private fun searchYandex(raw: String) {
        val query = raw.replace(Regex("(?i)\\b(найди|поищи|поиск|загугли|в яндексе|через яндекс)\\b"), "")
            .trim().trim(',', '.', ' ')
        if (query.isBlank()) {
            setStatus("Скажи, что именно найти")
            return
        }
        try {
            val uri = Uri.parse("https://yandex.ru/search/?text=" + Uri.encode(query))
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            setStatus("Ищу в Яндексе: $query")
            speak("Ищу в Яндексе")
            addHistory(raw, "Открыт поиск Яндекса")
        } catch (_: Exception) {
            setStatus("Не удалось открыть браузер")
        }
    }

    private fun openYandex() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ya.ru")))
            setStatus("Открываю Яндекс")
        } catch (_: Exception) {
            launchByName("яндекс")
        }
    }

    private fun showVoiceSettings() {
        currentTab = "voice"
        body.removeAllViews()
        body.addView(label("НАСТРОЙКИ ОЗВУЧКИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(10)) })
        body.addView(label("Голос VOX", 30f, white, true).apply { setPadding(0, 0, 0, dp(8)) })
        body.addView(label("Выбран стиль: максимально естественный мужской голос, спокойная подача, чуть ниже стандартной высоты.", 13f, muted).apply { setPadding(0, 0, 0, dp(18)) })
        val voices = tts?.voices?.filter { it.locale.language == "ru" }?.sortedWith(
            compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.latency }.thenBy { it.name }
        ) ?: emptyList()
        val selected = prefs.getString("tts_voice", "") ?: ""
        if (voices.isEmpty()) {
            body.addView(card().apply {
                addView(label("Русские голоса не найдены", 14f, white, true))
                addView(label("Установи русский голос в настройках синтеза речи Android или Google Speech Services.", 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
            }, fullLp(bottom = 12))
        } else {
            val current = voices.firstOrNull { it.name == selected } ?: voices.first()
            body.addView(card().apply {
                addView(label("ТЕКУЩИЙ ГОЛОС", 9f, muted, true))
                addView(label(current.name, 14f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
                addView(label("Доступен на этом телефоне · качество " + current.quality + "/500", 11f, muted))
            }, fullLp(bottom = 12))
            body.addView(actionChip("Выбрать голос Android") {
                val names = voices.map { voice ->
                    val quality = if (voice.quality >= android.speech.tts.Voice.QUALITY_HIGH) "высокое качество" else "стандартный"
                    voice.name + " · " + quality
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Русские голоса")
                    .setItems(names) { _, which ->
                        val chosen = voices[which]
                        prefs.edit().putString("tts_voice", chosen.name).apply()
                        applyPreferredVoice()
                        setStatus("Голос обновлён")
                        showVoiceSettings()
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }, fullLp(bottom = 10))
        }
        body.addView(card().apply {
            addView(label("ElevenLabs Nikolay", 15f, white, true))
            addView(label("Именно голос ElevenLabs нельзя получить из системного TTS. Для прямой интеграции понадобится API-ключ ElevenLabs и интернет-доступ. Пока VOX выбирает самый качественный доступный русский голос Android и хранит выбор локально.", 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
        }, fullLp(bottom = 12))
        body.addView(actionChip("Проверить звучание") { speak("Привет. Я VOX. Готов выполнять твои команды.") }, fullLp(bottom = 12))
        animateScreen()
    }

    private fun applyPreferredVoice() {
        val engine = tts ?: return
        val saved = prefs.getString("tts_voice", "") ?: ""
        val voices = engine.voices?.filter { it.locale.language == "ru" } ?: emptySet()
        val chosen = voices.firstOrNull { it.name == saved }
            ?: voices.sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.latency }).firstOrNull()
        if (chosen != null) engine.voice = chosen
        engine.setSpeechRate(0.94f)
        engine.setPitch(0.94f)
    }

    private fun createCommandDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
        }
        val phrase = EditText(this).apply {
            hint = "Например: открой рабочее"
            setSingleLine(true)
            setTextColor(white); setHintTextColor(muted)
            background = glass(12)
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        val typeLabel = label("ДЕЙСТВИЕ", 10f, muted, true).apply { setPadding(0, dp(14), 0, dp(6)) }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Открыть приложение", "Открыть Wi-Fi", "Открыть настройки", "Поставить будильник"))
        }
        val payload = EditText(this).apply {
            hint = "Приложение или время, например Telegram / 07:30"
            setSingleLine(true)
            setTextColor(white); setHintTextColor(muted)
            background = glass(12)
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        box.addView(label("ФРАЗА ДЛЯ АКТИВАЦИИ", 10f, muted, true))
        box.addView(phrase, fullLp(top = 6))
        box.addView(typeLabel)
        box.addView(spinner, fullLp())
        box.addView(label("ПАРАМЕТР ДЕЙСТВИЯ", 10f, muted, true).apply { setPadding(0, dp(14), 0, dp(6)) })
        box.addView(payload, fullLp())
        val dialog = AlertDialog.Builder(this).setTitle("Новая команда")
            .setView(box)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p = phrase.text.toString().trim()
                val v = payload.text.toString().trim()
                if (p.length < 2) { phrase.error = "Напиши фразу для команды"; return@setOnClickListener }
                val kind = when (spinner.selectedItemPosition) { 0 -> "app"; 1 -> "wifi"; 2 -> "settings"; else -> "alarm" }
                if ((kind == "app" || kind == "alarm") && v.isBlank()) { payload.error = "Укажи приложение или время"; return@setOnClickListener }
                val arr = loadCommands()
                arr.put(JSONObject().put("phrase", p).put("type", kind).put("value", v))
                prefs.edit().putString("custom_commands", arr.toString()).apply()
                dialog.dismiss()
                setStatus("Команда сохранена на телефоне")
                if (currentTab == "commands") showCommands()
            }
        }
        dialog.show()
    }

    private fun loadCommands(): JSONArray = try {
        JSONArray(prefs.getString("custom_commands", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun deleteCommand(index: Int) {
        val old = loadCommands()
        val next = JSONArray()
        for (i in 0 until old.length()) if (i != index) next.put(old.optJSONObject(i))
        prefs.edit().putString("custom_commands", next.toString()).apply()
    }

    private fun actionDescription(item: JSONObject): String = when (item.optString("type")) {
        "app" -> "Открыть приложение: " + item.optString("value")
        "wifi" -> "Открыть настройки Wi-Fi"
        "settings" -> "Открыть настройки телефона"
        "alarm" -> "Поставить будильник: " + item.optString("value")
        else -> "Действие"
    }

    private fun runCustom(item: JSONObject, raw: String) {
        when (item.optString("type")) {
            "app" -> launchByName(item.optString("value"))
            "wifi" -> openSettings(Settings.ACTION_WIFI_SETTINGS, "Открываю Wi-Fi")
            "settings" -> openSettings(Settings.ACTION_SETTINGS, "Открываю настройки")
            "alarm" -> setAlarmFrom(item.optString("value").ifBlank { raw })
        }
    }

    private fun openAppsDialog() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase(Locale.getDefault()) }
        if (apps.isEmpty()) { setStatus("Не нашёл приложений для запуска"); return }
        val labels = apps.map { pm.getApplicationLabel(it).toString() }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Открыть приложение")
            .setItems(labels) { _, which ->
                val app = apps[which]
                val launch = pm.getLaunchIntentForPackage(app.packageName)
                if (launch != null) {
                    startActivity(launch)
                    setStatus("Открыто: " + labels[which])
                    addHistory("Открыть " + labels[which], "Выполнено")
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun launchTelegram() {
        try {
            val launch = packageManager.getLaunchIntentForPackage("org.telegram.messenger")
            if (launch != null) {
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                setStatus("Открываю Telegram")
                addHistory("Открой Telegram", "Приложение запущено")
                return
            }
        } catch (_: Exception) {}
        launchByName("telegram")
    }

    private fun launchByName(name: String) {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val match = apps.firstOrNull {
            pm.getApplicationLabel(it.activityInfo.applicationInfo).toString().contains(name, ignoreCase = true) ||
                it.activityInfo.packageName.contains(name, ignoreCase = true)
        }
        if (match != null) {
            val pkg = match.activityInfo.packageName
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                startActivity(launch)
                setStatus("Открыто: " + pm.getApplicationLabel(match.activityInfo.applicationInfo))
                speak("Открываю приложение")
                return
            }
        }
        setStatus("Не нашёл приложение: $name")
        speak("Не нашёл приложение $name")
    }

    private fun openSettings(action: String, message: String) {
        try {
            startActivity(Intent(action))
            setStatus(message)
            speak(message)
        } catch (_: Exception) { setStatus("Это действие недоступно на устройстве") }
    }

    private fun setAlarmFrom(command: String) {
        val match = Regex("(\\d{1,2})[:.](\\d{2})").find(command)
        if (match == null) {
            setStatus("Укажи время, например 07:30")
            speak("Назови время, например семь тридцать")
            return
        }
        val hour = match.groupValues[1].toIntOrNull() ?: return
        val minute = match.groupValues[2].toIntOrNull() ?: return
        if (hour !in 0..23 || minute !in 0..59) { setStatus("Некорректное время"); return }
        try {
            val alarm = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, "VOX")
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            }
            startActivity(alarm)
            setStatus("Передал будильник системным часам")
            speak("Открываю создание будильника")
        } catch (_: Exception) { setStatus("Не удалось открыть приложение часов") }
    }

    private fun enableFloating() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            try {
                startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), 200)
            } catch (_: Exception) {
                setStatus("Не удалось открыть разрешение «Поверх других окон»")
            }
        } else {
            try {
                startService(Intent(this, FloatingService::class.java))
                setStatus("Плавающий островок включён")
            } catch (_: Exception) {
                setStatus("Не удалось запустить островок")
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 200) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                try {
                    startService(Intent(this, FloatingService::class.java))
                    setStatus("Плавающий островок включён")
                    if (currentTab == "commands") showCommands() else if (currentTab == "home") showHome()
                } catch (_: Exception) {
                    setStatus("Не удалось запустить островок")
                }
            } else setStatus("Разрешение не выдано")
        }
    }

    private fun planDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    private fun loadPlans(): JSONArray = try {
        JSONArray(prefs.getString("plans", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun plansForToday(): List<JSONObject> {
        val all = loadPlans()
        return (0 until all.length()).mapNotNull { all.optJSONObject(it) }
            .filter { it.optString("date") == planDate() }
            .sortedBy { it.optLong("created", 0L) }
    }

    private fun savePlan(text: String) {
        val all = loadPlans()
        all.put(JSONObject().put("id", System.currentTimeMillis().toString())
            .put("date", planDate()).put("text", text).put("done", false).put("created", System.currentTimeMillis()))
        prefs.edit().putString("plans", all.toString()).apply()
    }

    private fun updatePlanDone(id: String, done: Boolean) {
        val all = loadPlans()
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i) ?: continue
            if (p.optString("id") == id) p.put("done", done)
        }
        prefs.edit().putString("plans", all.toString()).apply()
    }

    private fun deletePlan(id: String) {
        val all = loadPlans()
        val next = JSONArray()
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i) ?: continue
            if (p.optString("id") != id) next.put(p)
        }
        prefs.edit().putString("plans", next.toString()).apply()
    }

    private fun addPlanDialog() {
        val field = EditText(this).apply {
            hint = "Например: закончить проект VOX"
            setTextColor(white); setHintTextColor(muted)
            background = glass(12)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(field, fullLp())
        }
        AlertDialog.Builder(this).setTitle("Добавить план").setView(box)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Записать") { _, _ ->
                val value = field.text.toString().trim()
                if (value.isNotBlank()) { savePlan(value); showPlans(); setStatus("План сохранён на телефоне") }
            }.show()
    }

    private fun loadChats(): JSONArray = try {
        JSONArray(prefs.getString("chats", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun currentChat(): JSONObject {
        val all = loadChats()
        val id = prefs.getString("current_chat_id", "") ?: ""
        for (i in 0 until all.length()) {
            val chat = all.optJSONObject(i) ?: continue
            if (chat.optString("id") == id) return chat
        }
        val created = JSONObject().put("id", System.currentTimeMillis().toString())
            .put("title", "Новый чат").put("updated", System.currentTimeMillis()).put("messages", JSONArray())
        all.put(created)
        prefs.edit().putString("chats", all.toString()).putString("current_chat_id", created.optString("id")).apply()
        return created
    }

    private fun saveChat(chat: JSONObject) {
        val all = loadChats()
        val next = JSONArray()
        var found = false
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("id") == chat.optString("id")) { next.put(chat); found = true } else next.put(item)
        }
        if (!found) next.put(chat)
        prefs.edit().putString("chats", next.toString()).apply()
    }

    private fun appendChatMessage(role: String, text: String) {
        if (text.isBlank()) return
        val chat = currentChat()
        val messages = chat.optJSONArray("messages") ?: JSONArray()
        messages.put(JSONObject().put("role", role).put("text", text).put("time", System.currentTimeMillis()))
        chat.put("messages", messages).put("updated", System.currentTimeMillis())
        if (chat.optString("title") == "Новый чат" && role == "user")
            chat.put("title", text.take(34))
        saveChat(chat)
    }

    private fun chatPreview(chat: JSONObject): String {
        val messages = chat.optJSONArray("messages") ?: JSONArray()
        return if (messages.length() == 0) "Пока пусто" else messages.optJSONObject(messages.length() - 1)?.optString("text", "")?.take(72) ?: ""
    }

    private fun createNewChat() {
        val id = System.currentTimeMillis().toString()
        val all = loadChats()
        all.put(JSONObject().put("id", id).put("title", "Новый чат").put("updated", System.currentTimeMillis()).put("messages", JSONArray()))
        prefs.edit().putString("chats", all.toString()).putString("current_chat_id", id).apply()
        showingChatId = id
        showConversation()
        chatDrawer?.dismiss()
    }

    private fun openChat(id: String) {
        prefs.edit().putString("current_chat_id", id).apply()
        showingChatId = id
        currentTab = "conversation"
        body.removeAllViews()
        val chat = currentChat()
        body.addView(label("ЧАТ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        body.addView(label(chat.optString("title", "Чат"), 22f, white, true).apply { setPadding(0, 0, 0, dp(12)) })
        val messages = chat.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until messages.length()) {
            val msg = messages.optJSONObject(i) ?: continue
            val isUser = msg.optString("role") == "user"
            body.addView(card().apply {
                addView(label(if (isUser) "ТЫ" else "VOX", 9f, accent, true))
                addView(label(msg.optString("text"), 13f, white).apply { setPadding(0, dp(5), 0, 0) })
            }, fullLp(bottom = 7))
        }
        body.addView(actionChip("← К ГЛАВНОМУ ЭКРАНУ") { showConversation() }, fullLp(top = 10))
        animateScreen()
    }

    private fun showChatDrawer() {
        chatDrawer?.dismiss()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 20, 21))
            setPadding(dp(14), dp(18), dp(14), dp(12))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("Чаты", 21f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(label("×", 25f, muted).apply { setOnClickListener { chatDrawer?.dismiss() } })
        panel.addView(header)
        panel.addView(actionChip("+ Новый чат") { createNewChat() }, fullLp(top = 12, bottom = 10))
        val all = loadChats()
        val chats = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.sortedByDescending { it.optLong("updated", 0L) }
        if (chats.isEmpty()) panel.addView(label("Здесь будут храниться твои диалоги", 12f, muted))
        chats.forEach { chat ->
            panel.addView(quickCard(chat.optString("title", "Новый чат"), chatPreview(chat)) {
                openChat(chat.optString("id"))
                chatDrawer?.dismiss()
            }, fullLp(bottom = 3))
        }
        val scroll = ScrollView(this).apply { addView(panel) }
        chatDrawer = PopupWindow(scroll, dp(290), -1, true).apply {
            isOutsideTouchable = true
            elevation = dp(18).toFloat()
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.rgb(18,20,21)); cornerRadius = dp(18).toFloat() })
            setOnDismissListener { chatDrawer = null }
            showAtLocation(window.decorView, Gravity.START or Gravity.TOP, dp(8), dp(30))
        }
    }

    private fun addHistory(command: String, result: String) {
        val old = prefs.getString("history", "") ?: ""
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val line = "$time  ·  $command  ·  $result"
        prefs.edit().putString("history", (line + "\n" + old).lines().take(20).joinToString("\n")).apply()
        prefs.edit().putString("last_transcript", "«$command»").apply()
    }

    private fun setStatus(value: String) {
        statusText = value
        statusView?.text = value
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vox-${System.currentTimeMillis()}")
    }

    override fun onInit(code: Int) {
        if (code == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ru", "RU")
            applyPreferredVoice()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                setStatus("Микрофон разрешён. Можно говорить.")
                startListening()
            } else setStatus("Без микрофона голосовые команды недоступны")
        }
    }

    override fun onDestroy() {
        promptRunnable?.let { promptHandler.removeCallbacks(it) }
        hourlyPromptRunnable?.let { promptHandler.removeCallbacks(it) }
        homePromptView = null
        speech?.cancel()
        speech?.destroy()
        isListening = false
        tts?.shutdown()
        super.onDestroy()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        includeFontPadding = false
    }

    private fun glass(radius: Int): GradientDrawable = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(Color.argb(32, 255, 255, 255), Color.argb(15, 220, 228, 232), Color.argb(8, 150, 160, 168))
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(34, 230, 238, 242))
    }

    private fun orbGlass(radius: Int): GradientDrawable = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(Color.argb(66, 255, 255, 255), Color.argb(30, 210, 220, 225), Color.argb(17, 130, 145, 154))
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(58, 240, 246, 248))
    }

    private fun selectableGlass(): android.graphics.drawable.Drawable =
        android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)

    private fun fullLp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
        }

    private fun weightLp() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}