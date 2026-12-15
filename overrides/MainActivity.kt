package com.botcore.vox

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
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
import kotlinx.coroutines.runBlocking

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private companion object {
        // Process-wide: a model download must not be started twice, even after the Activity is recreated.
        @Volatile var modelInstallRunning = false
    }
    private var systemTopInset = 0
    private var restoreTab: String? = null
    private var lastChatRenderKey = ""
    private var lastChatRenderCount = -1
    private var composerView: View? = null
    private var micStyleActive: Boolean? = null
    private var lastAnimatedScreen = ""
    private var composerGlass: VoxGlassDrawable? = null
    private var composerFocused = false
    private var composerBusy = false
    private var sendOrb: VoxOrbDrawable? = null
    private var liveBackdrop: VoxLiveBackdrop? = null
    private var lastMotionAllowed = true
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val prefs by lazy { getSharedPreferences("vox_local", Context.MODE_PRIVATE) }
    private val bg = Color.rgb(10, 11, 12)
    private val surface = Color.rgb(22, 24, 26)
    private val surface2 = Color.rgb(29, 32, 34)
    private val line = Color.rgb(65, 69, 72)
    private val white = Color.rgb(240, 242, 243)
    private val muted = Color.rgb(151, 158, 162)
    private val accent: Int
        get() = prefs.getInt("style_accent", Color.rgb(170, 207, 207))
    private lateinit var body: LinearLayout
    private lateinit var rootView: LinearLayout
    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var currentTab = "home"
    private var chainWorkspaceTab = "workflows"
    private var pendingUpdateUri: Uri? = null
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
    private var snowOverlay: SnowOverlay? = null
    private var snowMachineButton: TextView? = null
    private var generationProgressBar: VoxGlowBar? = null
    private var generationProgressLabel: TextView? = null
    private var aiProgressPercent: Int = -1
    private var aiProgressStage: String = ""
    private var aiProgressRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreTab = savedInstanceState?.getString("vox_tab")
        Thread { ensureBundledRollbackBackup() }.start()
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        tts = TextToSpeech(this, this)
        refreshHomePrompt(force = true)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 731)
    }

    private fun updateSnowControls() {
        val enabled = prefs.getBoolean("snow_enabled", false)
        snowOverlay?.visibility = if (enabled) View.VISIBLE else View.GONE
        snowMachineButton?.visibility = if (enabled && currentTab == "conversation") View.VISIBLE else View.GONE
        snowOverlay?.invalidate()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = selectedBackdrop(); setPadding(dp(18), dp(14), dp(18), dp(12)) }
        rootView = root
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER; setPadding(0, 0, 0, dp(12)); setBackgroundColor(Color.TRANSPARENT) }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        val contentFrame = FrameLayout(this).apply {
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            snowOverlay = SnowOverlay(this@MainActivity).apply { isClickable = false; isFocusable = false }
            addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))
            snowMachineButton = TextView(this@MainActivity).apply {
                text = "🚜"
                textSize = 36f
                gravity = Gravity.CENTER
                visibility = if (prefs.getBoolean("snow_enabled", false)) View.VISIBLE else View.GONE
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                elevation = 0f
                setOnClickListener { snowOverlay?.startSnowRemoval() }
            }
            addView(snowMachineButton, FrameLayout.LayoutParams(dp(54), dp(40), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(14), dp(5))
            })
        }
        root.addView(contentFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = VoxGlassDrawable(dp(30).toFloat(), VoxMaterial.LIQUID, accent).also { composerGlass = it }
            setPadding(dp(8), dp(7), dp(8), dp(7))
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
                    submitComposer(this)
                    true
                } else false
            }
        }
        commandFieldView = commandField
        // Light runs around the composer rim while it has focus or while an answer is being generated.
        commandField.setOnFocusChangeListener { _, focused -> composerFocused = focused; updateComposerSweep() }
        composer.addView(commandField, LinearLayout.LayoutParams(0, -2, 1f))
        val micButton = TextView(this).apply {
            text = "●"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(white)
            background = VoxGlassDrawable(dp(22).toFloat(), VoxMaterial.MATTE, accent)
            micStyleActive = false
            contentDescription = "Голосовой ввод"
            setOnClickListener { if (isListening) stopListening() else startListening() }
        }
        micButtonView = micButton
        val modelButton = TextView(this).apply {
            text = "AI"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setShadowLayer(3f, 0f, 1f, Color.argb(120, 10, 20, 90))
            background = VoxOrbDrawable(false)
            contentDescription = "Выбор локальной модели"
            setOnClickListener { showModelPicker() }
        }
        // Compact model selector lives inside the message composer, directly beside the microphone.
        // No separate model dock is added above the chat history or input.
        val buttonScale = prefs.getInt("style_button_scale", 100).coerceIn(70, 140) / 100f
        if (buttonVisible("model")) composer.addView(modelButton, 0, LinearLayout.LayoutParams(dp((38 * buttonScale).toInt()), dp((38 * buttonScale).toInt())).apply { rightMargin = dp(6); leftMargin = dp(1) })
        if (buttonVisible("mic")) composer.addView(micButton, LinearLayout.LayoutParams(dp((44 * buttonScale).toInt()), dp((44 * buttonScale).toInt())))
        val sendButton = TextView(this).apply {
            text = "↑"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 1f, Color.argb(130, 10, 20, 90))
            background = VoxOrbDrawable(true).also { sendOrb = it; it.setLive(false) }
            contentDescription = "Отправить"
            // Starts quiet and grey; the orb wakes up, colours and starts turning as soon as there is something to send.
            isEnabled = false
            alpha = 0.6f
            scaleX = 0.94f
            scaleY = 0.94f
            setOnClickListener { submitComposer(commandField) }
        }
        sendButtonView = sendButton
        sendButton.visibility = View.VISIBLE
        commandField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshSendButton()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        if (buttonVisible("send")) composer.addView(sendButton, LinearLayout.LayoutParams(dp((54 * buttonScale).toInt()), dp((54 * buttonScale).toInt())).apply { leftMargin = -dp(3); rightMargin = -dp(5) })

        composerView = composer
        VoxMotion.decorate(composer)
        root.addView(composer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val dock = FrameLayout(this).apply {
            background = VoxGlassDrawable(dp(40).toFloat(), VoxMaterial.MATTE, accent, iridescent = true)
            elevation = dp(5).toFloat()
            clipToPadding = false
            clipChildren = false
        }
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val liquidIndicator = LiquidNavIndicator(this)
        dock.addView(liquidIndicator, FrameLayout.LayoutParams(-1, -1))
        val navActions = mapOf<String, () -> Unit>(
            "conversation" to { showConversation() },
            "commands" to { showCommands() },
            "plans" to { showPlans() },
            "smart" to { showSmartPlanner() },
            "chains" to { showActionChains() },
            "open" to { openAppsDialog() },
            "create" to { createCommandDialog() },
            "settings" to { showSettings() }
        )
        val navIds = buttonOrder()
        val navViews = mutableListOf<LinearLayout>()
        navIds.forEachIndexed { index, id ->
            val item = navButtonInfo(id)
            if (item != null) {
                val navView = navItem(item.first, item.second) {
                    navViews.forEachIndexed { selectedIndex, view -> setNavItemSelected(view, selectedIndex == index) }
                    liquidIndicator.moveTo(index, true)
                    liquidIndicator.splashAt(index)
                    navActions[id]?.invoke()
                }
                navViews.add(navView)
                navRow.addView(navView, weightLp())
            }
        }
        dock.addView(navRow, FrameLayout.LayoutParams(-1, -1))
        val startIndex = navIds.filter { navButtonInfo(it) != null }.indexOf(navIdForTab(restoreTab)).coerceAtLeast(0)
        navRow.post {
            val first = navRow.getChildAt(startIndex)
            if (first != null) {
                setNavItemSelected(first, true)
                liquidIndicator.moveTo(startIndex, false)
            }
        }
        root.addView(dock, LinearLayout.LayoutParams(-1, dp(75)))
        setContentView(root)
        installSystemInsets(root)
        root.isFocusableInTouchMode = true
        root.requestFocus()
        showRestoredScreen()
    }

    // Android 15 enforces edge-to-edge for targetSdk 35. Without insets the top bar and the dock sit under system bars.
    private fun installSystemInsets(root: View) {
        if (Build.VERSION.SDK_INT < 30) return
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val base = intArrayOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val types = android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime() or android.view.WindowInsets.Type.displayCutout()
            val bars = insets.getInsets(types)
            systemTopInset = bars.top
            view.setPadding(base[0] + bars.left, base[1] + bars.top, base[2] + bars.right, base[3] + bars.bottom)
            insets
        }
        root.requestApplyInsets()
    }

    private fun showRestoredScreen() {
        val tab = restoreTab
        restoreTab = null
        when (tab) {
            "commands" -> showCommands()
            "plans" -> showPlans()
            "smart_planner" -> showSmartPlanner()
            "action_chains" -> showActionChains()
            "settings" -> showSettings()
            "history" -> showHistory()
            "history_search" -> showHistorySearch()
            "local_models" -> showLocalModels()
            "ai_personality" -> showAiPersonalitySettings()
            "button_styles" -> showButtonCustomization()
            "styles" -> showStyles()
            "customization" -> showInterfaceCustomization()
            "voice" -> showVoiceSettings()
            "chain_window_styles" -> showChainWindowCustomization()
            else -> showConversation()
        }
    }

    private fun navIdForTab(tab: String?): String = when (tab) {
        "commands" -> "commands"
        "plans" -> "plans"
        "smart_planner" -> "smart"
        "action_chains" -> "chains"
        "settings", "history", "history_search", "local_models", "ai_personality", "button_styles",
        "styles", "customization", "voice", "chain_window_styles" -> "settings"
        else -> "conversation"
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
        refreshConversationIfStale()
        // Battery saver or the system animation setting may have changed while we were away.
        if (motionAllowed() != lastMotionAllowed) applyBackdrop() else liveBackdrop?.setPaused(false)
        updateComposerSweep()
    }

    override fun onPause() {
        liveBackdrop?.setPaused(true)
        super.onPause()
    }

    // A local-model answer may be saved while the screen was away or being recreated.
    private fun refreshConversationIfStale() {
        if (!::body.isInitialized || currentTab != "conversation") return
        val count = currentChat().optJSONArray("messages")?.length() ?: 0
        if (count != lastChatRenderCount) showConversation()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("vox_tab", currentTab)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        // Do not hold the microphone while the app is not on screen.
        if (isListening) {
            try { stopListening() } catch (_: Exception) {}
            voiceDictationActive = false
            refreshSendButton()
        }
        super.onStop()
    }

    // 4–6 GB phones: give the native model back to the system when the app goes to the background.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            VoxLocalAi.releaseIfIdle()
        }
    }

    private fun showHome() {
        showConversation()
    }

    private fun showConversation() {
        currentTab = "conversation"
        updateSnowControls()
        snowOverlay?.invalidate()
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

        val recent = currentChat().optJSONArray("messages") ?: JSONArray()
        val emptyChat = recent.length() == 0
        // The orb is the face of VOX: big and welcoming on an empty chat, a small companion once a conversation exists. Tap = voice input.
        val heroOrb = VoxOrbDrawable(true)
        heroOrb.setSpinning(motionAllowed())
        val orbSize = if (emptyChat) dp(190) else dp(84)
        body.addView(View(this).apply {
            background = heroOrb
            contentDescription = "Голосовой ввод"
            isClickable = true
            setOnClickListener { if (isListening) stopListening() else startListening() }
        }, LinearLayout.LayoutParams(orbSize, orbSize).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = if (emptyChat) dp(26) else 0
        })
        val prompt = label(prefs.getString("home_prompt", "Какие планы?") ?: "Какие планы?", if (emptyChat) 25f else 17f, white, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(dp(12), if (emptyChat) dp(6) else 0, dp(12), if (emptyChat) dp(90) else dp(10))
            alpha = 1f
        }
        homePromptView = prompt
        body.addView(prompt, fullLp(top = 4, bottom = 8))
        generationProgressBar = null
        generationProgressLabel = null
        if (aiProgressPercent >= 0) {
            val progressBlock = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = glass(14)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            generationProgressLabel = label("QWEN · $aiProgressPercent%", 10f, accent, true)
            progressBlock.addView(generationProgressLabel)
            val bar = VoxGlowBar(this, accent).apply { progress = aiProgressPercent }
            generationProgressBar = bar
            progressBlock.addView(bar, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })
            progressBlock.addView(label(aiProgressStage, 10f, muted).apply { setPadding(0, dp(5), 0, 0) })
            body.addView(progressBlock, fullLp(bottom = 10))
        }
        val history = chatHistoryScroll(recent)
        if (!emptyChat) body.addView(history)
        animateScreen()
    }

    private fun showPlans() {
        currentTab = "plans"
        updateSnowControls()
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


    private fun smartTaskPriority(text: String): Int {
        val value = text.lowercase(Locale("ru"))
        return when {
            listOf("срочно", "дедлайн", "сегодня", "важно", "сдать").any { value.contains(it) } -> 3
            listOf("работ", "учёб", "проект", "экзамен", "трениров").any { value.contains(it) } -> 2
            else -> 1
        }
    }

    private fun smartTaskDuration(text: String): Int {
        val value = text.lowercase(Locale("ru"))
        return when {
            listOf("позвон", "ответ", "сообщ", "письмо", "купить").any { value.contains(it) } -> 10
            listOf("урок", "домашн", "учёб", "трениров", "проект", "работ", "подготов").any { value.contains(it) } -> 45
            else -> 25
        }
    }

    private fun buildSmartSchedule(): JSONArray {
        val tasks = plansForToday().filter { !it.optBoolean("done", false) }
            .sortedWith(compareByDescending<JSONObject> { smartTaskPriority(it.optString("text")) }
                .thenBy { it.optLong("created", 0L) })
        val cursor = java.util.Calendar.getInstance()
        cursor.set(java.util.Calendar.SECOND, 0)
        cursor.set(java.util.Calendar.MILLISECOND, 0)
        val minute = cursor.get(java.util.Calendar.MINUTE)
        if (minute % 5 != 0) cursor.add(java.util.Calendar.MINUTE, 5 - minute % 5)
        val result = JSONArray()
        tasks.forEachIndexed { index, task ->
            val duration = smartTaskDuration(task.optString("text"))
            val start = cursor.timeInMillis
            cursor.add(java.util.Calendar.MINUTE, duration)
            val end = cursor.timeInMillis
            result.put(JSONObject()
                .put("id", task.optString("id"))
                .put("text", task.optString("text"))
                .put("duration", duration)
                .put("priority", smartTaskPriority(task.optString("text")))
                .put("start", start)
                .put("end", end))
            if ((index + 1) % 2 == 0 && index < tasks.lastIndex) cursor.add(java.util.Calendar.MINUTE, 5)
        }
        prefs.edit().putString("smart_schedule", result.toString())
            .putString("smart_schedule_date", planDate()).apply()
        return result
    }

    private fun showSmartPlanner() {
        currentTab = "smart_planner"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("ПЛАНИРОВАНИЕ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(10)) })
        body.addView(label("Умный планировщик", 27f, white, true).apply { setPadding(0, 0, 0, dp(8)) })
        body.addView(label("VOX расставит задачи по приоритету и оценит время. Всё рассчитывается на телефоне.", 12f, muted).apply {
            setPadding(0, 0, 0, dp(14))
        })
        val schedule = if (prefs.getString("smart_schedule_date", "") == planDate()) {
            try { JSONArray(prefs.getString("smart_schedule", "[]") ?: "[]") } catch (_: Exception) { buildSmartSchedule() }
        } else buildSmartSchedule()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderSchedule(data: JSONArray) {
            list.removeAllViews()
            if (data.length() == 0) {
                list.addView(card().apply {
                    addView(label("Пока нечего распределять", 15f, white, true))
                    addView(label("Добавь задачи в разделе «Планы», затем вернись сюда.", 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
                }, fullLp(bottom = 8))
            } else {
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val start = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.optLong("start")))
                    val end = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.optLong("end")))
                    val priority = when (item.optInt("priority")) { 3 -> "ВЫСОКИЙ ПРИОРИТЕТ"; 2 -> "СРЕДНИЙ ПРИОРИТЕТ"; else -> "ОБЫЧНАЯ ЗАДАЧА" }
                    list.addView(card().apply {
                        addView(label("$start – $end  ·  ${item.optInt("duration")} мин", 12f, accent, true))
                        addView(label(item.optString("text"), 15f, white, true).apply { setPadding(0, dp(6), 0, dp(4)) })
                        addView(label(priority, 9f, muted, true))
                    }, fullLp(bottom = 8))
                }
            }
        }
        renderSchedule(schedule)
        body.addView(list, fullLp())
        body.addView(actionChip("↻  СОСТАВИТЬ ЗАНОВО") {
            renderSchedule(buildSmartSchedule())
            setStatus("Расписание пересчитано локально")
        }, fullLp(top = 12))
        body.addView(actionChip("← К ПЛАНАМ") { showPlans() }, fullLp(top = 8))
        animateScreen()
    }

    private var activeChainRunToken: String? = null
    private var chainWaitingForAi: Boolean = false
    private var chainActivityView: TextView? = null
    private var chainActivityAnimator: android.animation.ObjectAnimator? = null
    private var activeChainCommands: List<String> = emptyList()
    private var activeChainIndex: Int = 0

    private fun loadActionChains(): JSONArray = try {
        JSONArray(prefs.getString("action_chains", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun saveActionChains(chains: JSONArray) {
        prefs.edit().putString("action_chains", chains.toString()).apply()
    }

    private fun normalizedChainStep(step: String): String =
        step.trim().replace(Regex("\\s+"), " ").lowercase(Locale("ru"))

    // Принимаем любые непустые команды: выполнение идёт через тот же диспетчер,
    // что и обычный ввод в чат VOX, а не через отдельный короткий список.
    private fun isSupportedChainStep(step: String): Boolean = step.isNotBlank()

    private fun isExternalChainStep(step: String): Boolean = false

    private fun chainStepHint(step: String): String = "Команда будет обработана основным движком VOX"

    private fun saveChainProgress(id: String, title: String, commands: List<String>, completed: Int, state: String, failedIndex: Int = -1, activeIndex: Int = -1, error: String = "") {
        val data = JSONObject().put("id", id).put("title", title).put("commands", JSONArray(commands))
            .put("completed", completed).put("commands_count", commands.size).put("state", state)
            .put("failedIndex", failedIndex).put("activeIndex", activeIndex).put("error", error)
            .put("activity", if (activeIndex >= 0) "Подготавливаю шаг…" else "")
            .put("updated", System.currentTimeMillis())
        prefs.edit().putString("chain_run_progress", data.toString()).apply()
        if (currentTab == "action_chains") showActionChains()
    }

    private fun currentChainProgress(): JSONObject = try {
        JSONObject(prefs.getString("chain_run_progress", "{}") ?: "{}")
    } catch (_: Exception) { JSONObject() }

    private fun notifyChainFinished(title: String, completed: Int, failed: Boolean = false) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "vox_chain_status"
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(channelId, "VOX · Цепочки действий", NotificationManager.IMPORTANCE_DEFAULT))
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val pending = launch?.let { PendingIntent.getActivity(this, 732, it,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)) }
        val heading = if (failed) "Цепочка остановлена" else "Работа VOX готова"
        val detail = title + " · выполнено шагов: " + completed
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else Notification.Builder(this)
        val notification = builder.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(heading)
            .setContentText(detail).setStyle(Notification.BigTextStyle().bigText(detail)).setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }.build()
        try { manager.notify(733, notification) } catch (_: SecurityException) {
            Toast.makeText(this, detail, Toast.LENGTH_LONG).show()
        }
    }

    private fun markChainStepDone(index: Int) {
        val progress = currentChainProgress()
        val activeId = prefs.getString("active_chain_id", "") ?: ""
        if (progress.optString("id") != activeId) return
        saveChainProgress(activeId, progress.optString("title", "Цепочка"),
            activeChainCommands, (index + 1).coerceAtMost(activeChainCommands.size), "running", activeIndex = -1)
    }

    private fun chainNodeTitle(step: String, index: Int): String {
        val value = step.trim()
        val normalized = value.lowercase(Locale("ru"))
        return when {
            normalized.contains("проверка системы") || normalized.contains("проверь систему") ||
                normalized.contains("диагностика системы") -> "Проверка системы"
            normalized.contains("проверка планов") || normalized.contains("проверь планы") ||
                normalized.contains("мои планы") -> "Проверка планов"
            normalized.startsWith("план:") || normalized.startsWith("запиши план:") -> "Обновление планов"
            normalized.startsWith("скажи:") -> "Голосовое действие"
            normalized.startsWith("открой приложение:") -> "Открытие " + value.substringAfter(":").trim().take(24)
            else -> value.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("ru")) else it.toString() }.take(42)
        }
    }

    private fun chainActivityHint(step: String): String {
        val value = step.lowercase(Locale("ru"))
        return when {
            value.contains("проверка системы") || value.contains("проверь систему") ||
                value.contains("диагностика системы") -> "Проверяю состояние устройства…"
            value.contains("проверка планов") || value.contains("проверь планы") ||
                value.contains("мои планы") -> "Собираю и сверяю планы…"
            value.startsWith("план:") || value.startsWith("запиши план:") -> "Обновляю список задач…"
            value.startsWith("открой") -> "Подготавливаю запуск приложения…"
            value.startsWith("скажи:") -> "Готовлю голосовое действие…"
            else -> "Выполняю команду VOX…"
        }
    }

    private fun chainWorkspaceTabButton(title: String, key: String): TextView = label(
        title, 11f, if (chainWorkspaceTab == key) Color.rgb(7, 18, 14) else muted, true
    ).apply {
        gravity = Gravity.CENTER
        setPadding(dp(13), dp(10), dp(13), dp(10))
        background = chainSurfaceDrawable(18)
        if (chainWorkspaceTab == key) setTextColor(chainAccent()) else setTextColor(muted)
        setOnClickListener { chainWorkspaceTab = key; showActionChains() }
    }

    private fun showChainWorkspacePopup() {
        lateinit var popup: PopupWindow
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(15), dp(17), dp(17))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(tuneChainColor(chainPalette().center), tuneChainColor(chainPalette().edge))).apply {
                cornerRadius = dp(prefs.getInt("chain_window_radius", 24).coerceIn(0, 42)).toFloat()
                setStroke(dp(1), chainAccent())
            }
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(label("РАЗДЕЛЫ", 10f, accent, true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("×", 25f, muted, true).apply {
                    setPadding(dp(10), dp(2), dp(4), dp(2))
                    setOnClickListener { popup.dismiss() }
                })
            })
            addView(View(this@MainActivity).apply { setBackgroundColor(Color.rgb(59, 77, 72)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(13); bottomMargin = dp(13) })
            listOf(Triple("Сценарии", "workflows", "Список цепочек и запуск автоматизаций"),
                Triple("Интеграции", "integrations", "Приложения и системные действия"),
                Triple("AI-центр", "assistant", "Локальный помощник и запросы")).forEach { item ->
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = chainSurfaceDrawable(14)
                    addView(label(item.first, 13f, white, true))
                    addView(label(item.third, 10f, muted).apply { setPadding(0, dp(3), 0, 0) })
                    setOnClickListener {
                        chainWorkspaceTab = item.second
                        popup.dismiss()
                        showActionChains()
                    }
                    isClickable = true
                    isFocusable = true
                }, fullLp(bottom = 7))
            }
            addView(chainActionChip("+ СОЗДАТЬ ЦЕПОЧКУ") {
                popup.dismiss()
                chainWorkspaceTab = "workflows"
                showActionChains()
                createActionChainDialog()
            }, fullLp(top = 5))
        }
        popup = PopupWindow(panel, resources.displayMetrics.widthPixels - dp(28), -2, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = dp(18).toFloat()
        }
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.showAtLocation(rootView, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(105))
        panel.alpha = 0f
        panel.scaleX = 0.96f
        panel.scaleY = 0.92f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(230).start()
    }

    private fun chainIntegrationCard(icon: String, title: String, detail: String, action: (() -> Unit)): LinearLayout =
        card().apply {
            orientation = LinearLayout.VERTICAL
            background = chainSurfaceDrawable(17)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(label(icon, 23f, Color.rgb(112, 235, 157), true), LinearLayout.LayoutParams(dp(34), dp(34)))
                addView(label(title, 14f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(label(detail, 10f, muted).apply { setPadding(0, dp(8), 0, dp(10)) })
            addView(chainActionChip("ОТКРЫТЬ") { action.invoke() }, fullLp())
        }


    private fun chainPalette(): GiftPalette {
        val name = prefs.getString("chain_window_palette", "Onyx Black") ?: "Onyx Black"
        return giftPalettes().firstOrNull { it.name == name } ?: giftPalettes().first()
    }

    private fun tuneChainColor(color: Int): Int {
        val brightness = prefs.getInt("chain_window_brightness", 0).coerceIn(-70, 70)
        val r = (Color.red(color) + brightness * 1.7f).toInt().coerceIn(0,255)
        val g = (Color.green(color) + brightness * 1.7f).toInt().coerceIn(0,255)
        val b = (Color.blue(color) + brightness * 1.7f).toInt().coerceIn(0,255)
        val saturation = prefs.getInt("chain_window_saturation", 100).coerceIn(0,180) / 100f
        val gray = r * .299f + g * .587f + b * .114f
        return Color.rgb((gray+(r-gray)*saturation).toInt().coerceIn(0,255), (gray+(g-gray)*saturation).toInt().coerceIn(0,255), (gray+(b-gray)*saturation).toInt().coerceIn(0,255))
    }

    private fun chainAccent(): Int = tuneChainColor(chainPalette().symbol)

    private fun chainSurfaceDrawable(radius: Int = prefs.getInt("chain_window_radius", 24)): android.graphics.drawable.Drawable {
        val p = chainPalette()
        val accentColor = chainAccent()
        return GiftBackdropDrawable(
            p,
            dp(radius.coerceIn(0, 42)),
            Color.argb(105, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
            applyGlow = true,
            applyTuning = true,
            chainScope = true
        )
    }

    private fun chainActionChip(text: String, action: () -> Unit) = label(text, 12f, white, true).apply {
        gravity = Gravity.CENTER
        background = chainSurfaceDrawable(16)
        elevation = 0f
        setPadding(dp(11), dp(10), dp(11), dp(10))
        setTextColor(chainAccent())
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private inner class ChainDropConnector(
        context: Context,
        private val running: Boolean,
        private val tint: Int
    ) : View(context) {
        private val palette = chainPalette()
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, Color.red(tint), Color.green(tint), Color.blue(tint))
            strokeWidth = dp(1).toFloat()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.FILL
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), tint)
        }
        private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, Color.red(palette.symbol), Color.green(palette.symbol), Color.blue(palette.symbol))
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private var phase = 0.78f
        private val motion = ValueAnimator.ofFloat(0.08f, 0.92f).apply {
            duration = 1050L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }
        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            if (running) motion.start()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cy = height / 2f
            val left = dp(3).toFloat()
            val right = width - dp(3).toFloat()
            canvas.drawLine(left, cy, right, cy, linePaint)
            val x = left + (right - left) * phase
            val w = dp(6).toFloat()
            val h = dp(5).toFloat()
            // Sideways droplet: pointed nose faces left, rounded bulb faces right.
            val path = Path().apply {
                moveTo(x - w, cy)
                cubicTo(x - w * 0.48f, cy - h * 0.82f, x + w * 0.15f, cy - h, x + w * 0.58f, cy - h * 0.66f)
                cubicTo(x + w * 1.34f, cy - h * 0.08f, x + w * 1.34f, cy + h * 0.08f, x + w * 0.58f, cy + h * 0.66f)
                cubicTo(x + w * 0.15f, cy + h, x - w * 0.48f, cy + h * 0.82f, x - w, cy)
                close()
            }
            canvas.drawPath(path, dropPaint)
            canvas.drawLine(x + w * 0.38f, cy - h * 0.38f, x + w * 0.72f, cy - h * 0.13f, shinePaint)
        }
        override fun onDetachedFromWindow() {
            motion.cancel()
            super.onDetachedFromWindow()
        }
    }

    private fun showChainWindowCustomization() {
        currentTab = "chain_window_styles"
        updateSnowControls()
        body.removeAllViews()
        var corner = prefs.getInt("chain_window_radius", 24).coerceIn(0, 42)
        var dim = prefs.getInt("chain_window_dim", 78).coerceIn(40, 95)
        body.addView(label("КАСТОМИЗАЦИЯ ЦЕПЕЙ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        body.addView(label("Окна и соединения", 26f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Единые цвета, формы и эффекты для редактора, меню разделов, окон создания и карточек цепочек.", 11f, muted).apply { setPadding(0, 0, 0, dp(14)) })

        val preview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = chainSurfaceDrawable(corner)
            addView(label("ПРЕДПРОСМОТР", 9f, chainAccent(), true))
            addView(label("Новый сценарий", 18f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) })
            addView(label("Название · шаги · сохранение", 10f, muted))
            addView(ChainDropConnector(this@MainActivity, true, chainAccent()), LinearLayout.LayoutParams(dp(76), dp(24)).apply { topMargin = dp(12) })
        }
        body.addView(preview, fullLp(bottom = 14))

        body.addView(label("ЦВЕТОВЫЕ ТЕМЫ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        giftPalettes().forEach { palette ->
            val selected = palette.name == (prefs.getString("chain_window_palette", "Onyx Black") ?: "Onyx Black")
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GiftBackdropDrawable(palette, dp(14), if (selected) Color.WHITE else Color.argb(60,255,255,255), false, false, true)
                setPadding(dp(13), dp(12), dp(13), dp(12))
                addView(label(palette.name, 13f, palette.text, true), LinearLayout.LayoutParams(0, -2, 1f))
                if (selected) addView(label("✓", 17f, palette.text, true))
                setOnClickListener {
                    prefs.edit().putString("chain_window_palette", palette.name).apply()
                    showChainWindowCustomization()
                }
            }, fullLp(bottom = 6))
        }

        body.addView(dividerLine(), fullLp(top = 12, bottom = 10))
        body.addView(label("КОРРЕКЦИЯ ЦВЕТА И ФОНА", 10f, accent, true).apply { setPadding(0, dp(6), 0, dp(7)) })
        fun tuning(title: String, key: String, min: Int, max: Int, initial: Int) {
            val value = label("$title: ${prefs.getInt(key, initial)}", 12f, muted)
            body.addView(value, fullLp(top = 6, bottom = 2))
            body.addView(SeekBar(this).apply {
                this.max = max - min
                progress = (prefs.getInt(key, initial).coerceIn(min, max) - min)
                progressTintList = android.content.res.ColorStateList.valueOf(chainAccent())
                thumbTintList = android.content.res.ColorStateList.valueOf(white)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, v: Int, fromUser: Boolean) {
                        value.text = "$title: ${v + min}"
                        if (fromUser) {
                            prefs.edit().putInt(key, v + min).apply()
                            preview.background = chainSurfaceDrawable(corner)
                            preview.invalidate()
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }, fullLp(bottom = 4))
        }
        tuning("Яркость", "chain_window_brightness", -70, 70, 0)
        tuning("Насыщенность", "chain_window_saturation", 0, 180, 100)
        tuning("Сила свечения", "chain_window_glow", 0, 100, 45)
        tuning("Прозрачность узора", "chain_window_pattern_opacity", 0, 100, 24)

        body.addView(label("ТИП УЗОРА", 10f, accent, true).apply { setPadding(0, dp(10), 0, dp(5)) })
        val patterns = listOf("Круги", "Диагонали", "Сетка", "Звёзды", "Точки")
        body.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, patterns)
            setSelection(prefs.getInt("chain_window_pattern", 0).coerceIn(0, patterns.lastIndex))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (prefs.getInt("chain_window_pattern", 0) != position) prefs.edit().putInt("chain_window_pattern", position).apply()
                }
            }
        }, fullLp(bottom = 8))
        body.addView(label("НАПРАВЛЕНИЕ ГРАДИЕНТА", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(5)) })
        val gradients = listOf("Сверху вниз", "Слева направо", "Диагональ ↘", "Диагональ ↗")
        body.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, gradients)
            setSelection(prefs.getInt("chain_window_gradient", 0).coerceIn(0, 3))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (prefs.getInt("chain_window_gradient", 0) != position) prefs.edit().putInt("chain_window_gradient", position).apply()
                }
            }
        }, fullLp(bottom = 10))

        body.addView(dividerLine(), fullLp(top = 10, bottom = 10))
        val radiusText = label("Скругление всех окон: $corner dp", 12f, muted)
        body.addView(radiusText, fullLp(bottom = 3))
        body.addView(SeekBar(this).apply {
            max = 42; progress = corner
            progressTintList = android.content.res.ColorStateList.valueOf(chainAccent())
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, v: Int, fromUser: Boolean) {
                    corner = v
                    radiusText.text = "Скругление всех окон: $corner dp"
                    preview.background = chainSurfaceDrawable(corner)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 12))
        val dimText = label("Затемнение под окнами: $dim%", 12f, muted)
        body.addView(dimText, fullLp(bottom = 3))
        body.addView(SeekBar(this).apply {
            max = 55; progress = dim - 40
            progressTintList = android.content.res.ColorStateList.valueOf(chainAccent())
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, v: Int, fromUser: Boolean) {
                    dim = v + 40
                    dimText.text = "Затемнение под окнами: $dim%"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 15))

        body.addView(actionChip("СОХРАНИТЬ ВСЕ ИЗМЕНЕНИЯ") {
            prefs.edit().putInt("chain_window_radius", corner).putInt("chain_window_dim", dim).apply()
            showActionChains()
            setStatus("Оформление окон и соединений сохранено")
        }, fullLp(bottom = 7))
        body.addView(actionChip("СБРОСИТЬ СТИЛЬ ОКОН") {
            prefs.edit().putInt("chain_window_radius", 24).putInt("chain_window_dim", 78)
                .putString("chain_window_palette", "Onyx Black")
                .remove("chain_window_brightness").remove("chain_window_saturation").remove("chain_window_glow")
                .remove("chain_window_pattern_opacity").remove("chain_window_pattern").remove("chain_window_gradient").apply()
            showChainWindowCustomization()
        }, fullLp(bottom = 7))
        body.addView(actionChip("НАЗАД К ЦЕПЯМ") { showActionChains() }, fullLp(bottom = 7))
        animateScreen()
    }

    private fun showActionChains() {
        currentTab = "action_chains"
        chainActivityAnimator?.cancel()
        chainActivityAnimator = null
        chainActivityView = null
        updateSnowControls()
        body.removeAllViews()
        val green = Color.rgb(112, 235, 157)
        body.addView(label("Автоматизация", 27f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Связывай приложения, команды и задачи в единые рабочие процессы.", 11f, muted).apply { setPadding(0, 0, 0, dp(9)) })
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(chainActionChip("⌄  РАЗДЕЛЫ") { showChainWorkspacePopup() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
            addView(chainActionChip("НАСТРОИТЬ ОКНА") { showChainWindowCustomization() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
        }, fullLp(bottom = 13))
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(chainWorkspaceTabButton("Сценарии", "workflows"), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
            addView(chainWorkspaceTabButton("Интеграции", "integrations"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
            addView(chainWorkspaceTabButton("AI-центр", "assistant"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
        }, fullLp(bottom = 15))

        when (chainWorkspaceTab) {
            "integrations" -> {
                body.addView(label("ВСТРОЕННЫЕ ИНСТРУМЕНТЫ", 9f, green, true).apply { setPadding(0, 0, 0, dp(9)) })
                val rows = listOf(
                    listOf(Triple("✈", "Telegram", "Открытие приложения и подготовка сообщений"), Triple("◷", "Календарь", "Переход к календарю устройства")),
                    listOf(Triple("▤", "Планы и задачи", "Локальные планы VOX и напоминания"), Triple("⌕", "Поиск", "Поиск информации через браузер")),
                    listOf(Triple("▣", "Файлы", "Выбор и открытие файлов на телефоне"), Triple("◉", "Локальный AI", "Обработка запросов на устройстве")),
                    listOf(Triple("⌁", "Wi-Fi", "Переход к системным настройкам"), Triple("♫", "Музыка", "Открытие мультимедиа"))
                )
                rows.forEach { pair ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    pair.forEachIndexed { index, item ->
                        val action: () -> Unit = when (item.second) {
                            "Telegram" -> ({ execute("открой Telegram") })
                            "Календарь" -> ({ execute("открой календарь") })
                            "Планы и задачи" -> ({ showPlans() })
                            "Поиск" -> ({ execute("найди информацию в интернете") })
                            "Файлы" -> ({ execute("открой файлы") })
                            "Локальный AI" -> ({ chainWorkspaceTab = "assistant"; showActionChains() })
                            "Wi-Fi" -> ({ openSettings(Settings.ACTION_WIFI_SETTINGS, "Открываю Wi-Fi") })
                            else -> ({ execute("открой музыку") })
                        }
                        row.addView(chainIntegrationCard(item.first, item.second, item.third, action),
                            LinearLayout.LayoutParams(0, -2, 1f).apply { if (index == 0) rightMargin = dp(5) else leftMargin = dp(5) })
                    }
                    body.addView(row, fullLp(bottom = 9))
                }
                body.addView(label("Это встроенные возможности Android и VOX. Внешние аккаунты не подключаются автоматически.", 10f, muted).apply { setPadding(0, dp(5), 0, 0) })
            }
            "assistant" -> {
                body.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = chainSurfaceDrawable(20)
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(label("AI COMMAND CENTER", 11f, white, true))
                            addView(label("Локальный помощник VOX", 9f, muted).apply { setPadding(0, dp(3), 0, 0) })
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(label("● READY", 9f, green, true))
                    })
                    addView(label("Задавай вопросы и запускай команды через общий движок VOX.", 11f, muted).apply { setPadding(0, dp(13), 0, dp(10)) })
                    val messages = currentChat().optJSONArray("messages") ?: JSONArray()
                    val from = (messages.length() - 6).coerceAtLeast(0)
                    for (i in from until messages.length()) {
                        val msg = messages.optJSONObject(i) ?: continue
                        val isUser = msg.optString("role") == "user"
                        addView(TextView(this@MainActivity).apply {
                            text = msg.optString("text")
                            textSize = 11f
                            setTextColor(white)
                            setPadding(dp(11), dp(9), dp(11), dp(9))
                            background = GradientDrawable().apply {
                                cornerRadius = dp(14).toFloat()
                                setColor(if (isUser) Color.rgb(27, 65, 45) else Color.rgb(34, 43, 39))
                            }
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7); leftMargin = if (isUser) dp(32) else 0; rightMargin = if (isUser) 0 else dp(32) })
                    }
                    addView(label("БЫСТРЫЕ ЗАПРОСЫ", 9f, green, true).apply { setPadding(0, dp(9), 0, dp(7)) })
                    listOf("Суммируй мои планы", "Помоги разобрать задачи", "Придумай сценарий автоматизации").forEach { prompt ->
                        addView(chainActionChip(prompt) { execute(prompt) }, fullLp(bottom = 6))
                    }
                    addView(label("Ввод команды находится внизу приложения.", 9f, muted).apply { setPadding(0, dp(5), 0, 0) })
                }, fullLp())
            }
            else -> {
                val chains = loadActionChains()
                val count = chains.length()
                val progress = currentChainProgress()
                body.addView(card().apply {
                    background = chainSurfaceDrawable(20)
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(15), dp(15), dp(15), dp(15))
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(label("WORKFLOW AGENT", 9f, green, true))
                            addView(label("Твои автоматизации", 21f, white, true).apply { setPadding(0, dp(5), 0, dp(4)) })
                            addView(label("$count сценариев · локальное выполнение", 10f, muted))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        })
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(chainActionChip("+ СОЗДАТЬ СЦЕНАРИЙ") { createActionChainDialog() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
                        addView(chainActionChip("ИНТЕГРАЦИИ") { chainWorkspaceTab = "integrations"; showActionChains() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
                    }, fullLp(top = 13))
                }, fullLp(bottom = 13))
                if (count == 0) {
                    body.addView(card().apply {
                        gravity = Gravity.CENTER
                        addView(label("Создай первый workflow", 16f, white, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(5)) })
                        addView(label("Например: проверить планы → подготовить сообщение → открыть Telegram.", 11f, muted).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(dp(8), 0, dp(8), dp(12)) })
                        addView(chainActionChip("СОЗДАТЬ ПЕРВЫЙ WORKFLOW") { createActionChainDialog() })
                    }, fullLp(bottom = 10))
                }
                for (i in 0 until chains.length()) {
                    val chain = chains.optJSONObject(i) ?: continue
                    val id = chain.optString("id")
                    val steps = chain.optJSONArray("steps") ?: JSONArray()
                    val sameRun = progress.optString("id") == id
                    val completed = if (sameRun) progress.optInt("completed", 0) else 0
                    val activeIndex = if (sameRun && progress.optString("state") == "running") progress.optInt("activeIndex", -1) else -1
                    val failedIndex = if (sameRun && progress.optString("state") == "failed") progress.optInt("failedIndex", -1) else -1
                    body.addView(card().apply {
                        background = chainSurfaceDrawable(19)
                        setPadding(dp(13), dp(13), dp(13), dp(13))
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            addView(LinearLayout(this@MainActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(label(chain.optString("title", "Workflow"), 15f, white, true))
                                val state = when {
                                    sameRun && progress.optString("state") == "completed" -> "Завершено"
                                    sameRun && progress.optString("state") == "running" -> "Выполняется"
                                    sameRun && progress.optString("state") == "failed" -> "Ошибка выполнения"
                                    else -> "Готов к запуску"
                                }
                                addView(label("${steps.length()} узлов · $state", 9f, green).apply { setPadding(0, dp(3), 0, 0) })
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(label("⋯", 23f, muted).apply { setPadding(dp(8), dp(4), dp(4), dp(4)); setOnClickListener { editActionChainDialog(chain) } })
                        })
                        val flowScroll = HorizontalScrollView(this@MainActivity).apply { isHorizontalScrollBarEnabled = false; setPadding(0, dp(12), 0, dp(8)) }
                        val flow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        for (j in 0 until steps.length()) {
                            val command = steps.optString(j)
                            val done = j < completed
                            val failed = j == failedIndex
                            val active = j == activeIndex
                            val tint = if (failed) Color.rgb(255, 119, 105) else if (done || active) green else Color.rgb(117, 139, 126)
                            val node = LinearLayout(this@MainActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                background = GradientDrawable().apply {
                                    cornerRadius = dp(14).toFloat()
                                    setColor(if (done) Color.rgb(20, 63, 39) else if (active) Color.rgb(27, 69, 44) else Color.rgb(28, 33, 33))
                                    setStroke(dp(1), tint)
                                }
                                setPadding(dp(10), dp(10), dp(10), dp(10))
                                addView(label(if (done) "✓" else if (failed) "!" else if (active) "●" else "0${j + 1}", 10f, tint, true))
                                addView(label(chainNodeTitle(command, j), 11f, white, true).apply { setPadding(0, dp(7), 0, dp(4)) })
                                addView(label(if (failed) progress.optString("error", "Ошибка") else if (done) "Выполнено" else if (active) progress.optString("activity", "Выполняется") else "Ожидает", 8f, tint))
                            }
                            flow.addView(node, LinearLayout.LayoutParams(dp(142), dp(104)))
                            if (j < steps.length() - 1) {
                                val running = sameRun && progress.optString("state") == "running"
                                flow.addView(ChainDropConnector(this@MainActivity, running, if (done || active) chainAccent() else tuneColor(chainPalette().symbol)),
                                    LinearLayout.LayoutParams(dp(34), dp(30)))
                            }
                        }
                        flowScroll.addView(flow)
                        addView(flowScroll, fullLp())
                        val actions = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            addView(actionChip("▶ ЗАПУСТИТЬ") { runActionChain(chain) }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
                            addView(actionChip("ИЗМЕНИТЬ") { editActionChainDialog(chain) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
                        }
                        addView(actions, fullLp(top = 5))
                    }, fullLp(bottom = 10))
                }
            }
        }
        animateScreen()
    }

    private fun buildChainEditor(existing: JSONObject? = null) {
        val titleField = EditText(this).apply {
            hint = "Например: Утренний запуск"
            setTextColor(white); setHintTextColor(muted); textSize = 14f
            setSingleLine(true); background = glass(prefs.getInt("chain_window_radius", 24).coerceIn(0, 42))
            setPadding(dp(13), dp(11), dp(13), dp(11))
            setText(existing?.optString("title", "") ?: "")
        }
        val stepsField = EditText(this).apply {
            hint = "проверка системы\nпроверка планов\nплан: проверить задачи\nскажи: доброе утро\nвремя\nтаймер: 25 минут\nоткрой приложение: Telegram"
            setTextColor(white); setHintTextColor(muted); textSize = 13f
            minLines = 5; maxLines = 9; gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = glass(prefs.getInt("chain_window_radius", 24).coerceIn(0, 42)); setPadding(dp(13), dp(12), dp(13), dp(12))
            val oldSteps = existing?.optJSONArray("steps")
            if (oldSteps != null) {
                setText((0 until oldSteps.length()).joinToString("\n") { oldSteps.optString(it) })
                setSelection(text.length)
            }
        }
        val helper = label(
            "Поддерживаются все команды обычного VOX: приложения, настройки, поиск, планы, таймеры, будильники, звонки, пользовательские команды и запросы к локальному ИИ. Каждый шаг вводится с новой строки.",
            10f, muted
        )
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(29, 34, 35), Color.rgb(16, 20, 21))).apply {
                cornerRadius = dp(prefs.getInt("chain_window_radius", 24).coerceIn(0, 42)).toFloat()
                colors = intArrayOf(tuneColor(chainPalette().center), tuneColor(chainPalette().edge))
                orientation = GradientDrawable.Orientation.TL_BR
                setStroke(dp(1), chainAccent())
            }
            elevation = dp(8).toFloat()
            setPadding(dp(18), dp(14), dp(18), dp(14))
            addView(label("НАЗВАНИЕ", 9f, accent, true).apply { setPadding(0, 0, 0, dp(5)) })
            addView(titleField, fullLp(bottom = 12))
            addView(label("ШАГИ СЦЕНАРИЯ", 9f, accent, true).apply { setPadding(0, 0, 0, dp(5)) })
            addView(stepsField, fullLp(bottom = 8))
            addView(helper, fullLp())
        }
        val dialog = voxDialog()
            .setCustomTitle(label(if (existing == null) "Новая цепочка" else "Изменить цепочку", 21f, white, true).apply {
                setPadding(dp(20), dp(17), dp(20), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(Color.rgb(25, 28, 29))
                }
            })
            .setView(box).setNegativeButton("ОТМЕНА", null)
            .setPositiveButton(if (existing == null) "СОХРАНИТЬ" else "СОХРАНИТЬ ИЗМЕНЕНИЯ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = titleField.text.toString().trim().ifBlank { "Мой сценарий" }
                val steps = stepsField.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
                val error = when {
                    steps.isEmpty() -> "Добавь хотя бы один шаг"
                    else -> null
                }
                if (error != null) {
                    setStatus(error)
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val all = loadActionChains()
                val id = existing?.optString("id")?.takeIf { it.isNotBlank() } ?: System.currentTimeMillis().toString()
                val updated = JSONObject().put("id", id).put("title", title)
                    .put("steps", JSONArray(steps))
                    .put("created", existing?.optLong("created", System.currentTimeMillis()) ?: System.currentTimeMillis())
                    .put("updated", System.currentTimeMillis())
                if (existing == null) all.put(updated) else {
                    var replaced = false
                    for (i in 0 until all.length()) {
                        if (all.optJSONObject(i)?.optString("id") == id) {
                            all.put(i, updated); replaced = true; break
                        }
                    }
                    if (!replaced) all.put(updated)
                }
                saveActionChains(all)
                dialog.dismiss()
                showActionChains()
                setStatus(if (existing == null) "Цепочка сохранена" else "Цепочка обновлена")
            }
        }
        dialog.show()
        dialog.window?.let { window ->
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            window.setDimAmount((prefs.getInt("chain_window_dim", 78).coerceIn(40, 95) / 100f))
            window.setLayout((resources.displayMetrics.widthPixels - dp(34)).coerceAtLeast(dp(280)), -2)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(muted)
    }

    private fun createActionChainDialog() = buildChainEditor(null)
    private fun editActionChainDialog(chain: JSONObject) = buildChainEditor(chain)

    private fun runActionChain(chain: JSONObject) {
        val steps = chain.optJSONArray("steps") ?: JSONArray()
        val commands = (0 until steps.length()).map { steps.optString(it).trim() }.filter { it.isNotBlank() }
        if (commands.isEmpty()) { setStatus("В цепочке нет шагов"); return }
        if (commands.any { !isSupportedChainStep(it) }) {
            setStatus("В цепочке есть неподдерживаемая команда. Измени сценарий.")
            return
        }
        val summary = commands.mapIndexed { index, command -> (index + 1).toString() + ". " + command }.joinToString("\n")
        voxDialog().setTitle("Запустить сценарий?")
            .setMessage(chain.optString("title", "Моя цепочка") + "\n\n" + summary + "\n\nVOX выполнит шаги последовательно.")
            .setNegativeButton("ОТМЕНА", null)
            .setPositiveButton("ЗАПУСТИТЬ") { _, _ ->
                val token = System.currentTimeMillis().toString()
                activeChainRunToken = token
                activeChainCommands = commands
                activeChainIndex = 0
                chainWaitingForAi = false
                prefs.edit().putString("active_chain_id", chain.optString("id")).apply()
                saveChainProgress(chain.optString("id"), chain.optString("title", "сценарий"), commands, 0, "running", activeIndex = 0)
                setStatus(chainActivityHint(commands.first()))
                runActionChainStep(commands, 0, token)
            }.show()
    }

    private fun runActionChainStep(commands: List<String>, index: Int, runToken: String) {
        if (activeChainRunToken != runToken || isFinishing || isDestroyed) return
        if (index >= commands.size) {
            val progress = currentChainProgress()
            val chainId = progress.optString("id")
            val title = progress.optString("title", "Цепочка")
            saveChainProgress(chainId, title, commands, commands.size, "completed")
            activeChainRunToken = null
            chainWaitingForAi = false
            activeChainCommands = emptyList()
            prefs.edit().remove("active_chain_id").apply()
            setStatus("Цепочка выполнена · " + commands.size + " шаг(а)")
            speak("Цепочка выполнена. Работа готова.")
            addHistory("Цепочка", "Успешно выполнено " + commands.size + " шагов")
            notifyChainFinished(title, commands.size)
            return
        }
        activeChainIndex = index
        val raw = commands[index].trim()
        val value = normalizedChainStep(raw)
        val current = currentChainProgress()
        saveChainProgress(current.optString("id"), current.optString("title", "Цепочка"), commands,
            current.optInt("completed", 0), "running", activeIndex = index)
        setStatus(chainActivityHint(raw))
        try {
            chainWaitingForAi = false
            // Короткие алиасы для удобства, остальные команды проходят через execute(),
            // то есть используют весь штатный набор VOX и пользовательские команды.
            when {
                value.startsWith("скажи:") -> {
                    val phrase = raw.substringAfter(":").trim()
                    if (phrase.isBlank()) throw IllegalArgumentException("После «скажи:» укажи фразу")
                    speak(phrase)
                    setStatus("Произношу: " + phrase)
                }
                value.startsWith("план:") -> execute("запиши план: " + raw.substringAfter(":").trim())
                value.startsWith("запиши план:") -> execute(raw.replaceFirst(Regex("(?i)^запиши план:"), "запиши план:"))
                value == "время" -> execute("который час")
                value.startsWith("открой приложение:") -> execute("открой " + raw.substringAfter(":").trim())
                else -> execute(raw)
            }
            if (chainWaitingForAi) {
                val progress = currentChainProgress()
                saveChainProgress(progress.optString("id"), progress.optString("title", "Цепочка"), commands, index, "running", activeIndex = index)
                return
            }
            markChainStepDone(index)
            addHistory("Цепочка · шаг " + (index + 1) + ": " + raw, statusText)
            setStatus("Шаг ${index + 1}/${commands.size}: " + statusText)
        } catch (error: Exception) {
            activeChainRunToken = null
            chainWaitingForAi = false
            val message = error.message?.takeIf { it.isNotBlank() } ?: "неизвестная ошибка"
            val progress = currentChainProgress()
            saveChainProgress(progress.optString("id"), progress.optString("title", "Цепочка"), commands, index, "failed", index, error = message)
            prefs.edit().remove("active_chain_id").apply()
            notifyChainFinished(progress.optString("title", "Цепочка"), index, true)
            setStatus("Цепочка остановлена на шаге " + (index + 1) + ": " + message)
            addHistory("Цепочка · ошибка: " + raw, message)
            Toast.makeText(this, "Шаг " + (index + 1) + " не выполнен: " + message, Toast.LENGTH_LONG).show()
            return
        }
        if (index < commands.lastIndex && activeChainRunToken == runToken) {
            promptHandler.postDelayed({ runActionChainStep(commands, index + 1, runToken) }, 900L)
        } else if (activeChainRunToken == runToken) {
            runActionChainStep(commands, commands.size, runToken)
        }
    }

    private fun continueChainAfterAi() {
        if (!chainWaitingForAi) return
        chainWaitingForAi = false
        val token = activeChainRunToken ?: return
        val commands = activeChainCommands
        val nextIndex = activeChainIndex + 1
        if (nextIndex <= commands.lastIndex) {
            promptHandler.postDelayed({ runActionChainStep(commands, nextIndex, token) }, 900L)
        } else {
            runActionChainStep(commands, commands.size, token)
        }
    }

    private fun showHistorySearch() {
        currentTab = "history_search"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("ИСТОРИЯ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(10)) })
        body.addView(label("Поиск по истории", 27f, white, true).apply { setPadding(0, 0, 0, dp(12)) })
        val field = EditText(this).apply {
            hint = "Введи слово или фразу..."
            setTextColor(white); setHintTextColor(muted)
            background = glass(16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isSingleLine = true
        }
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun render(queryText: String) {
            results.removeAllViews()
            val query = queryText.trim().lowercase(Locale("ru"))
            if (query.isBlank()) {
                results.addView(label("Поиск охватывает все сохранённые диалоги и журнал команд.", 12f, muted))
                return
            }
            val hits = mutableListOf<JSONObject>()
            val allChats = loadChats()
            for (i in 0 until allChats.length()) {
                val chat = allChats.optJSONObject(i) ?: continue
                val messages = chat.optJSONArray("messages") ?: JSONArray()
                for (j in 0 until messages.length()) {
                    val message = messages.optJSONObject(j) ?: continue
                    val text = message.optString("text")
                    if (text.lowercase(Locale("ru")).contains(query)) {
                        hits.add(JSONObject().put("chatId", chat.optString("id"))
                            .put("title", chat.optString("title", "Чат"))
                            .put("text", text).put("role", message.optString("role"))
                            .put("time", message.optLong("time", 0L)))
                    }
                }
            }
            val log = prefs.getString("history", "") ?: ""
            log.lines().filter { it.isNotBlank() && it.lowercase(Locale("ru")).contains(query) }.forEach {
                hits.add(JSONObject().put("chatId", "").put("title", "Журнал команд")
                    .put("text", it).put("role", "log").put("time", 0L))
            }
            val ordered = hits.sortedByDescending { it.optLong("time", 0L) }.take(100)
            if (ordered.isEmpty()) {
                results.addView(label("Ничего не найдено.", 13f, muted))
            } else {
                results.addView(label("Найдено: ${hits.size}", 10f, muted, true).apply { setPadding(0, 0, 0, dp(8)) })
                ordered.forEach { hit ->
                    val role = when (hit.optString("role")) { "user" -> "Ты"; "assistant" -> "VOX"; else -> "Команда" }
                    results.addView(quickCard(hit.optString("title"), "$role · ${hit.optString("text").take(180)}") {
                        val chatId = hit.optString("chatId")
                        if (chatId.isNotBlank()) openChat(chatId) else showHistory()
                    }, fullLp(bottom = 5))
                }
            }
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render(s?.toString() ?: "") }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        body.addView(field, fullLp(bottom = 12))
        body.addView(results, fullLp())
        body.addView(actionChip("← К НАСТРОЙКАМ") { showSettings() }, fullLp(top = 12))
        render("")
        animateScreen()
    }

    private fun showHistory() {
        currentTab = "history"
        updateSnowControls()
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
        } else {
            mic.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
        }
        // Swap the surface only when the state really changes (this runs on every audio level tick).
        if (micStyleActive != active) {
            micStyleActive = active
            mic.background = VoxGlassDrawable(dp(22).toFloat(), if (active) VoxMaterial.LIQUID else VoxMaterial.MATTE, accent)
        }
    }

    private fun putDictation(text: String) {
        val field = commandFieldView ?: return
        if (text.isBlank()) return
        field.setText(text)
        field.setSelection(field.text.length)
    }

    private fun refreshSendButton() {
        val button = sendButtonView ?: return
        val hasText = !commandFieldView?.text.isNullOrBlank()
        val enabled = hasText && !voiceDictationActive && !isListening
        button.visibility = View.VISIBLE
        if (button.isEnabled == enabled) return
        button.isEnabled = enabled
        button.animate().cancel()
        sendOrb?.setLive(enabled)
        sendOrb?.setSpinning(enabled && motionAllowed())
        if (enabled) {
            button.alpha = 1f
            VoxMotion.pop(button)
        } else {
            button.animate().alpha(0.6f).scaleX(0.94f).scaleY(0.94f).setDuration(180L).start()
        }
    }

    // One switch for every continuous animation: background, orb rotation, composer light.
    private fun motionAllowed(): Boolean {
        val animatorsOn = android.animation.ValueAnimator.areAnimatorsEnabled()
        val saver = (getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isPowerSaveMode == true
        return prefs.getBoolean("live_backdrop_animate", true) && animatorsOn && !saver
    }

    private fun updateComposerSweep() { composerGlass?.setSweep((composerFocused || composerBusy) && motionAllowed()) }

    private fun setComposerBusy(busy: Boolean) {
        if (composerBusy == busy) return
        composerBusy = busy
        updateComposerSweep()
    }

    private fun submitComposer(field: EditText) {
        val value = field.text.toString().trim()
        if (value.isBlank()) return
        playSendAnimation()
        field.text.clear()
        execute(value)
    }

    // The arrow lifts off, the composer gives a tiny breath. Property animators, so clearing the field does not cut it short.
    private fun playSendAnimation() {
        sendButtonView?.let { send ->
            send.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            android.animation.ObjectAnimator.ofPropertyValuesHolder(
                send,
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -dp(8).toFloat(), 0f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.14f, 0.94f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.14f, 0.94f)
            ).apply { duration = 380L; interpolator = VoxMotion.emphasized; start() }
        }
        composerView?.let { c ->
            android.animation.ObjectAnimator.ofPropertyValuesHolder(
                c,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 0.992f, 1f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.992f, 1f)
            ).apply { duration = 260L; start() }
        }
    }

    // Model picker: selectable cards with status, instead of a plain system radio list.
    private fun showModelPicker() {
        val models = VoxLocalAi.catalog()
        val currentId = VoxLocalAi.selectedModelId(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(14))
        }
        content.addView(label("Локальная модель", 20f, white, true))
        content.addView(label("Работает на телефоне. После загрузки интернет не нужен.", 11f, muted).apply { setPadding(0, dp(4), 0, dp(14)) })
        lateinit var dialog: AlertDialog
        models.forEach { model ->
            val installed = VoxLocalAi.isInstalled(this, model.id)
            val selected = model.id == currentId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = VoxGlassDrawable(dp(18).toFloat(), if (selected) VoxMaterial.LIQUID else VoxMaterial.MATTE, accent)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                isClickable = true
                isFocusable = true
            }
            row.addView(label(model.icon, 17f, white, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(VoxColors.withAlpha(model.iconColor, 190))
                    setStroke(dp(1), Color.argb(90, 255, 255, 255))
                }
            }, LinearLayout.LayoutParams(dp(38), dp(38)))
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                addView(label(model.name, 14f, white, true))
                addView(label(model.parameterLabel + " · " + model.sizeLabel, 10f, muted).apply { setPadding(0, dp(3), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val statusText: String
            val statusColor: Int
            when {
                selected && installed -> { statusText = "Выбрана"; statusColor = accent }
                installed -> { statusText = "Готова"; statusColor = Color.rgb(120, 214, 154) }
                else -> { statusText = "Скачать"; statusColor = muted }
            }
            row.addView(label(statusText, 10f, statusColor, true).apply {
                gravity = Gravity.CENTER
                background = VoxGlassDrawable(dp(12).toFloat(), VoxMaterial.MATTE, accent)
                setPadding(dp(10), dp(5), dp(10), dp(5))
            }, LinearLayout.LayoutParams(-2, -2))
            row.setOnClickListener {
                VoxMotion.pop(row)
                row.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                VoxLocalAi.selectModel(this, model.id)
                row.postDelayed({
                    if (dialog.isShowing) dialog.dismiss()
                    if (installed) Toast.makeText(this, model.name + " выбрана", Toast.LENGTH_SHORT).show()
                    else confirmModelInstall(model)
                }, 180L)
            }
            content.addView(row, fullLp(bottom = 9))
        }
        content.addView(actionChip("Управление моделями") { dialog.dismiss(); showLocalModels() }, fullLp(top = 2))
        dialog = voxDialog().setView(ScrollView(this).apply { addView(content) }).create()
        dialog.show()
        VoxMotion.reveal(content, 8, 34L)
    }

    private fun confirmModelInstall(model: VoxModelInfo) {
        voxDialog()
            .setTitle("Установить " + model.name + "?")
            .setMessage("Загрузка модели " + model.sizeLabel + ". Нужен интернет и свободное место. После этого модель работает без сети.")
            .setNegativeButton("Позже", null)
            .setPositiveButton("Установить") { _, _ ->
                startModelInstall(model,
                    onStage = { stage, percent -> setStatus(stage); updateAiProgress(percent, stage) },
                    onDone = { error ->
                        aiProgressPercent = -1
                        generationProgressBar = null
                        generationProgressLabel = null
                        Toast.makeText(this, if (error == null) "Модель установлена" else (error.message ?: "Ошибка установки"), Toast.LENGTH_LONG).show()
                        if (currentTab == "conversation") showConversation()
                    })
            }.show()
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
        updateSnowControls()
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
            "«Какие у меня планы?»" to "Зачитывает планы на сегодня",
            "«Проверка системы»" to "Проверяет разрешения, батарею, свободное место и локальную модель",
            "«Проверка планов»" to "Считает выполненные и оставшиеся задачи на сегодня"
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
            addView(actionChip("Включить плавающую кнопку") { enableFloating() }, fullLp(bottom = 7))
            addView(actionChip("Выключить плавающую кнопку") { disableFloating() })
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

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(commandFieldView?.windowToken ?: window.decorView.windowToken, 0)
            rootView.clearFocus()
        } catch (_: Exception) {}
    }

    private fun copyChatText(text: String) {
        if (text.isBlank()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("VOX message", text))
        setStatus("Сообщение скопировано")
    }

    private fun chatMessageCard(author: String, message: String): LinearLayout {
        val isUser = author == "ТЫ"
        val colors = intArrayOf(
            Color.rgb(43, 57, 62), Color.rgb(42, 58, 48), Color.rgb(59, 48, 67),
            Color.rgb(66, 53, 43), Color.rgb(45, 49, 56), Color.rgb(42, 62, 68)
        )
        val colorIndex = prefs.getInt(if (isUser) "style_user_bubble" else "style_vox_bubble", if (isUser) 0 else 4)
            .coerceIn(0, colors.lastIndex)
        val base = colors[colorIndex]
        val alpha = (prefs.getInt("style_bubble_alpha", 94).coerceIn(35, 100) * 255 / 100)
        val scale = prefs.getInt("style_chat_text_scale", 100).coerceIn(80, 140) / 100f
        return card().apply {
            // Your messages carry a pearl rim, VOX replies stay matte: the two voices read differently at a glance.
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base)))
                },
                VoxGlassDrawable(dp(20).toFloat(), if (isUser) VoxMaterial.PEARL else VoxMaterial.MATTE, accent)
            ))
            addView(label(author, 9f, accent, true))
            addView(label(message, 13f * scale, white).apply { setPadding(0, dp(5), 0, dp(5)) })
            addView(label("Копировать", 10f, muted, true).apply {
                background = VoxGlassDrawable(dp(12).toFloat(), VoxMaterial.MATTE, accent)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    copyChatText(message)
                    performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                    text = "Скопировано ✓"
                    setTextColor(accent)
                    VoxMotion.pop(this)
                    postDelayed({ text = "Копировать"; setTextColor(muted) }, 1500L)
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = dp(4) })
        }
    }

    private fun bubbleLp(isUser: Boolean) = LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = dp(8)
        if (isUser) leftMargin = dp(36) else rightMargin = dp(20)
    }

    // Scales with the screen instead of a fixed 300dp: more room on tall phones, still usable on small ones.
    private fun historyHeight(): Int = (resources.displayMetrics.heightPixels * 0.42f).toInt().coerceIn(dp(240), dp(480))

    private fun chatHistoryScroll(messages: JSONArray): ScrollView {
        val chatKey = prefs.getString("current_chat_id", "") ?: ""
        // Only bubbles that appeared since the last render of this chat animate in; the rest are already there.
        val animateFrom = if (chatKey == lastChatRenderKey && lastChatRenderCount >= 0) lastChatRenderCount else Int.MAX_VALUE
        lastChatRenderKey = chatKey
        lastChatRenderCount = messages.length()
        val historyContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until messages.length()) {
            val message = messages.optJSONObject(i) ?: continue
            val isUser = message.optString("role") == "user"
            val bubble = chatMessageCard(if (isUser) "ТЫ" else "VOX", message.optString("text"))
            if (i >= animateFrom) {
                bubble.alpha = 0f
                bubble.post { VoxMotion.enter(bubble, (i - animateFrom) * 70L) }
            }
            historyContent.addView(bubble, bubbleLp(isUser))
        }
        return ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = true
            visibility = if (historyContent.childCount == 0) View.GONE else View.VISIBLE
            addView(historyContent, ViewGroup.LayoutParams(-1, -2))
            layoutParams = fullLp().apply { height = historyHeight() }
            setOnTouchListener { view, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                    event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
            post { if (historyContent.childCount > 0) fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun updateAiProgress(percent: Int, stage: String) {
        aiProgressPercent = percent.coerceIn(0, 100)
        aiProgressStage = stage
        setComposerBusy(aiProgressPercent in 0..99)
        generationProgressBar?.progress = aiProgressPercent
        generationProgressLabel?.text = "QWEN · $aiProgressPercent%"
        if (currentTab == "conversation" && generationProgressBar == null) showConversation()
    }

    private fun stopAiProgress() {
        aiProgressRunnable?.let { promptHandler.removeCallbacks(it) }
        aiProgressRunnable = null
        setComposerBusy(false)
    }

    private fun startAiGenerationEstimate() {
        stopAiProgress()
        val started = android.os.SystemClock.elapsedRealtime()
        val task = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val elapsedSeconds = (android.os.SystemClock.elapsedRealtime() - started) / 1000L
                // llama.cpp wrapper returns a complete response, not token events.
                // This is an explicitly approximate elapsed-time indicator, capped until completion.
                val estimate = (12 + (elapsedSeconds / 2L).toInt()).coerceIn(12, 90)
                updateAiProgress(estimate, "Qwen генерирует ответ · примерный прогресс")
                promptHandler.postDelayed(this, 1500L)
            }
        }
        aiProgressRunnable = task
        updateAiProgress(12, "Qwen генерирует ответ · примерный прогресс")
        promptHandler.postDelayed(task, 1500L)
    }

    private fun animateScreen() {
        hideKeyboard()
        VoxControls.restyle(body, accent, white, muted)
        VoxMotion.decorate(body)
        body.alpha = 1f
        body.translationY = 0f
        // Cards stagger in when you arrive at a screen (or switch chat). Refreshing the same screen never replays it.
        val key = currentTab + ":" + (prefs.getString("current_chat_id", "") ?: "")
        if (key != lastAnimatedScreen) {
            lastAnimatedScreen = key
            VoxMotion.reveal(body)
        }
    }

    private fun navItem(icon: String, title: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        elevation = 0f
        setPadding(dp(1), dp(4), dp(1), dp(4))
        val iconView = label(icon, 20f, white, true).apply { gravity = Gravity.CENTER }
        val titleView = label(title, 8.5f, muted, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
            maxLines = 1
            includeFontPadding = false
        }
        tag = Pair(iconView, titleView)
        addView(iconView)
        addView(titleView)
        setOnClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            iconView.animate().cancel()
            iconView.animate().translationY(-dp(3).toFloat()).scaleX(1.1f).scaleY(1.1f).setDuration(150L)
                .withEndAction { iconView.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(190L).start() }.start()
            action()
        }
    }

    private fun setNavItemSelected(item: View, selected: Boolean) {
        val views = item.tag as? Pair<*, *> ?: return
        (views.first as? TextView)?.setTextColor(if (selected) accent else white)
        (views.second as? TextView)?.setTextColor(if (selected) accent else muted)
    }

    private inner class LiquidNavIndicator(context: Context) : View(context) {
        private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
        private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
        private val splashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val blob = Path()
        private var selectedIndex = 0
        private var morph = 0f
        private var phase = 0f
        private var stretchX = 1f
        private var stretchY = 1f
        private var splashProgress = 1f
        private var splashX = 0f
        private var splashY = 0f
        private var splashParticles = emptyList<FloatArray>()
        private var moveAnimator: ValueAnimator? = null
        private var morphAnimator: ValueAnimator? = null
        private var splashAnimator: ValueAnimator? = null
        private var idleAnimator: ValueAnimator? = null

        init {
            isClickable = false
        }

        // The edge breathes once after the droplet lands, then the view goes completely still (no endless redraw).
        private fun settle() {
            idleAnimator?.cancel()
            idleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600L
                interpolator = LinearInterpolator()
                addUpdateListener { phase = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        private fun row(): LinearLayout? = (parent as? FrameLayout)?.let { it.getChildAt(it.childCount - 1) as? LinearLayout }

        fun moveTo(index: Int, animated: Boolean) {
            val items = row() ?: return
            if (items.childCount == 0 || index !in 0 until items.childCount) return
            selectedIndex = index
            moveAnimator?.cancel()
            morphAnimator?.cancel()
            if (animated && isLaidOut) {
                morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 620L
                    interpolator = android.view.animation.OvershootInterpolator(1.05f)
                    addUpdateListener {
                        val p = it.animatedValue as Float
                        val wave = kotlin.math.sin(p * Math.PI).toFloat()
                        stretchX = 1f + 0.30f * wave
                        stretchY = 1f - 0.16f * wave
                        morph = p
                        invalidate()
                    }
                    start()
                }
                moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 620L
                    interpolator = android.view.animation.PathInterpolator(0.34f, 1.56f, 0.64f, 1f)
                    addUpdateListener { invalidate() }
                    start()
                }
            } else {
                stretchX = 1f
                stretchY = 1f
                invalidate()
            }
            if (animated) settle()
            invalidate()
        }

        fun splashAt(index: Int) {
            val item = row()?.getChildAt(index) ?: return
            splashX = item.x + item.width / 2f
            splashY = item.y + item.height / 2f
            splashParticles = (0 until 6).map {
                val angle = Math.random() * Math.PI * 2.0
                val distance = dp((5 + Math.random() * 18).toInt()).toFloat()
                floatArrayOf(kotlin.math.cos(angle).toFloat() * distance, kotlin.math.sin(angle).toFloat() * distance - dp(4), dp((2 + Math.random() * 4).toInt()).toFloat())
            }
            splashAnimator?.cancel()
            splashAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 460L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { splashProgress = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val items = row() ?: return
            if (selectedIndex !in 0 until items.childCount) return
            val item = items.getChildAt(selectedIndex)
            val cx = item.x + item.width / 2f
            val cy = item.y + item.height / 2f
            val size = dp(44).toFloat()
            val half = size / 2f
            val wobble = kotlin.math.sin(phase * Math.PI).toFloat() * 0.035f
            val left = cx - half
            val top = cy - half
            val right = cx + half
            val bottom = cy + half
            val radii = floatArrayOf(
                size * (0.50f + wobble), size * (0.50f - wobble),
                size * (0.50f - wobble), size * (0.50f + wobble),
                size * (0.50f + wobble), size * (0.50f - wobble),
                size * (0.50f - wobble), size * (0.50f + wobble)
            )
            blob.reset()
            blob.addRoundRect(left, top, right, bottom, radii, Path.Direction.CW)
            canvas.save()
            canvas.scale(stretchX, stretchY, cx, cy)
            blobPaint.shader = android.graphics.LinearGradient(left, top, right, bottom,
                intArrayOf(Color.argb(48,255,255,255), Color.argb(22,225,232,235), Color.argb(14,125,137,145)),
                null, android.graphics.Shader.TileMode.CLAMP)
            blobPaint.setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.argb(55,0,0,0))
            canvas.drawPath(blob, blobPaint)
            blobPaint.clearShadowLayer()
            blobPaint.shader = null
            edgePaint.color = Color.argb(78,255,255,255)
            canvas.drawPath(blob, edgePaint)
            shinePaint.color = Color.argb(62,255,255,255)
            canvas.drawArc(left + dp(7), top + dp(5), right - dp(7), bottom - dp(6), 205f, 62f, false, shinePaint)
            canvas.restore()

            if (splashProgress < 1f) {
                splashParticles.forEach { p ->
                    splashPaint.color = Color.argb(((1f - splashProgress) * 145).toInt().coerceIn(0,145),255,255,255)
                    splashPaint.setShadowLayer(dp(2).toFloat(),0f,0f,Color.WHITE)
                    val x = splashX + p[0] * splashProgress
                    val y = splashY + p[1] * splashProgress
                    val radius = p[2] * (0.45f + splashProgress)
                    canvas.drawCircle(x,y,radius,splashPaint)
                }
                splashPaint.clearShadowLayer()
            }
        }

        override fun onDetachedFromWindow() {
            moveAnimator?.cancel()
            morphAnimator?.cancel()
            splashAnimator?.cancel()
            idleAnimator?.cancel()
            super.onDetachedFromWindow()
        }
    }

    private fun quickCard(title: String, desc: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        elevation = 0f
        setPadding(dp(10), dp(12), dp(10), dp(12))
        isClickable = true
        isFocusable = true
        addView(label(title, 14f, white, true))
        addView(label(desc, 11f, Color.rgb(190, 197, 204)).apply { setPadding(0, dp(5), 0, 0); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
        setOnClickListener { action() }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(22)
        elevation = dp(1).toFloat()
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    // One button system: 46dp tall, 16dp corners. Creation actions ("+ ...") are primary (accent glass), the rest are matte.
    private fun actionChip(text: String, primary: Boolean = text.startsWith("+"), action: () -> Unit) = label(text, 12.5f, white, true).apply {
        gravity = Gravity.CENTER
        background = VoxGlassDrawable(dp(16).toFloat(), if (primary) VoxMaterial.ACCENT else VoxMaterial.MATTE, accent)
        elevation = 0f
        minHeight = dp(46)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setTextColor(if (primary) white else accent)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun startListening() {
        voiceDictationActive = true
        refreshSendButton()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceDictationActive = false
            refreshSendButton()
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
            setStatus("Нужно разрешение на микрофон")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceDictationActive = false
            refreshSendButton()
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
                    refreshSendButton()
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
                        refreshSendButton()
                        setStatus("Не удалось разобрать речь")
                    } else {
                        prefs.edit().putString("last_transcript", spoken).apply()
                        transcriptView?.text = spoken
                        commandFieldView?.text?.clear()
                        refreshSendButton()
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
            refreshSendButton()
            animateComposerMic(false)
            setStatus("Не удалось запустить микрофон")
        }
    }

    private fun runSystemCheck() {
        val battery = try {
            (getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager)
                .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Exception) { -1 }
        val freeMb = try {
            val stat = android.os.StatFs(filesDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Exception) { -1L }
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifications = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val modelId = VoxLocalAi.selectedModelId(this)
        val modelInstalled = VoxLocalAi.isInstalled(this, modelId)
        val report = buildString {
            append("Проверка системы завершена.\n")
            append("• VOX: приложение запущено, Android ").append(Build.VERSION.RELEASE).append("\n")
            append("• Микрофон: ").append(if (mic) "доступ разрешён" else "нет разрешения").append("\n")
            append("• Уведомления: ").append(if (notifications) "доступны" else "нет разрешения").append("\n")
            append("• Батарея: ").append(if (battery >= 0) "$battery%" else "нет данных").append("\n")
            append("• Свободное место: ").append(if (freeMb >= 0) "$freeMb МБ" else "нет данных").append("\n")
            append("• Локальная модель: ").append(if (modelInstalled) "установлена" else "не установлена")
                .append(" (").append(modelId).append(")")
        }
        setStatus("Проверка системы завершена")
        addHistory("Проверка системы", report)
        appendChatMessage("assistant", report)
        speak("Проверка системы завершена")
        if (currentTab == "conversation") showConversation()
    }

    private fun runPlansCheck() {
        val plans = plansForToday()
        val total = plans.size
        var done = 0
        val pending = mutableListOf<String>()
        plans.forEach { plan ->
            if (plan.optBoolean("done", false)) done++ else pending.add(plan.optString("text"))
        }
        val report = if (total == 0) {
            "Проверка планов завершена. На сегодня задач пока нет."
        } else buildString {
            append("Проверка планов завершена.\n")
            append("Всего задач: ").append(total).append("\n")
            append("Выполнено: ").append(done).append("\n")
            append("Осталось: ").append(pending.size)
            if (pending.isNotEmpty()) {
                append("\nБлижайшие задачи:\n")
                pending.take(5).forEachIndexed { index, task -> append(index + 1).append(". ").append(task).append("\n") }
            }
        }
        setStatus("Проверка планов завершена · осталось ${pending.size}")
        addHistory("Проверка планов", report)
        appendChatMessage("assistant", report)
        speak(if (total == 0) "На сегодня задач нет" else "Проверка планов завершена. Осталось ${pending.size} задач")
        if (currentTab == "conversation") showConversation() else if (currentTab == "plans") showPlans()
    }

    private fun execute(raw: String) {
        val command = raw.lowercase(Locale("ru")).trim()
        appendChatMessage("user", raw)
        if (command.contains("проверка системы") || command.contains("проверь систему") ||
            command.contains("диагностика системы")) {
            runSystemCheck()
            return
        }
        if (command.contains("проверка планов") || command.contains("проверь планы") ||
            command.contains("проверить планы") || command == "мои планы") {
            runPlansCheck()
            return
        }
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
                runLocalAi(raw)
                return
            }
        }
        addHistory(raw, statusText)
        appendChatMessage("assistant", statusText)
        if (currentTab == "conversation") showConversation()
    }


    private fun localAiPrompt(): String {
        val messages = currentChat().optJSONArray("messages") ?: JSONArray()
        val lastUserIndex = (messages.length() - 1 downTo 0).firstOrNull { index ->
            messages.optJSONObject(index)?.optString("role") == "user"
        } ?: return "Начни новый разговор и кратко поприветствуй пользователя."
        val latest = messages.optJSONObject(lastUserIndex)?.optString("text", "")?.trim().orEmpty()
        val previous = buildList {
            for (i in (lastUserIndex - 1 downTo 0).take(4).reversed()) {
                val item = messages.optJSONObject(i) ?: continue
                val role = if (item.optString("role") == "user") "Пользователь" else "Ассистент"
                val value = item.optString("text", "").trim()
                if (value.isNotBlank()) add("$role: " + value.take(240))
            }
        }
        return buildString {
            append("Краткий контекст беседы (используй только если относится к вопросу):\n")
            if (previous.isEmpty()) append("Это начало диалога.\n")
            else previous.forEach { append(it).append("\n") }
            append("\nПоследнее сообщение пользователя:\n")
            append(latest)
            append("\n\nОтветь естественно и по существу. Не повторяй сообщение пользователя.")
        }
    }

    // Single entry point for model downloads: one at a time, callbacks only touch the UI while it is alive.
    private fun startModelInstall(model: VoxModelInfo, onStage: (String, Int) -> Unit, onDone: (Throwable?) -> Unit) {
        if (modelInstallRunning) {
            Toast.makeText(this, "Загрузка модели уже идёт", Toast.LENGTH_SHORT).show()
            return
        }
        modelInstallRunning = true
        val appContext = applicationContext
        Thread {
            var failure: Throwable? = null
            try {
                runBlocking {
                    VoxLocalAi.installModel(appContext, model.id) { stage, percent ->
                        runOnUiThread { if (!isFinishing && !isDestroyed) onStage(stage, percent) }
                    }
                }
            } catch (error: Throwable) {
                failure = error
            } finally {
                modelInstallRunning = false
            }
            runOnUiThread { if (!isFinishing && !isDestroyed) onDone(failure) }
        }.start()
    }

    private fun runLocalAi(raw: String) {
        if (activeChainRunToken != null) chainWaitingForAi = true
        stopAiProgress()
        updateAiProgress(3, "Подготовка локальной модели…")
        setStatus("Локальная модель готовится к ответу…")
        homePromptView?.text = "Локальная модель готовится к ответу…"
        val targetChatId = prefs.getString("current_chat_id", "") ?: ""
        Thread {
            try {
                val prompt = localAiPrompt()
                val answer = runBlocking {
                    VoxLocalAi.answer(applicationContext, prompt) { stage ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                setStatus(stage)
                                if (stage.contains("думает локально", ignoreCase = true)) {
                                    startAiGenerationEstimate()
                                } else {
                                    val downloadPercent = Regex("(\\d{1,3})%").find(stage)?.groupValues?.get(1)?.toIntOrNull()
                                    if (downloadPercent != null) updateAiProgress(downloadPercent, "Загрузка модели Qwen на телефон")
                                    else if (aiProgressPercent < 12) updateAiProgress(8, stage)
                                }
                            }
                        }
                    }
                }
                runOnUiThread {
                    // Persist first: the answer is lost for good if the screen was recreated while the model was thinking.
                    addHistory(raw, answer)
                    appendChatMessage("assistant", answer, targetChatId)
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    stopAiProgress()
                    updateAiProgress(100, "Готово")
                    val isCode = answer.contains("<html", ignoreCase = true) || answer.contains("markdown html", ignoreCase = true) ||
                        answer.contains("<!doctype", ignoreCase = true)
                    setStatus(if (isCode) "HTML / код подготовлен локальной моделью" else answer)
                    if (isCode) speak("Код подготовлен. Посмотри результат в сообщении.") else speak(answer)
                    if (currentTab == "conversation") showConversation()
                    else if (currentTab == "action_chains" && chainWorkspaceTab == "assistant") showActionChains()
                    if (activeChainRunToken != null) markChainStepDone(activeChainIndex)
                    continueChainAfterAi()
                    promptHandler.postDelayed({
                        aiProgressPercent = -1
                        generationProgressBar = null
                        generationProgressLabel = null
                        if (!isFinishing && !isDestroyed && currentTab == "conversation") showConversation()
                    }, 1800L)
                }
            } catch (error: Throwable) {
                runOnUiThread {
                    val fallback = conversationReply(raw)
                    val message = "Локальная модель пока недоступна. Встроенный режим: $fallback"
                    addHistory(raw, message)
                    appendChatMessage("assistant", message, targetChatId)
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    stopAiProgress()
                    aiProgressPercent = -1
                    generationProgressBar = null
                    generationProgressLabel = null
                    setStatus(message)
                    speak(fallback)
                    if (currentTab == "conversation") showConversation()
                    else if (currentTab == "action_chains" && chainWorkspaceTab == "assistant") showActionChains()
                    continueChainAfterAi()
                }
            }
        }.start()
    }

    private fun conversationReply(raw: String): String {
        val q = raw.lowercase(Locale("ru")).trim().replace(Regex("[?!.,]+$"), "")
        val messages = currentChat().optJSONArray("messages") ?: JSONArray()
        fun lastText(role: String, skip: Int = 0): String {
            var skipped = 0
            for (i in messages.length() - 1 downTo 0) {
                val item = messages.optJSONObject(i) ?: continue
                if (item.optString("role") == role) {
                    if (skipped++ < skip) continue
                    return item.optString("text")
                }
            }
            return ""
        }
        val previousUser = lastText("user", 1)
        val previousAssistant = lastText("assistant")
        val previousTopicText = (previousUser + " " + previousAssistant).lowercase(Locale("ru"))
        fun pick(vararg variants: String): String = variants.random()
        fun has(vararg words: String) = words.any { q.contains(it) }
        val shortAck = q in setOf("да", "нет", "понятно", "ясно", "ок", "окей", "ладно", "хорошо", "ага", "точно", "верно")
        val followUp = has("почему", "подробнее", "объясни", "а дальше", "и что", "как именно", "продолжай",
            "расскажи больше", "что ты имеешь", "пример", "например", "поясни", "а если", "и потом") ||
            (shortAck && previousAssistant.isNotBlank())
        val topicText = if (followUp || shortAck) previousTopicText else q
        val topic = when {
            listOf("бот", "сайт", "прилож", "стартап", "mini app", "мини апп", "проект", "botcore", "vox", "код", "разработ").any { topicText.contains(it) } -> "проект"
            listOf("работ", "бизнес", "клиент", "заказ", "деньги", "заработ", "продаж").any { topicText.contains(it) } -> "работа"
            listOf("учёб", "учеб", "экзамен", "школ", "урок", "предмет").any { topicText.contains(it) } -> "учёба"
            listOf("устал", "тяжело", "груст", "тревож", "злюсь", "пережива", "плохо", "одинок").any { topicText.contains(it) } -> "состояние"
            listOf("иде", "придум", "создать", "творч", "дизайн").any { topicText.contains(it) } -> "идея"
            listOf("друг", "отношен", "девуш", "парень", "семь", "родител").any { topicText.contains(it) } -> "отношения"
            else -> "общее"
        }

        if (followUp && previousUser.isNotBlank()) {
            val subject = previousUser.take(180)
            return when (topic) {
                "проект", "идея" -> pick(
                    "Давай продолжим про «$subject». Я бы разложил это на три части: какую проблему решаем, как выглядит самый короткий путь пользователя и что можно проверить уже сегодня. Начать лучше с последнего.",
                    "Если углубиться в «$subject», главный вопрос не в количестве функций, а в том, возвращается ли человек после первого использования. Для проверки нужен один законченный сценарий и несколько реальных пользователей.",
                    "Пример на практике: опиши ситуацию до продукта, затем что человек делает с ним и какой результат получает. Если разница неочевидна за 10 секунд, идею стоит упростить."
                )
                "работа" -> pick(
                    "Возвращаясь к «$subject»: посчитай время, стоимость и результат текущего процесса. Потом сравни с альтернативой. Так станет видно, где реальная выгода, а где просто ощущение занятости.",
                    "Я бы проверил это маленьким экспериментом: один клиент или один рабочий процесс, конкретная цель и заранее понятный критерий успеха. Не нужно сразу перестраивать всё."
                )
                "учёба" -> pick(
                    "По теме «$subject» давай сделаем проще: сначала короткое объяснение, потом пример, затем ты попробуешь решить похожую задачу сам. Так мы найдём конкретный пробел, а не будем перечитывать всё подряд.",
                    "Представь, что объясняешь «$subject» человеку, который впервые это видит. Самая трудная часть объяснения обычно и есть то место, которое стоит повторить."
                )
                "состояние" -> pick(
                    "Я помню, мы говорили о том, что тебе непросто. Не буду делать вид, что знаю все причины. Можем спокойно разобрать, что именно сейчас сильнее всего давит, и найти один посильный следующий шаг.",
                    "Если продолжить эту тему, не обязательно сразу искать идеальное решение. Иногда сначала полезно понять, что именно произошло и какая часть ситуации зависит от тебя."
                )
                "отношения" -> pick(
                    "Если речь о «$subject», полезно отделить то, что точно произошло, от того, что ты предполагаешь. Потом можно решить, стоит ли поговорить напрямую и как сказать это без обвинений.",
                    "В таких ситуациях обычно помогает спокойный разговор конкретно о своих чувствах и ожиданиях, а не попытка угадать мысли другого человека."
                )
                else -> pick(
                    "Продолжим. В прошлый раз ты написал: «$subject». Я могу разобрать причины, предложить варианты или помочь составить конкретный план. Начну с самого практичного: уточним желаемый результат.",
                    "Если связать это с нашей предыдущей мыслью, здесь есть несколько путей. Сначала проверим самый простой и обратимый, а уже потом будем усложнять."
                )
            }
        }

        if (shortAck) return pick(
            "Понял. Я здесь, можем продолжить с того места, где остановились.",
            "Хорошо. Контекст этого чата у меня перед глазами, не обязательно начинать заново.",
            "Принято. Если хочешь развить мысль, просто продолжай обычными словами."
        )

        return when {
            q.matches(Regex("^(привет|здравствуй|здравствуйте|хай|салют|дарова|доброе утро|добрый день|добрый вечер)(\\s.*)?$")) ->
                pick("Привет! Я на связи. Что у тебя сегодня происходит?", "Здорово. Можем поговорить, придумать что-нибудь или решить конкретную задачу.", "Привет. Слушаю тебя. С чего начнём?")
            has("как дела", "как ты", "как настроение", "как поживаешь") ->
                pick("Работаю стабильно и внимательно слушаю. А у тебя как проходит день?", "Всё в порядке: готов думать вместе с тобой. Что нового у тебя?", "На связи. Расскажи, что сегодня интересного или странного произошло.")
            has("кто ты", "что ты такое", "ты кто") ->
                "Я VOX, помощник на этом телефоне. Могу выполнять команды, вести диалог, помогать с идеями, планами и учёбой. История чатов хранится локально на устройстве. Мои разговорные ответы сейчас создаются встроенной системой, а не большой облачной языковой моделью."
            has("что ты умеешь", "твои возможности", "что можешь", "как с тобой общаться") ->
                "Со мной можно говорить обычными фразами, задавать уточняющие вопросы, обсуждать идеи, просить объяснить тему проще, составить план, придумать варианты, пошутить или просто поболтать. Также я открываю приложения и настройки, ставлю таймеры и будильники, ищу информацию и сохраняю планы. Нажми микрофон и говори естественно, как в обычном разговоре."
            has("ты настоящий", "ты живой", "ты человек", "у тебя есть чувства") ->
                "Я не человек и не чувствую так, как люди. Но могу внимательно учитывать контекст разговора, отвечать на твои мысли и помогать разбирать ситуации без осуждения."
            has("спасибо", "благодарю", "красава", "молодец") ->
                pick("Пожалуйста. Рад, что это оказалось полезно.", "Всегда пожалуйста. Продолжим, когда будешь готов.", "Принято. Хорошо, когда разговор приводит к делу.")
            has("пока", "до встречи", "спокойной ночи", "до завтра") ->
                pick("До связи. Береги себя и не забывай отдыхать.", "Хорошего вечера. Наш разговор останется в истории чата.", "Спокойной ночи. Пусть завтра будет полегче.")
            has("помоги", "мне нужна помощь", "не получается", "я застрял", "не знаю что делать") ->
                pick("Давай разберём без спешки. Что именно должно получиться и что происходит вместо этого?", "Я помогу. Расскажи, что уже пробовал, что не сработало и какой результат тебе нужен.", "Начнём с одного: опиши проблему своими словами. Я помогу разделить её на понятные шаги.")
            has("мне скучно", "скучно", "нечего делать") ->
                pick("Можем устроить мозговой штурм, сыграть в ассоциации, придумать необычный продукт или разобрать интересную тему. Есть настроение на что-то интеллектуальное?", "Предлагаю мини-эксперимент: придумать полезную вещь из обычной бытовой проблемы и проверить, кому она нужна.", "Можем просто поговорить. Иногда интересная тема находится быстрее, чем кажется.")
            has("расскажи шутку", "пошути", "анекдот", "смешное") ->
                pick("Разработчик сказал: «Сейчас поправлю одну строчку». Через три часа он уже изучал, почему проект называется именно так.", "Почему программист любит осень? Потому что листья падают, а ошибки хотя бы остаются в логах.", "Тестировщик зашёл в бар и заказал ноль напитков, один напиток и минус один. Бармен впервые увидел человека, который тестирует реальность.")
            has("игра", "поиграем", "сыграем") ->
                pick("Давай в ассоциации. Я называю слово, а ты отвечаешь первым, что пришло в голову. Моё слово: «космос».", "Можем сыграть в загадки. Загадка: чем больше из неё берёшь, тем больше она становится. Что это?", "Давай сыграем в «да или нет»: загадай предмет, а я буду задавать вопросы и попробую угадать.")
            has("представь", "что если", "а что было бы", "гипотетически") ->
                pick("Интересный сценарий. Давай рассмотрим его как эксперимент: что меняется, какие появляются ограничения и какой результат кажется наиболее вероятным?", "Можно пофантазировать, но отделим предположения от фактов. Какое условие в этой ситуации самое важное?", "Я бы рассмотрел несколько исходов: оптимистичный, реалистичный и неприятный. Так будет понятнее, где риски.")
            has("что думаешь", "как считаешь", "твоё мнение", "твое мнение", "стоит ли", "как тебе") -> when (topic) {
                "проект", "идея" -> pick(
                    "Моя оценка: идея имеет смысл, если решает конкретную проблему и её можно проверить без огромного бюджета. Не начинай с десятков функций. Сделай один сценарий действительно удобным.",
                    "Я бы не спешил строить всё сразу. Покажи рабочий прототип нескольким потенциальным пользователям и посмотри, захотят ли они вернуться.",
                    "Сама задумка может сработать, но решит исполнение: понятная польза, быстрый первый запуск и причина пользоваться продуктом регулярно."
                )
                "работа" -> pick("Сначала сравни затраты, время и результат. Если улучшение можно измерить, его стоит протестировать на небольшом участке.", "Красивый план ещё не бизнес. Я бы проверил спрос и стоимость выполнения до серьёзных вложений.")
                "учёба" -> pick("Я бы выбрал короткие регулярные занятия и практику вместо попытки выучить всё за один вечер.", "Лучше понять базовую логику и решить несколько примеров самостоятельно. Так знания действительно закрепляются.")
                else -> pick("Могу предложить честный взгляд со стороны. Расскажи, какие варианты рассматриваешь и что для тебя важнее всего.", "Пока мало вводных. Дай немного контекста, и я помогу взвесить плюсы, минусы и риски.")
            }
            has("стартап", "бизнес-иде", "идею приложения", "идея приложения", "придумай идею") ->
                pick("Сильная идея начинается не с технологии, а с повторяющейся проблемы. Что люди сейчас делают неудобно, долго или дорого? От этого и будем строить продукт.", "Для стартапа найди конкретную группу людей и задачу, которая возникает у них регулярно. Потом собери минимальную версию, решающую только эту задачу.", "Проверка простая: можешь ли ты объяснить пользу продукта одним предложением и показать её за минуту? Если да, уже есть с чего начинать.")
            has("бот", "telegram", "телеграм", "mini app", "мини апп", "сайт", "приложен", "разработ", "код") ->
                pick("В разработке лучше двигаться короткими итерациями: один сценарий, проверка на телефоне, исправление слабых мест и только потом новые функции. Что сейчас важнее всего довести до результата?", "Я бы описал путь пользователя от первого запуска до результата. На этом пути обычно сразу видны лишние экраны и недостающие действия.", "Для цифрового продукта важны скорость и ясность. Человек должен быстро понять, что делать и какую пользу получит.")
            has("работ", "бизнес", "клиент", "заказ", "заработ", "деньги", "продаж") ->
                pick("Давай найдём узкое место: где теряется больше всего времени, клиентов или денег? Обычно улучшение одного процесса даёт больше, чем десять новых функций.", "Я бы начал с простого учёта: откуда приходят клиенты, сколько стоит их привлечь и сколько времени занимает выполнение заказа.", "Если цель заработать, сначала проверь реальный спрос. Не трать недели на продукт, пока не поговорил с потенциальными покупателями.")
            has("учёб", "учеб", "экзамен", "школ", "урок", "объясни тему", "домашн") ->
                pick("Могу объяснить тему простыми словами, привести пример, составить план подготовки или проверить знания вопросами. Назови предмет и тему.", "Для подготовки лучше чередовать короткое объяснение и практику. Просто читать конспект кажется продуктивным, но не всегда помогает запомнить.", "Давай разделим материал на небольшие блоки: идея, пример и проверка себя. Так будет понятно, что уже усвоено.")
            has("устал", "тяжело", "груст", "тревож", "злюсь", "пережива", "плохо", "одинок", "страшно") ->
                pick("Слышу тебя. Не обязательно прямо сейчас решать всё целиком. Расскажи, что сильнее всего давит, и разберём по частям.", "Жаль, что тебе сейчас непросто. Давай без спешки: что именно случилось? Я помогу отделить то, на что можно повлиять, от остального.", "Иногда полезно сначала назвать проблему словами, не пытаясь немедленно её исправить. Я внимательно слушаю.")
            has("план", "расписание", "организовать день", "успеть", "задачи") ->
                pick("Можем составить план. Назови главные задачи, сроки и сколько у тебя есть времени. Я помогу расставить приоритеты.", "Начни с одной обязательной задачи, одной полезной и одной небольшой. Так план остаётся реалистичным, а не превращается в список наказаний.")
            has("отношен", "девуш", "парень", "друг", "поссор", "родител") ->
                pick("В отношениях легко додумать за другого человека. Давай отделим факты от предположений: что именно произошло и что тебя задело?", "Я могу помочь посмотреть на ситуацию с разных сторон или подобрать слова для разговора. Что ты хочешь изменить в итоге?", "Не обязательно сразу искать виноватого. Иногда полезнее понять, чего каждый из вас ожидал и где вы разминулись.")
            has("объясни", "что такое", "расскажи про", "как работает") ->
                pick("Разберу простыми словами. Сначала дам основную идею, затем пример из жизни и в конце коротко проверим, правильно ли поняли. Какую именно тему объяснить?", "Могу объяснить на бытовом примере, без сложных терминов. Назови тему или явление.")
            has("что делать", "с чего начать", "как начать", "первый шаг") ->
                pick("Сначала определим результат, который ты хочешь получить. Затем выберем действие на 10–15 минут, которое приблизит к нему. Какая задача перед тобой?", "Не пытайся охватить всё сразу. Сформулируй ближайший проверяемый шаг, выполни его и только потом планируй следующий.")
            has("расскажи о себе", "расскажи что-нибудь", "удиви меня", "интересный факт") ->
                pick("Могу предложить тему для размышления: почему некоторые привычки закрепляются почти незаметно, а другие требуют огромных усилий? Тут пересекаются психология, среда и дизайн поведения.", "Интересный вопрос для разговора: если бы можно было убрать одну ежедневную рутину с помощью технологии, что принесло бы людям больше всего пользы?", "Давай необычный факт: осьминоги способны решать задачи и исследовать предметы, хотя их нервная система устроена совсем не так, как у человека.")
            else ->
                pick(
                    "Я понял твою мысль так: «$raw». Что в ней для тебя самое важное: разобраться, принять решение, найти идею или просто выговориться?",
                    "Давай разберём это вместе. Можешь говорить обычными словами, даже если мысль пока не сформулирована идеально.",
                    "Хочу точнее уловить контекст. Что произошло до этого и какого результата ты хочешь добиться?",
                    "Есть несколько способов подойти к этому. Я могу объяснить, сравнить варианты, предложить план или просто поддержать разговор. С чего начнём?"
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
        voxDialog()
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

    private fun showLocalModels() {
        currentTab = "local_models"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("ЛОКАЛЬНЫЙ ИИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        body.addView(label("Модели на телефоне", 28f, white, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(label("Все модели работают локально после загрузки. Чем больше модель, тем выше требования к памяти и скорости телефона.", 12f, muted).apply { setPadding(0, 0, 0, dp(14)) })
        VoxLocalAi.catalog().forEach { model ->
            val installed = VoxLocalAi.isInstalled(this, model.id)
            val selected = model.id == VoxLocalAi.selectedModelId(this)
            body.addView(card().apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(model.icon, 22f, white, true).apply {
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(model.iconColor)
                            setStroke(dp(1), Color.argb(100, 255, 255, 255))
                        }
                    }, LinearLayout.LayoutParams(dp(46), dp(46)))
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(11), 0, 0, 0)
                        addView(label(model.name, 15f, white, true))
                        addView(label(model.parameterLabel + " · " + model.sizeLabel, 10f, accent, true).apply { setPadding(0, dp(3), 0, 0) })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(label(if (installed) "✓" else if (selected) "●" else "○", 19f,
                        if (installed) Color.rgb(91, 220, 139) else accent, true))
                })
                addView(label(model.description, 11f, muted).apply { setPadding(0, dp(9), 0, dp(8)) })
                addView(label(model.requirements, 10f, muted).apply { setPadding(0, 0, 0, dp(8)) })
                addView(actionChip(if (selected) "ВЫБРАНА" else "ВЫБРАТЬ МОДЕЛЬ") {
                    VoxLocalAi.selectModel(this@MainActivity, model.id)
                    showLocalModels()
                }, fullLp(bottom = 7))
                addView(actionChip(if (installed) "АКТИВИРОВАТЬ" else "УСТАНОВИТЬ ПОСЛЕ ВЫБОРА") {
                    VoxLocalAi.selectModel(this@MainActivity, model.id)
                    if (installed) {
                        Toast.makeText(this@MainActivity, model.name + " выбрана", Toast.LENGTH_SHORT).show()
                        showLocalModels()
                        return@actionChip
                    }
                    val progressCard = card()
                    val progressText = label("Подготовка " + model.name + "…", 11f, accent, true)
                    val progressBar = VoxGlowBar(this@MainActivity, accent)
                    progressCard.addView(progressText)
                    progressCard.addView(progressBar, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })
                    body.addView(progressCard, 0, fullLp(bottom = 10))
                    startModelInstall(model,
                        onStage = { stage, percent -> progressText.text = stage; progressBar.progress = percent },
                        onDone = { error ->
                            if (error == null) {
                                setStatus("Локальная модель готова: " + model.name)
                                showLocalModels()
                            } else {
                                progressText.text = "Ошибка установки: " + (error.message ?: "неизвестная ошибка")
                                setStatus("Не удалось установить модель")
                            }
                        })
                }, fullLp())
            }, fullLp(bottom = 10))
        }
        body.addView(label("Выбор модели не запускает загрузку автоматически. Нажми «Установить после выбора». Для загрузки нужен интернет и свободное место.", 10f, muted).apply {
            setPadding(dp(2), dp(8), dp(2), dp(10))
        })
        body.addView(actionChip("← НАЗАД К НАСТРОЙКАМ") { showSettings() }, fullLp(top = 4))
        animateScreen()
    }

    private fun showAiPersonalitySettings() {
        currentTab = "ai_personality"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("ПЕРСОНАЛИЗАЦИЯ", 10f, accent, true).apply {
            setPadding(0, dp(8), 0, dp(8))
        })
        body.addView(label("Характер VOX", 29f, white, true).apply {
            setPadding(0, 0, 0, dp(6))
        })
        body.addView(label("Настрой, как VOX разговаривает с тобой.", 13f, muted).apply {
            setPadding(0, 0, 0, dp(18))
        })

        val modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        fun radioOption(group: RadioGroup, title: String, checked: Boolean, id: Int) {
            val item = RadioButton(this).apply {
                text = title
                textSize = 14f
                setTextColor(white)
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                this.id = id
                isChecked = checked
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            group.addView(item, RadioGroup.LayoutParams(-1, -2))
        }

        body.addView(card().apply {
            addView(label("РЕЖИМ", 9f, muted, true))
            addView(label("Как использовать VOX", 17f, white, true).apply { setPadding(0, dp(5), 0, dp(8)) })
            radioOption(modeGroup, "Обычное общение", prefs.getString("ai_mode", "chat") != "coder", 10)
            radioOption(modeGroup, "Разработка и код", prefs.getString("ai_mode", "chat") == "coder", 11)
            addView(modeGroup)
        }, fullLp(bottom = 10))

        val styleGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val styles = listOf("Дружелюбная", "Нейтральная", "Деловая", "Дерзкая")
        val selectedStyle = prefs.getInt("ai_style", 0).coerceIn(0, 3)
        body.addView(card().apply {
            addView(label("МАНЕРА ОБЩЕНИЯ", 9f, muted, true))
            addView(label("Стиль речи", 17f, white, true).apply { setPadding(0, dp(5), 0, dp(8)) })
            styles.forEachIndexed { index, name ->
                radioOption(styleGroup, name, selectedStyle == index, 20 + index)
            }
            addView(styleGroup)
        }, fullLp(bottom = 10))

        val swear = CheckBox(this).apply {
            text = "Мат в ответах"
            textSize = 14f
            setTextColor(white)
            isChecked = prefs.getBoolean("ai_swear", false)
            buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            setPadding(dp(4), dp(6), 0, dp(6))
        }
        val concise = CheckBox(this).apply {
            text = "Короткие ответы"
            textSize = 14f
            setTextColor(white)
            isChecked = prefs.getBoolean("ai_concise", false)
            buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            setPadding(dp(4), dp(6), 0, dp(6))
        }
        body.addView(card().apply {
            addView(label("ДОПОЛНИТЕЛЬНО", 9f, muted, true))
            addView(swear)
            addView(label("Если включено, VOX будет использовать крепкие выражения естественно и по ситуации, а не вставлять их в каждую фразу.", 11f, muted))
            addView(concise)
        }, fullLp(bottom = 14))

        body.addView(actionChip("СОХРАНИТЬ НАСТРОЙКИ") {
            prefs.edit()
                .putString("ai_mode", if (modeGroup.checkedRadioButtonId == 11) "coder" else "chat")
                .putInt("ai_style", (styleGroup.checkedRadioButtonId - 20).coerceIn(0, 3))
                .putBoolean("ai_swear", swear.isChecked)
                .putBoolean("ai_concise", concise.isChecked)
                .apply()
            Toast.makeText(this, "Настройки общения сохранены", Toast.LENGTH_SHORT).show()
            showSettings()
        }, fullLp(bottom = 8))
        body.addView(actionChip("← НАЗАД К НАСТРОЙКАМ") { showSettings() }, fullLp())
        animateScreen()
    }

    private fun buttonVisible(id: String): Boolean = prefs.getBoolean("style_button_visible_$id", true)

    private fun buttonOrder(): List<String> {
        val defaults = listOf("conversation", "commands", "plans", "smart", "chains", "open", "create", "settings")
        return try {
            val saved = JSONArray(prefs.getString("style_button_order", "[]") ?: "[]")
            val parsed = (0 until saved.length()).mapNotNull { saved.optString(it).takeIf { id -> id in defaults } }
            (parsed + defaults.filter { it !in parsed }).distinct()
        } catch (_: Exception) { defaults }
    }

    private fun navButtonInfo(id: String): Pair<String, String>? = when (id) {
        "conversation" -> "◉" to "Разговор"
        "commands" -> "Ⅱ" to "Команд"
        "plans" -> "▤" to "Планы"
        "smart" -> "◷" to "Умно"
        "chains" -> "⇢" to "Цепи"
        "open" -> "↗" to "Открыть"
        "create" -> "+" to "Создать"
        "settings" -> "⚙" to "Настрой"
        else -> null
    }

    private fun showButtonCustomization() {
        currentTab = "button_styles"
        updateSnowControls()
        val navIds = listOf("conversation", "commands", "plans", "smart", "chains", "open", "create", "settings")
        val extraIds = listOf("model", "mic", "send")
        val names = mapOf(
            "conversation" to "Разговор", "commands" to "Команды", "plans" to "Планы",
            "smart" to "Умно", "chains" to "Цепи", "open" to "Открыть",
            "create" to "Создать", "settings" to "Настройки",
            "model" to "Выбор модели AI", "mic" to "Микрофон", "send" to "Отправка сообщения"
        )
        val visibility = (navIds + extraIds).associateWith { buttonVisible(it) }.toMutableMap()
        visibility["settings"] = true
        var order = buttonOrder().toMutableList()
        var scale = prefs.getInt("style_button_scale", 100).coerceIn(70, 140)
        lateinit var render: () -> Unit
        render = {
            body.removeAllViews()
            body.addView(label("ПЕРСОНАЛИЗАЦИЯ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
            body.addView(label("Кнопки на экране", 27f, white, true).apply { setPadding(0, 0, 0, dp(6)) })
            body.addView(label("Меняй порядок, размер и видимость. Изменения вступят в силу только после подтверждения.", 12f, muted).apply { setPadding(0, 0, 0, dp(12)) })
            body.addView(label("НИЖНЯЯ ПАНЕЛЬ · ПОРЯДОК", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(7)) })
            order.forEachIndexed { index, id ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glass(14)
                    setPadding(dp(10), dp(7), dp(7), dp(7))
                }
                val check = CheckBox(this).apply {
                    text = names[id] ?: id
                    setTextColor(white)
                    buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                    isChecked = visibility[id] ?: true
                    isEnabled = id != "settings"
                    setOnCheckedChangeListener { _, checked -> visibility[id] = checked }
                }
                row.addView(check, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(label("↑", 20f, if (index > 0) accent else muted, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    isEnabled = index > 0
                    setOnClickListener { if (index > 0) { val v = order.removeAt(index); order.add(index - 1, v); render() } }
                })
                row.addView(label("↓", 20f, if (index < order.lastIndex) accent else muted, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    isEnabled = index < order.lastIndex
                    setOnClickListener { if (index < order.lastIndex) { val v = order.removeAt(index); order.add(index + 1, v); render() } }
                })
                body.addView(row, fullLp(bottom = 5))
            }
            body.addView(label("ПАНЕЛЬ ВВОДА", 10f, accent, true).apply { setPadding(0, dp(12), 0, dp(7)) })
            extraIds.forEach { id ->
                val check = CheckBox(this).apply {
                    text = names[id] ?: id
                    setTextColor(white)
                    buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                    isChecked = visibility[id] ?: true
                    setOnCheckedChangeListener { _, checked -> visibility[id] = checked }
                }
                body.addView(check, fullLp(bottom = 3))
            }
            val sizeLabel = label("Размер кнопок: $scale%", 12f, muted)
            body.addView(sizeLabel, fullLp(top = 12, bottom = 3))
            body.addView(SeekBar(this).apply {
                max = 70
                progress = scale - 70
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                thumbTintList = android.content.res.ColorStateList.valueOf(white)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        scale = value + 70
                        sizeLabel.text = "Размер кнопок: $scale%"
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }, fullLp(bottom = 12))
            body.addView(actionChip("СОХРАНИТЬ ИЗМЕНЕНИЯ") {
                val edit = prefs.edit().putString("style_button_order", JSONArray(order).toString())
                    .putInt("style_button_scale", scale)
                visibility.forEach { (id, shown) -> edit.putBoolean("style_button_visible_$id", if (id == "settings") true else shown) }
                edit.apply()
                buildUi()
                setStatus("Расположение кнопок сохранено")
            }, fullLp(bottom = 7))
            body.addView(actionChip("ОТМЕНИТЬ") { showStyles() }, fullLp(bottom = 7))
            animateScreen()
        }
        render()
    }

    private fun showStyles() {
        currentTab = "styles"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("ПЕРСОНАЛИЗАЦИЯ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        body.addView(label("Стили", 28f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Настрой оформление, кнопки и фон приложения.", 12f, muted).apply { setPadding(0, 0, 0, dp(14)) })
        body.addView(actionChip("НАСТРОИТЬ КНОПКИ НА ЭКРАНЕ") { showButtonCustomization() }, fullLp(bottom = 10))

        body.addView(label("ОБОИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        body.addView(actionChip("ВЫБРАТЬ ФОТО ИЗ ГАЛЕРЕИ") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, 914)
        }, fullLp(bottom = 7))
        body.addView(actionChip("УБРАТЬ ФОТО И ВЕРНУТЬ СТАНДАРТНЫЙ ФОН") {
            prefs.edit().remove("style_wallpaper_uri").apply()
            applyBackdrop()
            showStyles()
        }, fullLp(bottom = 5))
        val dimLabel = label("", 12f, muted)
        fun updateDim(v: Int) { dimLabel.text = "Затемнение обоев: $v%" }
        updateDim(prefs.getInt("style_wallpaper_dim", 28).coerceIn(0, 80))
        body.addView(dimLabel, fullLp(top = 8, bottom = 2))
        body.addView(SeekBar(this).apply {
            max = 80
            progress = prefs.getInt("style_wallpaper_dim", 28).coerceIn(0, 80)
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    updateDim(value)
                    if (fromUser) { prefs.edit().putInt("style_wallpaper_dim", value).apply(); applyBackdrop() }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 10))

        val blurLabel = label("", 12f, muted)
        fun updateBlur(v: Int) { blurLabel.text = "Размытие обоев: $v" }
        updateBlur(prefs.getInt("style_wallpaper_blur", 0).coerceIn(0, 20))
        body.addView(blurLabel, fullLp(top = 8, bottom = 2))
        body.addView(SeekBar(this).apply {
            max = 20
            progress = prefs.getInt("style_wallpaper_blur", 0).coerceIn(0, 20)
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    updateBlur(value)
                    if (fromUser) { prefs.edit().putInt("style_wallpaper_blur", value).apply(); applyBackdrop() }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 10))

        body.addView(dividerLine(), fullLp(top = 8, bottom = 8))
        body.addView(label("ЦВЕТ АКЦЕНТА", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        val accentNames = listOf("Ледяной", "Мятный", "Лавандовый", "Тёплый", "Янтарный", "Белый")
        val accentColors = intArrayOf(Color.rgb(170,207,207), Color.rgb(137,207,170), Color.rgb(190,170,235), Color.rgb(225,190,150), Color.rgb(220,165,90), Color.rgb(235,238,240))
        val accentPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, accentNames)
            setSelection(accentColors.indexOf(prefs.getInt("style_accent", accentColors[0])).coerceAtLeast(0))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (prefs.getInt("style_accent", accentColors[0]) != accentColors[position]) {
                        prefs.edit().putInt("style_accent", accentColors[position]).apply()
                        showStyles()
                    }
                }
            }
        }
        body.addView(accentPicker, fullLp(bottom = 10))

        body.addView(label("ЦВЕТ СООБЩЕНИЙ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        val bubbleNames = listOf("Графит", "Зелёный", "Фиолетовый", "Песочный", "Серый", "Морской")
        fun bubblePicker(title: String, key: String, initial: Int) {
            body.addView(label(title, 12f, muted).apply { setPadding(0, dp(5), 0, dp(4)) })
            val picker = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, bubbleNames)
                setSelection(prefs.getInt(key, initial).coerceIn(0, bubbleNames.lastIndex))
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (prefs.getInt(key, initial) != position) prefs.edit().putInt(key, position).apply()
                    }
                }
            }
            body.addView(picker, fullLp(bottom = 6))
        }
        bubblePicker("Сообщения пользователя", "style_user_bubble", 0)
        bubblePicker("Сообщения VOX", "style_vox_bubble", 4)

        val alphaLabel = label("", 12f, muted)
        fun updateAlpha(v: Int) { alphaLabel.text = "Прозрачность сообщений: $v%" }
        updateAlpha(prefs.getInt("style_bubble_alpha", 94).coerceIn(35, 100))
        body.addView(alphaLabel, fullLp(top = 8, bottom = 2))
        body.addView(SeekBar(this).apply {
            max = 65
            progress = prefs.getInt("style_bubble_alpha", 94).coerceIn(35, 100) - 35
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val v = value + 35
                    updateAlpha(v)
                    if (fromUser) prefs.edit().putInt("style_bubble_alpha", v).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 8))

        val textLabel = label("", 12f, muted)
        fun updateText(v: Int) { textLabel.text = "Размер текста сообщений: $v%" }
        updateText(prefs.getInt("style_chat_text_scale", 100).coerceIn(80, 140))
        body.addView(textLabel, fullLp(top = 8, bottom = 2))
        body.addView(SeekBar(this).apply {
            max = 60
            progress = prefs.getInt("style_chat_text_scale", 100).coerceIn(80, 140) - 80
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val v = value + 80
                    updateText(v)
                    if (fromUser) prefs.edit().putInt("style_chat_text_scale", v).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 8))

        body.addView(actionChip("СБРОСИТЬ СТИЛИ") {
            prefs.edit().remove("style_wallpaper_uri").remove("style_wallpaper_dim").remove("style_wallpaper_blur")
                .remove("style_accent").remove("style_user_bubble").remove("style_vox_bubble")
                .remove("style_bubble_alpha").remove("style_chat_text_scale")
                .remove("style_button_order").remove("style_button_scale")
                .remove("style_button_visible_conversation").remove("style_button_visible_commands")
                .remove("style_button_visible_plans").remove("style_button_visible_smart")
                .remove("style_button_visible_chains").remove("style_button_visible_open")
                .remove("style_button_visible_create").remove("style_button_visible_model")
                .remove("style_button_visible_mic").remove("style_button_visible_send").apply()
            applyBackdrop()
            showStyles()
        }, fullLp(top = 12, bottom = 8))
        body.addView(actionChip("← НАЗАД К НАСТРОЙКАМ") { showSettings() }, fullLp(top = 6))
        animateScreen()
    }

    private fun showSettings() {
        currentTab = "settings"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("НАСТРОЙКИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(10)) })
        body.addView(label("Настройки VOX", 29f, white, true).apply { setPadding(0, 0, 0, dp(16)) })
        body.addView(card().apply {
            addView(label("ПЕРСОНАЛИЗАЦИЯ", 9f, muted, true))
            addView(label("Стили", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Обои из галереи, цвета сообщений, акцент и прозрачность.", 12f, muted))
            setOnClickListener { showStyles() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("КАСТОМИЗАЦИЯ", 9f, muted, true))
            addView(label("Интерфейс", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            setOnClickListener { showInterfaceCustomization() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ОБЩЕНИЕ С VOX", 9f, muted, true))
            addView(label("Характер и стиль ответов", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Режим собеседника, тон, мат и длина ответов.", 12f, muted))
            setOnClickListener { showAiPersonalitySettings() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ЛОКАЛЬНЫЙ ИИ", 9f, muted, true))
            addView(label("Модели на телефоне", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Выбери модель от компактной до мощной. Скачивание запускается отдельно после выбора.", 12f, muted))
            setOnClickListener { showLocalModels() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ГОЛОС", 9f, muted, true))
            addView(label("Голос и озвучка", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Выбор системного голоса и проверка звучания.", 12f, muted))
            setOnClickListener { showVoiceSettings() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ПОИСК", 9f, muted, true))
            addView(label("Поиск по всей истории", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Найди сообщения во всех чатах и записи команд на этом телефоне.", 12f, muted))
            setOnClickListener { showHistorySearch() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ОБНОВЛЕНИЕ", 9f, muted, true))
            addView(label("Установить обновление из файла", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Выбери APK, уже сохранённый на телефоне. Установка проходит через Android, без сервера.", 12f, muted))
            setOnClickListener { chooseLocalUpdate() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ВОССТАНОВЛЕНИЕ", 9f, muted, true))
            addView(label("Откатить обновление", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label(
                if (java.io.File(filesDir, "rollback/vox_previous.apk").exists())
                    "Вернуть предыдущую установленную версию VOX."
                else "Резервная копия появится после установки следующего обновления через VOX.",
                12f, muted
            ))
            setOnClickListener { rollbackUpdate() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        animateScreen()
    }

    private data class GiftPalette(val name: String, val center: Int, val edge: Int, val symbol: Int, val text: Int)

    private fun giftPalettes(): List<GiftPalette> = listOf(
        GiftPalette("Onyx Black",0xFF24272B.toInt(),0xFF080A0D.toInt(),0xFF68717C.toInt(),Color.WHITE),
        GiftPalette("Midnight Blue",0xFF263B65.toInt(),0xFF09152E.toInt(),0xFF8EA9E8.toInt(),Color.WHITE),
        GiftPalette("Silver Blue",0xFFB5C8D8.toInt(),0xFF536C82.toInt(),0xFFE8F2FA.toInt(),Color.WHITE),
        GiftPalette("Strawberry",0xFFFF7897.toInt(),0xFF9C2348.toInt(),0xFFFFD5DF.toInt(),Color.WHITE),
        GiftPalette("Copper",0xFFB8754E.toInt(),0xFF4D261C.toInt(),0xFFE7B08A.toInt(),Color.WHITE),
        GiftPalette("Raspberry",0xFFD94D85.toInt(),0xFF681C4D.toInt(),0xFFFFB8D3.toInt(),Color.WHITE),
        GiftPalette("Platinum",0xFFE1E4E8.toInt(),0xFF747C87.toInt(),0xFFFFFFFF.toInt(),0xFF18202A.toInt()),
        GiftPalette("Ivory White",0xFFFFF0D2.toInt(),0xFF9B8064.toInt(),0xFFFFFFFF.toInt(),0xFF30271E.toInt()),
        GiftPalette("Electric Purple",0xFFAA4CFF.toInt(),0xFF3B146F.toInt(),0xFFE0B8FF.toInt(),Color.WHITE),
        GiftPalette("Electric Indigo",0xFF586BFF.toInt(),0xFF171B68.toInt(),0xFFB9C3FF.toInt(),Color.WHITE),
        GiftPalette("Grape",0xFF9A5BBF.toInt(),0xFF3B1B59.toInt(),0xFFDAB2F4.toInt(),Color.WHITE),
        GiftPalette("Desert Sand",0xFFD4B58A.toInt(),0xFF69513C.toInt(),0xFFF7E2BC.toInt(),Color.WHITE),
        GiftPalette("Sky Blue",0xFF70C7F5.toInt(),0xFF205B92.toInt(),0xFFD2F1FF.toInt(),0xFF102B43.toInt()),
        GiftPalette("Indigo Dye",0xFF4057A2.toInt(),0xFF151C4D.toInt(),0xFFAAB8FF.toInt(),Color.WHITE),
        GiftPalette("AnyLight",0xFFE9E7D8.toInt(),0xFF878A7A.toInt(),Color.WHITE,0xFF20221D.toInt()),
        GiftPalette("Olive",0xFF9A9A50.toInt(),0xFF45451F.toInt(),0xFFD8D99A.toInt(),Color.WHITE),
        GiftPalette("Cappuccino",0xFFB78A6C.toInt(),0xFF50382D.toInt(),0xFFE8C9AE.toInt(),Color.WHITE),
        GiftPalette("Mint Green",0xFF73C9A7.toInt(),0xFF205D4C.toInt(),0xFFC8F5E3.toInt(),0xFF14392F.toInt()),
        GiftPalette("Coral Red",0xFFFF786C.toInt(),0xFF8E2E36.toInt(),0xFFFFD0C7.toInt(),Color.WHITE),
        GiftPalette("Pacific Green",0xFF36A98A.toInt(),0xFF124B43.toInt(),0xFFA3E9D2.toInt(),Color.WHITE),
        GiftPalette("Aquamarine",0xFF54C8C4.toInt(),0xFF1B5966.toInt(),0xFFCBFFFF.toInt(),0xFF10343A.toInt()),
        GiftPalette("Sapphire",0xFF3979D8.toInt(),0xFF102D70.toInt(),0xFFB4D4FF.toInt(),Color.WHITE),
        GiftPalette("Navy Blue",0xFF34527A.toInt(),0xFF101D35.toInt(),0xFF9CB9DE.toInt(),Color.WHITE),
        GiftPalette("Steel Grey",0xFF8C9AA5.toInt(),0xFF3A444C.toInt(),0xFFD8E1E7.toInt(),Color.WHITE),
        GiftPalette("Rosewood",0xFF9B5264.toInt(),0xFF431E32.toInt(),0xFFE8AFC0.toInt(),Color.WHITE),
        GiftPalette("Caramel",0xFFC18A4F.toInt(),0xFF633A20.toInt(),0xFFFFD6A0.toInt(),Color.WHITE),
        GiftPalette("Orange",0xFFFF9A35.toInt(),0xFF8A3D16.toInt(),0xFFFFD8A3.toInt(),Color.WHITE),
        GiftPalette("English Violet",0xFF8860A8.toInt(),0xFF352044.toInt(),0xFFD7B9F0.toInt(),Color.WHITE),
        GiftPalette("Turquoise",0xFF25BDB8.toInt(),0xFF07565D.toInt(),0xFFB2FFFA.toInt(),0xFF10343A.toInt()),
        GiftPalette("Neon Blue",0xFF347BFF.toInt(),0xFF142A82.toInt(),0xFFB6D0FF.toInt(),Color.WHITE),
        GiftPalette("Moonstone",0xFF9CAFC3.toInt(),0xFF43566D.toInt(),0xFFE4F0FF.toInt(),Color.WHITE),
        GiftPalette("French Blue",0xFF548AC7.toInt(),0xFF1E3B70.toInt(),0xFFBBD8FF.toInt(),Color.WHITE),
        GiftPalette("Khaki Green",0xFF9B9360.toInt(),0xFF4D472C.toInt(),0xFFE3D9A3.toInt(),Color.WHITE),
        GiftPalette("Pistachio",0xFFB2C96D.toInt(),0xFF52632E.toInt(),0xFFEAF5B8.toInt(),0xFF263016.toInt()),
        GiftPalette("Chocolate",0xFF855A48.toInt(),0xFF301C1A.toInt(),0xFFD5A68C.toInt(),Color.WHITE),
        GiftPalette("Lavender",0xFFB39AE5.toInt(),0xFF514078.toInt(),0xFFE9DFFF.toInt(),0xFF30234D.toInt()),
        GiftPalette("Purple",0xFF9854C9.toInt(),0xFF3D1B66.toInt(),0xFFE0B6FF.toInt(),Color.WHITE),
        GiftPalette("Shamrock Green",0xFF36A96A.toInt(),0xFF12472F.toInt(),0xFFB5F2CB.toInt(),Color.WHITE),
        GiftPalette("Burgundy",0xFF923B56.toInt(),0xFF3D1429.toInt(),0xFFE6A5B8.toInt(),Color.WHITE),
        GiftPalette("Pine Green",0xFF287C61.toInt(),0xFF0D352B.toInt(),0xFFA3E1C9.toInt(),Color.WHITE),
        GiftPalette("Roman Silver",0xFFB3B7BC.toInt(),0xFF555B64.toInt(),0xFFECEFF2.toInt(),0xFF24282D.toInt()),
        GiftPalette("Satin Gold",0xFFE2BC69.toInt(),0xFF79501C.toInt(),0xFFFFE9B5.toInt(),0xFF3A2810.toInt()),
        GiftPalette("Cobalt Blue",0xFF315FC4.toInt(),0xFF12265F.toInt(),0xFFAFC5FF.toInt(),Color.WHITE),
        GiftPalette("Chestnut",0xFF995E42.toInt(),0xFF47251E.toInt(),0xFFE3B69B.toInt(),Color.WHITE),
        GiftPalette("Carrot Juice",0xFFFF8D37.toInt(),0xFF8C3A17.toInt(),0xFFFFD3A1.toInt(),Color.WHITE),
        GiftPalette("Battleship Grey",0xFF727E87.toInt(),0xFF303940.toInt(),0xFFD0D9DF.toInt(),Color.WHITE),
        GiftPalette("Amber",0xFFFFB02E.toInt(),0xFF82430E.toInt(),0xFFFFE0A0.toInt(),Color.WHITE),
        GiftPalette("Pure Gold",0xFFFFD36A.toInt(),0xFF8B5A16.toInt(),0xFFFFF0BC.toInt(),0xFF3D290D.toInt()),
        GiftPalette("Pacific Cyan",0xFF27B7C9.toInt(),0xFF0D4C68.toInt(),0xFFB6F5FF.toInt(),Color.WHITE),
        GiftPalette("Azure Blue",0xFF3F9BE8.toInt(),0xFF164A83.toInt(),0xFFC5E6FF.toInt(),Color.WHITE),
        GiftPalette("Fandango",0xFFD04B9B.toInt(),0xFF5D1D62.toInt(),0xFFFFB9E4.toInt(),Color.WHITE),
        GiftPalette("Cyberpunk",0xFFEC4BB8.toInt(),0xFF3A1C75.toInt(),0xFFFFC4F1.toInt(),Color.WHITE),
        GiftPalette("Hunter Green",0xFF386B4A.toInt(),0xFF142F25.toInt(),0xFFB5E4C1.toInt(),Color.WHITE),
        GiftPalette("Lemongrass",0xFFC7D65E.toInt(),0xFF586124.toInt(),0xFFF2F8B5.toInt(),0xFF303616.toInt()),
        GiftPalette("Persimmon",0xFFE56A42.toInt(),0xFF702B25.toInt(),0xFFFFC1A8.toInt(),Color.WHITE),
        GiftPalette("Dark Lilac",0xFF7652A5.toInt(),0xFF2D1A51.toInt(),0xFFD1B7F5.toInt(),Color.WHITE),
        GiftPalette("Emerald",0xFF159B72.toInt(),0xFF064C3A.toInt(),0xFF9DF2D0.toInt(),Color.WHITE),
        GiftPalette("Jade Green",0xFF35A98A.toInt(),0xFF124E43.toInt(),0xFFB6F3DF.toInt(),Color.WHITE),
        GiftPalette("Mystic Pearl",0xFFE7DCEB.toInt(),0xFF77627F.toInt(),0xFFFFF6FF.toInt(),0xFF33243A.toInt()),
        GiftPalette("Malachite",0xFF18A66B.toInt(),0xFF075337.toInt(),0xFFB5FFD7.toInt(),Color.WHITE),
        GiftPalette("Deep Cyan",0xFF168D9E.toInt(),0xFF073B52.toInt(),0xFF9DEEFF.toInt(),Color.WHITE),
        GiftPalette("Camo Green",0xFF65734B.toInt(),0xFF273325.toInt(),0xFFC6D4A2.toInt(),Color.WHITE),
        GiftPalette("Ranger Green",0xFF60765A.toInt(),0xFF263B2C.toInt(),0xFFC0D8B6.toInt(),Color.WHITE),
        GiftPalette("Tomato",0xFFE34D42.toInt(),0xFF6D1D25.toInt(),0xFFFFC0B8.toInt(),Color.WHITE),
        GiftPalette("Light Olive",0xFFA5A36B.toInt(),0xFF4B4B2C.toInt(),0xFFE8E5B0.toInt(),Color.WHITE),
        GiftPalette("Fire Engine",0xFFE23D46.toInt(),0xFF721D2B.toInt(),0xFFFFB9BD.toInt(),Color.WHITE),
        GiftPalette("Gunship Green",0xFF596B5B.toInt(),0xFF24372D.toInt(),0xFFC1D2C2.toInt(),Color.WHITE),
        GiftPalette("Mexican Pink",0xFFEC5B9D.toInt(),0xFF78204F.toInt(),0xFFFFC7E0.toInt(),Color.WHITE),
        GiftPalette("Rifle Green",0xFF485C4C.toInt(),0xFF192B25.toInt(),0xFFB7CDBB.toInt(),Color.WHITE),
        GiftPalette("Seal Brown",0xFF79523F.toInt(),0xFF33221E.toInt(),0xFFD2AE91.toInt(),Color.WHITE),
        GiftPalette("Tactical Pine",0xFF315D4D.toInt(),0xFF102E28.toInt(),0xFFA4D3BE.toInt(),Color.WHITE),
        GiftPalette("Burnt Sienna",0xFFC46B4D.toInt(),0xFF542B27.toInt(),0xFFF1B79C.toInt(),Color.WHITE),
        GiftPalette("Carmine",0xFFB92F50.toInt(),0xFF4C1529.toInt(),0xFFF5A6BA.toInt(),Color.WHITE),
        GiftPalette("Celtic Blue",0xFF3E83C8.toInt(),0xFF19365F.toInt(),0xFFB7D9FF.toInt(),Color.WHITE),
        GiftPalette("Dark Green",0xFF276044.toInt(),0xFF0C2B20.toInt(),0xFFA4D6B5.toInt(),Color.WHITE),
        GiftPalette("Feldgrau",0xFF66736B.toInt(),0xFF28352F.toInt(),0xFFC5D0C9.toInt(),Color.WHITE),
        GiftPalette("French Violet",0xFF8053A8.toInt(),0xFF311C50.toInt(),0xFFD8B9F2.toInt(),Color.WHITE),
        GiftPalette("Gunmetal",0xFF59616C.toInt(),0xFF20252D.toInt(),0xFFC0CAD6.toInt(),Color.WHITE),
        GiftPalette("Marine Blue",0xFF315A87.toInt(),0xFF11243F.toInt(),0xFFAAC8E8.toInt(),Color.WHITE),
        GiftPalette("Mustard",0xFFD4A53D.toInt(),0xFF6C4818.toInt(),0xFFFFE1A0.toInt(),0xFF38270D.toInt()),
        GiftPalette("Old Gold",0xFFC39A43.toInt(),0xFF61451D.toInt(),0xFFFFE4A2.toInt(),0xFF30230D.toInt()),
        GiftPalette("Black",0xFF303236.toInt(),0xFF090A0C.toInt(),0xFF7D858F.toInt(),Color.WHITE),
        GiftPalette("Arctic Ice",0xFFB6E2F2.toInt(),0xFF315C78.toInt(),0xFFE9FAFF.toInt(),0xFF142D3A.toInt()),
        GiftPalette("Solar Flare",0xFFFFB84D.toInt(),0xFF8A2E22.toInt(),0xFFFFE5A8.toInt(),Color.WHITE),
        GiftPalette("Obsidian Violet",0xFF553A75.toInt(),0xFF100E1C.toInt(),0xFFC6A2F2.toInt(),Color.WHITE),
        GiftPalette("Glacier Mint",0xFF9DE8D2.toInt(),0xFF276B68.toInt(),0xFFE2FFF4.toInt(),0xFF163B37.toInt()),
        GiftPalette("Solaris",0xFFFFD27D.toInt(),0xFFB34C37.toInt(),0xFFFFF0C2.toInt(),0xFF49271A.toInt()),
        GiftPalette("Deep Space",0xFF384B72.toInt(),0xFF090D1B.toInt(),0xFF9EB9F2.toInt(),Color.WHITE),
        GiftPalette("Aurora",0xFF5CC9A7.toInt(),0xFF433A83.toInt(),0xFFD3FFE9.toInt(),Color.WHITE),
        GiftPalette("Blood Moon",0xFFB44750.toInt(),0xFF240E1A.toInt(),0xFFFFB6A8.toInt(),Color.WHITE),
        GiftPalette("Opal",0xFFC9D7E7.toInt(),0xFF746A9D.toInt(),0xFFFFF5FF.toInt(),0xFF29243B.toInt()),
        GiftPalette("Graphite",0xFF626B75.toInt(),0xFF15191F.toInt(),0xFFD2DAE2.toInt(),Color.WHITE),
        GiftPalette("Lava",0xFFFF7048.toInt(),0xFF491426.toInt(),0xFFFFC18E.toInt(),Color.WHITE),
        GiftPalette("Blueberry",0xFF6375D6.toInt(),0xFF20234E.toInt(),0xFFD1D8FF.toInt(),Color.WHITE),
        GiftPalette("Peach Pearl",0xFFFFC6A8.toInt(),0xFF8D5263.toInt(),0xFFFFF0E5.toInt(),0xFF3C2630.toInt()),
        GiftPalette("Glowing Moss",0xFF8DAE62.toInt(),0xFF263B2B.toInt(),0xFFE1F6A9.toInt(),0xFF1D2A1C.toInt()),
        GiftPalette("Cosmic Pink",0xFFE76AB5.toInt(),0xFF37205D.toInt(),0xFFFFD3F1.toInt(),Color.WHITE),
        GiftPalette("Frozen Steel",0xFF9AB4C7.toInt(),0xFF344B63.toInt(),0xFFE8F7FF.toInt(),0xFF172C3C.toInt()),
        GiftPalette("Royal Teal",0xFF218F91.toInt(),0xFF102D42.toInt(),0xFFB5F4E9.toInt(),Color.WHITE),
        GiftPalette("Velvet Red",0xFFB94C63.toInt(),0xFF42182D.toInt(),0xFFFFC0C9.toInt(),Color.WHITE),
        GiftPalette("Lemon Ice",0xFFE0E887.toInt(),0xFF68713B.toInt(),0xFFF9FFD2.toInt(),0xFF30351B.toInt()),
        GiftPalette("Neon Orchid",0xFFD34DDB.toInt(),0xFF39165D.toInt(),0xFFFFC7FF.toInt(),Color.WHITE)
    )

    private fun tuneColor(color: Int): Int {
        val brightness = prefs.getInt("backdrop_brightness", 0).coerceIn(-70, 70)
        val r = (Color.red(color) + brightness * 1.7f).toInt().coerceIn(0,255)
        val g = (Color.green(color) + brightness * 1.7f).toInt().coerceIn(0,255)
        val b = (Color.blue(color) + brightness * 1.7f).toInt().coerceIn(0,255)
        val saturation = prefs.getInt("backdrop_saturation", 100).coerceIn(0,180) / 100f
        val gray = (r * .299f + g * .587f + b * .114f)
        return Color.rgb((gray+(r-gray)*saturation).toInt().coerceIn(0,255),(gray+(g-gray)*saturation).toInt().coerceIn(0,255),(gray+(b-gray)*saturation).toInt().coerceIn(0,255))
    }

    private inner class GiftBackdropDrawable(
        private val palette: GiftPalette,
        private val radius: Int = 0,
        private val borderColor: Int = Color.TRANSPARENT,
        private val applyGlow: Boolean = true,
        private val applyTuning: Boolean = true,
        private val chainScope: Boolean = false
    ) : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun draw(canvas: android.graphics.Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val save = canvas.save()
            val path = android.graphics.Path().apply {
                addRoundRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), radius.toFloat(), radius.toFloat(), android.graphics.Path.Direction.CW)
            }
            canvas.clipPath(path)
            // Palette previews stay at their original colors, independent of backdrop tuning.
            val colorTuner: (Int) -> Int = if (chainScope) ::tuneChainColor else ::tuneColor
            val c1 = if (applyTuning) colorTuner(palette.center) else palette.center
            val c2 = if (applyTuning) colorTuner(palette.edge) else palette.edge
            val c3 = if (applyTuning) colorTuner(Color.rgb(7,9,12)) else Color.rgb(7,9,12)
            val previewOnly = !applyTuning && !applyGlow
            val angle = if (previewOnly) 0 else prefs.getInt(if (chainScope) "chain_window_gradient" else "backdrop_gradient", 0)
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val coords = when(angle) {
                1 -> floatArrayOf(b.left.toFloat(),cy,b.right.toFloat(),cy)
                2 -> floatArrayOf(b.left.toFloat(),b.top.toFloat(),b.right.toFloat(),b.bottom.toFloat())
                3 -> floatArrayOf(b.left.toFloat(),b.bottom.toFloat(),b.right.toFloat(),b.top.toFloat())
                else -> floatArrayOf(cx,b.top.toFloat(),cx,b.bottom.toFloat())
            }
            p.shader = android.graphics.LinearGradient(coords[0],coords[1],coords[2],coords[3],intArrayOf(c1,c2,c3),null,android.graphics.Shader.TileMode.CLAMP)
            canvas.drawRect(b,p)
            p.shader = null

            val glow = if (applyGlow) prefs.getInt(if (chainScope) "chain_window_glow" else "backdrop_glow", 45).coerceIn(0,100) else 0
            if (glow > 0) {
                val glowColor = if (applyTuning) colorTuner(palette.symbol) else palette.symbol
                p.shader = android.graphics.RadialGradient(b.left + b.width()*.76f,b.top + b.height()*.18f,
                    b.width()*.82f,intArrayOf(Color.argb(glow*2,Color.red(glowColor),Color.green(glowColor),Color.blue(glowColor)),Color.TRANSPARENT),null,android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRect(b,p)
                p.shader = null
            }

            val opacity = if (previewOnly) 0 else prefs.getInt(if (chainScope) "chain_window_pattern_opacity" else "backdrop_pattern_opacity", 24).coerceIn(0,100)
            val style = prefs.getInt(if (chainScope) "chain_window_pattern" else "backdrop_pattern", 0)
            if (opacity > 0) {
                p.color = if (applyTuning) colorTuner(palette.symbol) else palette.symbol
                p.alpha = opacity * 2
                p.style = android.graphics.Paint.Style.STROKE
                p.strokeWidth = (1.0f + opacity / 70f) * resources.displayMetrics.density
                val step = (42 * resources.displayMetrics.density).coerceAtLeast(25f)
                when(style) {
                    0 -> {
                        var y=b.top.toFloat()-step
                        while(y<b.bottom+step) { var x=b.left.toFloat()-step; while(x<b.right+step) { canvas.drawCircle(x,y,step*.2f,p); x+=step }; y+=step }
                    }
                    1 -> {
                        var y=b.top.toFloat()-step
                        while(y<b.bottom+step) { canvas.drawLine(b.left.toFloat(),y,b.right.toFloat(),y+step,p); y+=step }
                    }
                    2 -> {
                        var y=b.top.toFloat(); while(y<b.bottom) { canvas.drawLine(b.left.toFloat(),y,b.right.toFloat(),y,p); y+=step*.55f }
                        var x=b.left.toFloat(); while(x<b.right) { canvas.drawLine(x,b.top.toFloat(),x,b.bottom.toFloat(),p); x+=step*.55f }
                    }
                    3 -> {
                        var y=b.top.toFloat()+step/2; var row=0
                        while(y<b.bottom) { var x=b.left.toFloat()+step/2+(if(row%2==0)0f else step/2); while(x<b.right) { canvas.drawLine(x-step*.12f,y,x+step*.12f,y,p); canvas.drawLine(x,y-step*.12f,x,y+step*.12f,p); x+=step }; y+=step; row++ }
                    }
                    4 -> {
                        var y=b.top.toFloat(); while(y<b.bottom) { var x=b.left.toFloat(); while(x<b.right) { canvas.drawCircle(x,y,step*.08f,p); x+=step }; y+=step }
                    }
                }
                p.style = android.graphics.Paint.Style.FILL
            }
            if (borderColor != Color.TRANSPARENT) {
                p.alpha=255; p.color=borderColor; p.style=android.graphics.Paint.Style.STROKE
                p.strokeWidth=1.4f*resources.displayMetrics.density
                canvas.drawRoundRect(b.left.toFloat(),b.top.toFloat(),b.right.toFloat(),b.bottom.toFloat(),radius.toFloat(),radius.toFloat(),p)
            }
            p.style=android.graphics.Paint.Style.FILL
            canvas.restoreToCount(save)
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { p.colorFilter = colorFilter }
        @Suppress("DEPRECATION")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun softenWallpaper(source: android.graphics.Bitmap, amount: Int): android.graphics.Bitmap {
        if (amount <= 0) return source
        val factor = 1f + amount.coerceIn(0, 20) / 5f
        val smallWidth = (source.width / factor).toInt().coerceAtLeast(1)
        val smallHeight = (source.height / factor).toInt().coerceAtLeast(1)
        val reduced = android.graphics.Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
        val softened = android.graphics.Bitmap.createScaledBitmap(reduced, source.width, source.height, true)
        if (reduced !== source && reduced !== softened) reduced.recycle()
        if (source !== softened) source.recycle()
        return softened
    }

    private fun selectedBackdrop(): android.graphics.drawable.Drawable {
        // A live backdrop, when chosen, sits above the photo wallpaper and the classic palettes. Their settings are never touched.
        val liveSpec = VoxBackdrops.byId(prefs.getString("live_backdrop", null))
        lastMotionAllowed = motionAllowed()
        if (liveSpec != null) {
            val intensity = prefs.getInt("live_backdrop_intensity", 70).coerceIn(20, 100) / 100f
            val live = VoxLiveBackdrop(liveSpec, intensity, lastMotionAllowed)
            liveBackdrop = live
            // A drawable that is already "visible" is never told to start by the View, so start the loop explicitly.
            live.setPaused(false)
            return live
        }
        liveBackdrop = null
        val uriText = prefs.getString("style_wallpaper_uri", null)
        if (!uriText.isNullOrBlank()) {
            try {
                val uri = Uri.parse(uriText)
                val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 3 }
                val bitmap = contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, options)
                }
                if (bitmap != null) {
                    val blur = prefs.getInt("style_wallpaper_blur", 0).coerceIn(0, 20)
                    val softened = softenWallpaper(bitmap, blur)
                    val photo = android.graphics.drawable.BitmapDrawable(resources, softened).apply {
                        gravity = Gravity.FILL
                    }
                    val dim = prefs.getInt("style_wallpaper_dim", 28).coerceIn(0, 80)
                    return android.graphics.drawable.LayerDrawable(arrayOf(
                        photo,
                        android.graphics.drawable.ColorDrawable(Color.argb(dim * 255 / 100, 0, 0, 0))
                    ))
                }
            } catch (_: Exception) {}
        }
        val name = prefs.getString("interface_backdrop", "Onyx Black") ?: "Onyx Black"
        val palette = giftPalettes().firstOrNull { it.name == name } ?: giftPalettes().first()
        return GiftBackdropDrawable(palette)
    }

    private fun applyBackdrop() {
        if (::rootView.isInitialized) {
            rootView.background = selectedBackdrop()
            rootView.invalidate()
        }
        val palette = giftPalettes().firstOrNull { it.name == (prefs.getString("interface_backdrop","Onyx Black") ?: "Onyx Black") } ?: giftPalettes().first()
        val barColor = if (Build.VERSION.SDK_INT >= 30) Color.TRANSPARENT else (liveBackdrop?.baseColor ?: tuneColor(palette.edge))
        window.statusBarColor = barColor
        window.navigationBarColor = barColor
    }

    private fun showInterfaceCustomization() {
        currentTab = "customization"
        updateSnowControls()
        body.removeAllViews()
        body.addView(label("КАСТОМИЗАЦИЯ · ИНТЕРФЕЙС", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        body.addView(label("Оформление", 28f, white, true).apply { setPadding(0, 0, 0, dp(8)) })
        val liveSelected = prefs.getString("live_backdrop", null)?.takeIf { VoxBackdrops.byId(it) != null }
        body.addView(label("ЖИВЫЕ ФОНЫ", 10f, accent, true).apply { setPadding(0, dp(4), 0, dp(8)) })
        VoxBackdrops.all.forEach { spec ->
            val isSelected = spec.id == liveSelected
            val tile = FrameLayout(this).apply {
                background = VoxLiveBackdrop(spec, 1f, false)
                foreground = VoxGlassDrawable(dp(20).toFloat(), if (isSelected) VoxMaterial.PEARL else VoxMaterial.MATTE, accent)
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dp(20).toFloat())
                    }
                }
                clipToOutline = true
                isClickable = true
                isFocusable = true
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(18), 0, dp(18), 0)
                    addView(label(spec.title, 15f, Color.WHITE, true))
                    addView(label(spec.subtitle, 11f, Color.argb(215, 236, 241, 245)).apply { setPadding(0, dp(3), 0, 0) })
                }, FrameLayout.LayoutParams(-1, -1))
                if (isSelected) addView(label("✓", 18f, Color.WHITE, true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply { rightMargin = dp(18) })
                setOnClickListener {
                    prefs.edit().putString("live_backdrop", spec.id).apply()
                    applyBackdrop()
                    showInterfaceCustomization()
                }
            }
            body.addView(tile, LinearLayout.LayoutParams(-1, dp(76)).apply { bottomMargin = dp(8) })
        }
        body.addView(Switch(this).apply {
            text = "Анимация фона и свечения"
            setTextColor(white)
            isChecked = prefs.getBoolean("live_backdrop_animate", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("live_backdrop_animate", checked).apply()
                applyBackdrop()
                updateComposerSweep()
            }
        }, fullLp(top = 6, bottom = 2))
        body.addView(label("В режиме экономии заряда и при отключённых системных анимациях фон остаётся статичным автоматически.", 11f, muted).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(label("Яркость живого фона", 13f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        body.addView(SeekBar(this).apply {
            max = 80
            progress = prefs.getInt("live_backdrop_intensity", 70).coerceIn(20, 100) - 20
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) { prefs.edit().putInt("live_backdrop_intensity", value + 20).apply(); applyBackdrop() }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 8))
        body.addView(dividerLine(), fullLp(top = 6, bottom = 12))
        body.addView(label("КЛАССИЧЕСКИЕ ФОНЫ", 10f, accent, true).apply { setPadding(0, dp(4), 0, dp(8)) })
        val selected = if (liveSelected != null) "" else (prefs.getString("interface_backdrop", "Onyx Black") ?: "Onyx Black")
        giftPalettes().forEach { palette ->
            val swatch = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GiftBackdropDrawable(palette, dp(16), if (palette.name == selected) Color.WHITE else Color.argb(55,255,255,255), applyGlow = false, applyTuning = false)
                setPadding(dp(14), dp(14), dp(14), dp(14))
                addView(label("✦", 19f, palette.text, true))
                addView(label(palette.name, 14f, palette.text, true).apply { setPadding(dp(10),0,0,0) }, LinearLayout.LayoutParams(0,-2,1f))
                if (palette.name == selected) addView(label("✓", 18f, palette.text, true))
                setOnClickListener {
                    prefs.edit().putString("interface_backdrop", palette.name).remove("live_backdrop").apply()
                    applyBackdrop()
                    showInterfaceCustomization()
                }
            }
            body.addView(swatch, fullLp(bottom = 7))
        }
        body.addView(dividerLine(), fullLp(top = 12, bottom = 12))
        body.addView(label("ТОНКАЯ НАСТРОЙКА ФОНА", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        fun addTuning(title: String, key: String, min: Int, max: Int, initial: Int) {
            body.addView(label(title, 13f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) })
            val seek = SeekBar(this).apply {
                this.max = max-min
                progress = (prefs.getInt(key, initial)-min).coerceIn(0,max-min)
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                thumbTintList = android.content.res.ColorStateList.valueOf(white)
                setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        if (fromUser) { prefs.edit().putInt(key,value+min).apply(); applyBackdrop() }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            body.addView(seek, fullLp(bottom = 5))
        }
        addTuning("Яркость", "backdrop_brightness", -70, 70, 0)
        addTuning("Насыщенность", "backdrop_saturation", 0, 180, 100)
        addTuning("Сила свечения", "backdrop_glow", 0, 100, 45)
        addTuning("Прозрачность узора", "backdrop_pattern_opacity", 0, 100, 24)
        body.addView(label("ТИП УЗОРА", 10f, accent, true).apply { setPadding(0, dp(12), 0, dp(6)) })
        val patterns = listOf("Круги", "Диагонали", "Сетка", "Звёзды", "Точки")
        val patternPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, patterns)
            setSelection(prefs.getInt("backdrop_pattern",0).coerceIn(0,patterns.lastIndex))
            onItemSelectedListener = object: android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putInt("backdrop_pattern",position).apply(); applyBackdrop()
                }
            }
        }
        body.addView(patternPicker, fullLp(bottom = 8))
        body.addView(label("НАПРАВЛЕНИЕ ГРАДИЕНТА", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        val gradients = listOf("Сверху вниз", "Слева направо", "Диагональ ↘", "Диагональ ↗")
        val gradientPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, gradients)
            setSelection(prefs.getInt("backdrop_gradient",0).coerceIn(0,3))
            onItemSelectedListener = object: android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putInt("backdrop_gradient",position).apply(); applyBackdrop()
                }
            }
        }
        body.addView(gradientPicker, fullLp(bottom = 8))
        body.addView(actionChip("СБРОСИТЬ НАСТРОЙКИ ФОНА") {
            prefs.edit().remove("backdrop_brightness").remove("backdrop_saturation").remove("backdrop_glow").remove("backdrop_pattern_opacity").remove("backdrop_pattern").remove("backdrop_gradient").apply()
            applyBackdrop(); showInterfaceCustomization()
        }, fullLp(top = 8))
        body.addView(dividerLine(), fullLp(top = 14, bottom = 12))
        body.addView(label("СНЕГОПАД", 10f, accent, true).apply { setPadding(0, dp(6), 0, dp(8)) })
        val snowSwitch = Switch(this).apply {
            text = "Включить снегопад"
            setTextColor(white)
            isChecked = prefs.getBoolean("snow_enabled", false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("snow_enabled", checked).apply()
                updateSnowControls()
                snowOverlay?.resetAnimation()
                setStatus(if (checked) "Снегопад включён" else "Снегопад выключен")
            }
        }
        body.addView(snowSwitch, fullLp(bottom = 8))
        fun snowSlider(title: String, key: String, min: Int, max: Int, initial: Int, suffix: String = "") {
            val valueLabel = label("", 12f, muted)
            fun updateLabel(v: Int) { valueLabel.text = "$title: $v$suffix" }
            updateLabel(prefs.getInt(key, initial).coerceIn(min, max))
            body.addView(valueLabel, fullLp(top = 7, bottom = 2))
            val seek = SeekBar(this).apply {
                this.max = max - min
                progress = (prefs.getInt(key, initial).coerceIn(min, max) - min)
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                thumbTintList = android.content.res.ColorStateList.valueOf(white)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        val v = value + min
                        updateLabel(v)
                        if (fromUser) {
                            prefs.edit().putInt(key, v).apply()
                            snowOverlay?.resetAnimation()
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            body.addView(seek, fullLp(bottom = 4))
        }
        snowSlider("Скорость падения", "snow_speed", 30, 300, 100, "%")
        snowSlider("Размер снежинок", "snow_size", 1, 8, 3, " dp")
        snowSlider("Накопление снега", "snow_accumulation_rate", 0, 100, 35, "%")
        body.addView(label("КАЧЕСТВО / КОЛИЧЕСТВО ЧАСТИЦ", 10f, accent, true).apply { setPadding(0, dp(12), 0, dp(6)) })
        val qualityOptions = listOf("Экономное · 35", "Стандартное · 75", "Высокое · 130", "Максимальное · 180")
        val qualityPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, qualityOptions)
            setSelection(prefs.getInt("snow_quality", 1).coerceIn(0, 3))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (prefs.getInt("snow_quality", 1) != position) {
                        prefs.edit().putInt("snow_quality", position).apply()
                        snowOverlay?.resetAnimation()
                    }
                }
            }
        }
        body.addView(qualityPicker, fullLp(bottom = 8))
        body.addView(label("ВИД СНЕЖИНОК", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        val snowStyles = listOf("Классические", "Кристаллы", "Звёздочки", "Мягкие хлопья")
        val snowStylePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, snowStyles)
            setSelection(prefs.getInt("snow_style", 0).coerceIn(0, 3))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (prefs.getInt("snow_style", 0) != position) {
                        prefs.edit().putInt("snow_style", position).apply()
                        snowOverlay?.invalidate()
                    }
                }
            }
        }
        body.addView(snowStylePicker, fullLp(bottom = 8))
        body.addView(label("ШРИФТ И ТЕКСТ", 10f, accent, true).apply { setPadding(0, dp(14), 0, dp(8)) })
        val fontFamilies = listOf("Системный" to "sans-serif", "Современный" to "sans-serif-medium", "Тонкий" to "sans-serif-light", "Узкий" to "sans-serif-condensed", "С засечками" to "serif", "Моноширинный" to "monospace")
        val familyPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, fontFamilies.map { it.first })
            setSelection(fontFamilies.indexOfFirst { it.second == (prefs.getString("font_family", "sans-serif") ?: "sans-serif") }.coerceAtLeast(0))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putString("font_family", fontFamilies[position].second).apply()
                    applyTypography(rootView)
                }
            }
        }
        body.addView(label("Семейство шрифта", 12f, muted).apply { setPadding(0, dp(4), 0, dp(4)) })
        body.addView(familyPicker, fullLp(bottom = 8))
        val fontStyles = listOf("Обычный", "Жирный", "Курсив", "Жирный курсив")
        val stylePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, fontStyles)
            setSelection(prefs.getInt("font_style", 0).coerceIn(0, 3))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putInt("font_style", position).apply()
                    applyTypography(rootView)
                }
            }
        }
        body.addView(label("Начертание", 12f, muted).apply { setPadding(0, dp(4), 0, dp(4)) })
        body.addView(stylePicker, fullLp(bottom = 8))
        val fontColors = listOf("Белый" to Color.rgb(240,242,243), "Ледяной" to Color.rgb(180,225,235), "Мятный" to Color.rgb(170,225,205), "Лавандовый" to Color.rgb(205,190,245), "Тёплый" to Color.rgb(245,220,190), "Серебро" to Color.rgb(185,192,200))
        val colorPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, fontColors.map { it.first })
            setSelection(prefs.getInt("font_color_index", 0).coerceIn(0, fontColors.lastIndex))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putInt("font_color_index", position).apply()
                    applyTypography(rootView)
                }
            }
        }
        body.addView(label("Цвет основного текста", 12f, muted).apply { setPadding(0, dp(4), 0, dp(4)) })
        body.addView(colorPicker, fullLp(bottom = 8))
        val fontSizeLabel = label("", 12f, muted)
        fun updateFontSize(v: Int) { fontSizeLabel.text = "Размер текста: $v%" }
        updateFontSize(prefs.getInt("font_scale", 100).coerceIn(75, 145))
        body.addView(fontSizeLabel, fullLp(top = 7, bottom = 2))
        body.addView(SeekBar(this).apply {
            max = 70
            progress = prefs.getInt("font_scale", 100).coerceIn(75,145) - 75
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(white)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val v = value + 75
                    updateFontSize(v)
                    if (fromUser) { prefs.edit().putInt("font_scale", v).apply(); applyTypography(rootView) }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }, fullLp(bottom = 8))
        body.addView(actionChip("СБРОСИТЬ ШРИФТ") {
            prefs.edit().remove("font_family").remove("font_style").remove("font_color_index").remove("font_scale").apply()
            applyTypography(rootView); showInterfaceCustomization()
        }, fullLp(top = 4, bottom = 8))
        body.addView(actionChip("← НАЗАД К НАСТРОЙКАМ") { showSettings() }, fullLp(top = 8))
        animateScreen()
    }

    private data class SnowFlake(var x: Float, var y: Float, var vx: Float, var vy: Float, var phase: Float, var radius: Float)

    private inner class SnowOverlay(context: Context) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val flakes = mutableListOf<SnowFlake>()
        private var lastFrame = 0L
        private var randomSeed = 9173
        private var contactCharge = 0f
        private var sweepX = -1f
        private var removalAnimator: android.animation.ValueAnimator? = null

        init {
            setWillNotDraw(false)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            visibility = if (prefs.getBoolean("snow_enabled", false)) View.VISIBLE else View.GONE
        }

        private fun randomUnit(): Float {
            randomSeed = (randomSeed * 1103515245 + 12345) and 0x7fffffff
            return randomSeed.toFloat() / Int.MAX_VALUE.toFloat()
        }

        fun resetAnimation() {
            flakes.clear()
            lastFrame = 0L
            contactCharge = 0f
            invalidate()
        }

        fun startSnowRemoval() {
            if (removalAnimator?.isRunning == true) return
            if (prefs.getInt("snow_accumulation", 0) <= 0) {
                setStatus("Снег ещё не накопился")
                return
            }
            if (width <= 0) return
            removalAnimator?.cancel()
            val density = resources.displayMetrics.density
            sweepX = width.toFloat() + dp(12)
            removalAnimator = android.animation.ValueAnimator.ofFloat(width.toFloat() + dp(12), -dp(70).toFloat()).apply {
                duration = 2100L
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { animation ->
                    sweepX = animation.animatedValue as Float
                    snowMachineButton?.translationX = sweepX - width + dp(68).toFloat()
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        prefs.edit().putInt("snow_accumulation", 0).apply()
                        contactCharge = 0f
                        // Keep the snowfall particles alive; only the accumulated ground layer is cleared.
                        sweepX = -1f
                        snowMachineButton?.translationX = 0f
                        invalidate()
                        setStatus("Снег убран")
                    }
                })
                start()
            }
        }

        private fun targetCount(): Int = when (prefs.getInt("snow_quality", 1).coerceIn(0,3)) {
            0 -> 35
            1 -> 75
            2 -> 130
            else -> 180
        }

        private fun createFlake(): SnowFlake {
            val w = width.coerceAtLeast(1).toFloat()
            val h = height.coerceAtLeast(1).toFloat()
            val size = prefs.getInt("snow_size", 3).coerceIn(1,8) * resources.displayMetrics.density
            return SnowFlake(randomUnit()*w, -randomUnit()*h, (randomUnit()-.5f)*22f, (18f+randomUnit()*52f)*resources.displayMetrics.density, randomUnit()*6.28f, size*(.45f+randomUnit()*.9f))
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            if (!prefs.getBoolean("snow_enabled", false) || visibility != View.VISIBLE || width <= 0 || height <= 0) return

            val now = System.nanoTime()
            val dt = if (lastFrame == 0L) 0.016f else ((now-lastFrame)/1_000_000_000f).coerceIn(0f, .05f)
            lastFrame = now
            val density = resources.displayMetrics.density
            val speed = prefs.getInt("snow_speed", 100).coerceIn(30,300) / 100f
            val count = targetCount()
            while (flakes.size < count) flakes.add(createFlake())
            while (flakes.size > count) flakes.removeAt(flakes.lastIndex)

            var level = prefs.getInt("snow_accumulation", 0).coerceIn(0,100)
            val growthRate = prefs.getInt("snow_accumulation_rate",35).coerceIn(0,100)
            val style = prefs.getInt("snow_style", 0).coerceIn(0,3)
            val alpha = if (style == 3) 125 else 220
            paint.color = Color.argb(alpha, 245, 250, 255)
            paint.style = android.graphics.Paint.Style.FILL

            flakes.forEachIndexed { index, flake ->
                flake.phase += dt * (1.2f + index%5*.18f)
                flake.x += (flake.vx + kotlin.math.sin(flake.phase)*10f) * dt * speed * density
                flake.y += flake.vy * dt * speed

                if (flake.x < -20f || flake.x > width+20f) {
                    val fresh = createFlake()
                    flake.x = fresh.x; flake.y = -fresh.radius*2
                    flake.vx = fresh.vx; flake.vy = fresh.vy; flake.phase = fresh.phase; flake.radius = fresh.radius
                } else {
                    val xRatio = (flake.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val surfaceFactor = .78f + kotlin.math.sin(xRatio * Math.PI.toFloat() * 2f) * .14f
                    val snowBase = height * (.004f + level/100f*.12f)
                    val surfaceY = height - snowBase * surfaceFactor
                    if (flake.y + flake.radius >= surfaceY) {
                        // Accumulation is driven only by actual flake-to-surface collisions.
                        if (removalAnimator?.isRunning != true && growthRate > 0 && level < 100) {
                            contactCharge += growthRate / 350f
                            if (contactCharge >= 1f) {
                                val increase = contactCharge.toInt()
                                contactCharge -= increase
                                level = (level + increase).coerceAtMost(100)
                                prefs.edit().putInt("snow_accumulation", level).apply()
                            }
                        }
                        val fresh = createFlake()
                        flake.x = fresh.x
                        flake.y = -fresh.radius * 2f
                        flake.vx = fresh.vx
                        flake.vy = fresh.vy
                        flake.phase = fresh.phase
                        flake.radius = fresh.radius
                    }
                }

                when (style) {
                    1 -> {
                        paint.strokeWidth = (flake.radius*.42f).coerceAtLeast(1f)
                        paint.strokeCap = android.graphics.Paint.Cap.ROUND
                        paint.style = android.graphics.Paint.Style.STROKE
                        canvas.save()
                        canvas.rotate(flake.phase*18f, flake.x, flake.y)
                        canvas.drawLine(flake.x-flake.radius,flake.y,flake.x+flake.radius,flake.y,paint)
                        canvas.drawLine(flake.x,flake.y-flake.radius,flake.x,flake.y+flake.radius,paint)
                        canvas.drawLine(flake.x-flake.radius*.7f,flake.y-flake.radius*.7f,flake.x+flake.radius*.7f,flake.y+flake.radius*.7f,paint)
                        canvas.drawLine(flake.x-flake.radius*.7f,flake.y+flake.radius*.7f,flake.x+flake.radius*.7f,flake.y-flake.radius*.7f,paint)
                        canvas.restore()
                        paint.style = android.graphics.Paint.Style.FILL
                    }
                    2 -> {
                        val path = android.graphics.Path()
                        for (p in 0 until 10) {
                            val radius = if (p%2==0) flake.radius*1.5f else flake.radius*.55f
                            val angle = -Math.PI/2 + p*Math.PI/5
                            val px = flake.x + kotlin.math.cos(angle).toFloat()*radius
                            val py = flake.y + kotlin.math.sin(angle).toFloat()*radius
                            if (p==0) path.moveTo(px,py) else path.lineTo(px,py)
                        }
                        path.close()
                        canvas.drawPath(path,paint)
                    }
                    else -> canvas.drawCircle(flake.x, flake.y, flake.radius*(if(style==3) 1.25f else 1f), paint)
                }
            }

            if (level > 0) {
                val base = height * (.004f + level/100f*.12f)
                val mound = android.graphics.Path()
                for (step in 0..48) {
                    val x = width * (step / 48f)
                    val ratio = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val surfaceFactor = .78f + kotlin.math.sin(ratio * Math.PI.toFloat() * 2f) * .14f
                    var remaining = 1f
                    if (sweepX >= 0f && x > sweepX) {
                        val behindTractor = x - sweepX
                        remaining = (1f - behindTractor / dp(72).toFloat()).coerceIn(0f, 1f)
                    }
                    val y = height - base * surfaceFactor * remaining
                    if (step == 0) mound.moveTo(x, y) else mound.lineTo(x, y)
                }
                mound.lineTo(width.toFloat(), height.toFloat())
                mound.lineTo(0f, height.toFloat())
                mound.close()
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = Color.argb(215,238,247,255)
                canvas.drawPath(mound,paint)

                paint.color = Color.argb(210,255,255,255)
                for (i in 0 until 24) {
                    val x = ((i*71f+now/75_000_000f) % width.coerceAtLeast(1)).toFloat()
                    val ratio = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val surfaceFactor = .78f + kotlin.math.sin(ratio * Math.PI.toFloat() * 2f) * .14f
                    var remaining = 1f
                    if (sweepX >= 0f && x > sweepX) remaining = (1f - (x-sweepX)/dp(72).toFloat()).coerceIn(0f,1f)
                    val y = height - base * surfaceFactor * remaining
                    if (remaining > .12f) canvas.drawCircle(x,y,(.7f+(i%3)*.35f)*density,paint)
                }
            }
            if (sweepX >= 0f) {
                // The tractor moves right-to-left and throws loose snow forward, to the left.
                paint.color = Color.argb(225, 245, 250, 255)
                paint.strokeWidth = (1.2f * density).coerceAtLeast(1f)
                paint.strokeCap = android.graphics.Paint.Cap.ROUND
                paint.style = android.graphics.Paint.Style.STROKE
                val snowBase = height * (.004f + level/100f*.12f)
                for (i in 0 until 22) {
                    val travel = ((i * 31f + now / 5_000_000f) % dp(125).toFloat())
                    val x = sweepX - dp(8).toFloat() - travel
                    if (x < 0f || x > width) continue
                    val ratio = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val surfaceFactor = .78f + kotlin.math.sin(ratio * Math.PI.toFloat() * 2f) * .14f
                    val y = height - snowBase * surfaceFactor - dp(3 + i % 5).toFloat()
                    val length = dp(8 + i % 7).toFloat()
                    canvas.drawLine(x, y, x - length, y - dp(1 + i % 3).toFloat(), paint)
                }
                paint.style = android.graphics.Paint.Style.FILL
            }
            postInvalidateOnAnimation()
        }
    }

    private fun dividerLine(): View = View(this).apply { setBackgroundColor(Color.argb(55,255,255,255)) }

    private fun showVoiceSettings() {
        currentTab = "voice"
        updateSnowControls()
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
                voxDialog()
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
        val dialog = voxDialog().setTitle("Новая команда")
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
        voxDialog()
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

    private fun disableFloating() {
        try {
            stopService(Intent(this, FloatingService::class.java))
            setStatus("Плавающий островок выключен")
        } catch (_: Exception) {
            setStatus("Не удалось выключить островок")
        }
    }

    private fun chooseLocalUpdate() {
        try {
            val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/vnd.android.package-archive"
            }
            startActivityForResult(picker, 911)
        } catch (_: Exception) {
            setStatus("Не удалось открыть выбор APK-файла")
        }
    }

    private fun installLocalUpdate(uri: Uri) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                pendingUpdateUri = uri
                startActivityForResult(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                    912
                )
                setStatus("Разреши установку APK для VOX и вернись сюда")
                return
            }
            backupInstalledApk()
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(install)
        } catch (_: Exception) {
            setStatus("Не удалось запустить установщик Android")
        }
    }


    private fun ensureBundledRollbackBackup() {
        // Seed the last known good signed build on the first launch after this update.
        val folder = java.io.File(filesDir, "rollback")
        val backup = java.io.File(folder, "vox_previous.apk")
        if (backup.exists() && backup.length() > 0L) return
        try {
            if (!folder.exists() && !folder.mkdirs()) return
            assets.open("rollback/vox_previous.apk").use { input ->
                backup.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            val info = packageManager.getPackageArchiveInfo(backup.absolutePath, 0)
            if (info != null) {
                val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
                prefs.edit().putLong("rollback_version_code", version)
                    .putString("rollback_version_name", info.versionName ?: "предыдущая").apply()
            }
        } catch (_: Exception) {
            try { backup.delete() } catch (_: Exception) {}
        }
    }

    private fun backupInstalledApk() {
        try {
            val source = java.io.File(applicationInfo.sourceDir)
            if (!source.exists() || source.length() <= 0L) return
            val folder = java.io.File(filesDir, "rollback")
            if (!folder.exists() && !folder.mkdirs()) return
            val target = java.io.File(folder, "vox_previous.apk")
            source.copyTo(target, overwrite = true)
            val info = packageManager.getPackageInfo(packageName, 0)
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            prefs.edit().putLong("rollback_version_code", version)
                .putString("rollback_version_name", info.versionName ?: "неизвестно").apply()
        } catch (_: Exception) {
            setStatus("Не удалось создать резервную копию текущей версии")
        }
    }

    private fun rollbackUpdate() {
        val backup = java.io.File(filesDir, "rollback/vox_previous.apk")
        if (!backup.exists() || backup.length() <= 0L) {
            voxDialog()
                .setTitle("Откат пока недоступен")
                .setMessage("VOX ещё не сохранил предыдущий APK. Резервная копия создаётся автоматически перед установкой следующего обновления.")
                .setPositiveButton("Понятно", null).show()
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            setStatus("Откат версии Android не поддерживается на этой версии системы")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                913
            )
            setStatus("Разреши установку APK для VOX и вернись сюда")
            return
        }
        try {
            voxDialog()
                .setTitle("Вернуть предыдущую версию?")
                .setMessage("Будет установлена версия ${prefs.getString("rollback_version_name", "предыдущая")}. Чаты, планы и настройки останутся на телефоне.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Продолжить") { _, _ -> installRollbackApk(backup) }
                .show()
        } catch (_: Exception) {
            setStatus("Не удалось подготовить откат")
        }
    }

    private fun installRollbackApk(backup: java.io.File) {
        var session: android.content.pm.PackageInstaller.Session? = null
        try {
            val params = android.content.pm.PackageInstaller.SessionParams(
                android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL
            )
            params.setAppPackageName(packageName)
            val installer = packageManager.packageInstaller
            val sessionId = installer.createSession(params)
            session = installer.openSession(sessionId)
            backup.inputStream().use { input ->
                session.openWrite("vox-rollback.apk", 0, backup.length()).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    session.fsync(output)
                }
            }
            val callback = Intent(this, MainActivity::class.java).setAction("com.botcore.vox.ROLLBACK_RESULT")
            val pending = android.app.PendingIntent.getActivity(
                this, 914, callback,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
            )
            session.commit(pending.intentSender)
            setStatus("Передал предыдущую версию установщику Android")
        } catch (_: Exception) {
            try { session?.abandon() } catch (_: Exception) {}
            setStatus("Не удалось запустить откат. Проверь разрешение на установку APK.")
        } finally {
            try { session?.close() } catch (_: Exception) {}
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 914 && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    prefs.edit().putString("style_wallpaper_uri", uri.toString()).remove("live_backdrop").apply()
                    applyBackdrop()
                    if (currentTab == "styles") showStyles()
                    setStatus("Обои обновлены")
                } catch (_: Exception) {
                    setStatus("Не удалось сохранить доступ к изображению")
                }
            }
            return
        }
        if (requestCode == 911 && resultCode == RESULT_OK) {
            data?.data?.let { installLocalUpdate(it) }
            return
        }
        if (requestCode == 912) {
            val uri = pendingUpdateUri
            pendingUpdateUri = null
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                uri?.let { installLocalUpdate(it) }
            } else setStatus("Разрешение на установку APK не выдано")
            return
        }
        if (requestCode == 913) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) rollbackUpdate()
            else setStatus("Разрешение на установку APK не выдано")
            return
        }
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
        voxDialog().setTitle("Добавить план").setView(box)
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

    private fun appendChatMessage(role: String, text: String, chatId: String? = null) {
        if (text.isBlank()) return
        val chat = chatId?.takeIf { it.isNotBlank() }?.let { wanted ->
            val all = loadChats()
            (0 until all.length()).mapNotNull { all.optJSONObject(it) }.firstOrNull { it.optString("id") == wanted }
        } ?: currentChat()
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
        // Reuse the current chat if it is still empty instead of piling up "Новый чат" entries.
        val current = currentChat()
        if ((current.optJSONArray("messages")?.length() ?: 0) == 0) {
            showingChatId = current.optString("id")
            showConversation()
            chatDrawer?.dismiss()
            return
        }
        val id = System.currentTimeMillis().toString()
        val all = loadChats()
        all.put(JSONObject().put("id", id).put("title", "Новый чат").put("updated", System.currentTimeMillis()).put("messages", JSONArray()))
        prefs.edit().putString("chats", all.toString()).putString("current_chat_id", id).apply()
        showingChatId = id
        showConversation()
        chatDrawer?.dismiss()
    }

    private fun deleteChat(id: String, rebuildDrawer: Boolean = true) {
        var createdFresh = false
        val all = loadChats()
        val remaining = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("id") != id) remaining.put(item)
        }

        val deletingCurrent = (prefs.getString("current_chat_id", "") ?: "") == id
        var nextId = prefs.getString("current_chat_id", "") ?: ""
        if (deletingCurrent) {
            val nextChat = (0 until remaining.length())
                .mapNotNull { remaining.optJSONObject(it) }
                .maxByOrNull { it.optLong("updated", 0L) }
            if (nextChat != null) {
                nextId = nextChat.optString("id")
            } else {
                val freshId = System.currentTimeMillis().toString()
                remaining.put(JSONObject()
                    .put("id", freshId)
                    .put("title", "Новый чат")
                    .put("updated", System.currentTimeMillis())
                    .put("messages", JSONArray()))
                nextId = freshId
                createdFresh = true
            }
        }

        prefs.edit()
            .putString("chats", remaining.toString())
            .putString("current_chat_id", nextId)
            .apply()

        if (deletingCurrent) {
            showingChatId = nextId
            showConversation()
        }
        if (rebuildDrawer || createdFresh) {
            chatDrawer?.dismiss()
            showChatDrawer()
        }
    }

    private fun openChat(id: String) {
        prefs.edit().putString("current_chat_id", id).apply()
        showingChatId = id
        currentTab = "conversation"
        updateSnowControls()
        snowOverlay?.invalidate()
        body.removeAllViews()
        val chat = currentChat()
        body.addView(label("ЧАТ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        body.addView(label(chat.optString("title", "Чат"), 22f, white, true).apply { setPadding(0, 0, 0, dp(12)) })
        val messages = chat.optJSONArray("messages") ?: JSONArray()
        body.addView(chatHistoryScroll(messages))
        body.addView(actionChip("← К ГЛАВНОМУ ЭКРАНУ") { showConversation() }, fullLp(top = 10))
        animateScreen()
    }

    private fun showChatDrawer() {
        chatDrawer?.dismiss()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = chatDrawerGlass(24)
            clipToOutline = true
            elevation = dp(18).toFloat()
            setPadding(dp(14), dp(18), dp(14), dp(12))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("Чаты", 21f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(label("×", 25f, muted).apply { setOnClickListener { closeChatDrawerAnimated() } })
        panel.addView(header)
        panel.addView(actionChip("+ Новый чат") { createNewChat() }, fullLp(top = 12, bottom = 10))
        val all = loadChats()
        val chats = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.sortedByDescending { it.optLong("updated", 0L) }
        if (chats.isEmpty()) panel.addView(label("Здесь будут храниться твои диалоги", 12f, muted))
        chats.forEach { chat ->
            val id = chat.optString("id")
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                alpha = 0f
                translationX = -dp(10).toFloat()
            }
            val chatCard = quickCard(chat.optString("title", "Новый чат"), chatPreview(chat)) {
                openChat(id)
                chatDrawer?.dismiss()
            }.apply {
                background = chatCardOutline(16)
                setPadding(dp(13), dp(12), dp(12), dp(12))
                elevation = 0f
            }
            item.addView(chatCard, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
            item.addView(label("×", 22f, muted).apply {
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(8), dp(8), dp(8))
                setOnClickListener {
                    voxDialog()
                        .setTitle("Удалить чат?")
                        .setMessage("Диалог «${chat.optString("title", "Новый чат")}» будет удалён без возможности восстановления.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            item.animate().cancel()
                            VoxMotion.collapse(item) {
                                (item.parent as? ViewGroup)?.removeView(item)
                                deleteChat(id, rebuildDrawer = false)
                            }
                        }
                        .show()
                }
            }, LinearLayout.LayoutParams(dp(38), dp(48)))
            panel.addView(item, fullLp(bottom = 3))
        }
        val scroll = ScrollView(this).apply {
            alpha = 0f
            translationX = -dp(24).toFloat()
            clipToPadding = false
            addView(panel)
        }
        chatDrawer = PopupWindow(scroll, dp(290), -1, true).apply {
            isOutsideTouchable = true
            elevation = dp(18).toFloat()
            setBackgroundDrawable(chatDrawerGlass(24))
            setOnDismissListener { chatDrawer = null }
            showAtLocation(window.decorView, Gravity.START or Gravity.TOP, dp(8), systemTopInset + dp(10))
        }
        scroll.animate().alpha(1f).translationX(0f).setDuration(280)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        for (i in 0 until panel.childCount) {
            val child = panel.getChildAt(i)
            if (child is LinearLayout && child.childCount == 2) {
                child.animate().alpha(1f).translationX(0f)
                    .setStartDelay(55L + (i * 32L)).setDuration(220)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
    }

    private fun addHistory(command: String, result: String) {
        val old = prefs.getString("history", "") ?: ""
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val line = "$time  ·  $command  ·  $result"
        prefs.edit()
            .putString("history", (line + "\n" + old).lines().take(5000).joinToString("\n"))
            .putString("last_transcript", "«$command»")
            .apply()
    }

    private fun setStatus(value: String) {
        statusText = value
        statusView?.text = value
        val activeId = prefs.getString("active_chain_id", "") ?: ""
        if (activeId.isNotBlank()) {
            val progress = currentChainProgress()
            if (progress.optString("id") == activeId && progress.optString("state") == "running" &&
                progress.optInt("activeIndex", -1) >= 0) {
                progress.put("activity", value)
                prefs.edit().putString("chain_run_progress", progress.toString()).apply()
                chainActivityView?.text = value
            }
        }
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
        stopAiProgress()
        liveBackdrop?.setPaused(true)
        liveBackdrop = null
        chainActivityAnimator?.cancel()
        chainActivityAnimator = null
        try { chatDrawer?.dismiss() } catch (_: Exception) {}
        chatDrawer = null
        generationProgressBar = null
        generationProgressLabel = null
        homePromptView = null
        speech?.cancel()
        speech?.destroy()
        isListening = false
        tts?.shutdown()
        super.onDestroy()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        val scale = prefs.getInt("font_scale", 100).coerceIn(75,145) / 100f
        textSize = size * scale
        val family = prefs.getString("font_family", "sans-serif") ?: "sans-serif"
        val chosenStyle = prefs.getInt("font_style", 0).coerceIn(0,3)
        val style = when (chosenStyle) {
            1 -> Typeface.BOLD
            2 -> Typeface.ITALIC
            3 -> Typeface.BOLD_ITALIC
            else -> if (bold) Typeface.BOLD else Typeface.NORMAL
        }
        typeface = Typeface.create(family, if (bold && chosenStyle == 0) Typeface.BOLD else style)
        val palette = intArrayOf(Color.rgb(240,242,243),Color.rgb(180,225,235),Color.rgb(170,225,205),Color.rgb(205,190,245),Color.rgb(245,220,190),Color.rgb(185,192,200))
        setTextColor(if (color == white) palette[prefs.getInt("font_color_index",0).coerceIn(0,palette.lastIndex)] else color)
        tag = Triple(size, color, bold)
        includeFontPadding = false
        if (size <= 11f && text.any { it.isLetter() } && text == text.uppercase()) letterSpacing = 0.12f
    }

    private fun applyTypography(view: View) {
        if (view is TextView) {
            val meta = view.tag as? Triple<*, *, *>
            val baseSize = meta?.first as? Float
            val originalColor = meta?.second as? Int
            val originalBold = meta?.third as? Boolean ?: false
            if (baseSize != null) view.textSize = baseSize * prefs.getInt("font_scale",100).coerceIn(75,145) / 100f
            val family = prefs.getString("font_family","sans-serif") ?: "sans-serif"
            val selectedStyle = prefs.getInt("font_style",0).coerceIn(0,3)
            val boldByDefault = selectedStyle == 1 || selectedStyle == 3
            val style = when (selectedStyle) { 1 -> Typeface.BOLD; 2 -> Typeface.ITALIC; 3 -> Typeface.BOLD_ITALIC; else -> if (originalBold) Typeface.BOLD else Typeface.NORMAL }
            view.typeface = Typeface.create(family, style)
            if (originalColor == white) {
                val palette = intArrayOf(Color.rgb(240,242,243),Color.rgb(180,225,235),Color.rgb(170,225,205),Color.rgb(205,190,245),Color.rgb(245,220,190),Color.rgb(185,192,200))
                view.setTextColor(palette[prefs.getInt("font_color_index",0).coerceIn(0,palette.lastIndex)])
            }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) applyTypography(view.getChildAt(i))
    }

    private fun chatDrawerGlass(radius: Int): android.graphics.drawable.Drawable =
        VoxGlassDrawable(dp(radius).toFloat(), VoxMaterial.DEEP, accent)

    private fun chatCardOutline(radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(Color.argb(9, 245, 248, 250))
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(38, 230, 238, 244))
    }

    private fun closeChatDrawerAnimated() {
        val popup = chatDrawer ?: return
        val content = popup.contentView
        content.animate().cancel()
        content.animate().alpha(0f).translationX(-dp(22).toFloat())
            .setDuration(190L)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction { if (popup.isShowing) popup.dismiss() }
            .start()
    }

    private fun glass(radius: Int): android.graphics.drawable.Drawable =
        VoxGlassDrawable(dp(radius).toFloat(), VoxMaterial.MATTE, accent)

    private fun selectableGlass(): android.graphics.drawable.Drawable =
        VoxGlassDrawable(dp(16).toFloat(), VoxMaterial.MATTE, accent)

    private fun voxDialog(): AlertDialog.Builder = AlertDialog.Builder(this, R.style.VoxDialog)

    private fun fullLp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
        }

    private fun weightLp() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}