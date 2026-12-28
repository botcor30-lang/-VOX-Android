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
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebSettings
import android.webkit.ValueCallback
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

private class VOXToggle(context: Context) : Switch(context) {
    init {
        val track = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.argb(190, 151, 190, 184), Color.argb(72, 220, 228, 230))
        )
        val thumb = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.rgb(239, 245, 243), Color.rgb(174, 183, 185))
        )
        trackTintList = track
        thumbTintList = thumb
        showText = false
        minHeight = (34 * resources.displayMetrics.density).toInt()
        setPadding(0, 0, 0, 0)
    }
}

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val prefs by lazy { getSharedPreferences("vox_local", Context.MODE_PRIVATE) }
    private val commandRouter by lazy {
        VoxCommandRouter(this, object : IslandHost {
            override fun setThinking(active: Boolean) { }
            override fun showIslandBanner(title: String, subtitle: String?, durationMs: Long) {
                setStatus(if (subtitle.isNullOrBlank()) title else "$title: $subtitle")
            }
            override fun scheduleIslandAlarm(triggerAtMillis: Long, label: String) {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = triggerAtMillis }
                val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, cal.get(java.util.Calendar.HOUR_OF_DAY))
                    .putExtra(AlarmClock.EXTRA_MINUTES, cal.get(java.util.Calendar.MINUTE))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
            override fun cancelPendingActions() {
                val count = VoxScheduleManager.cancelAll(this@MainActivity)
                setStatus(if (count == 0) "Запланированных команд VOX нет" else "Отменено запланированных команд VOX: $count")
            }
        })
    }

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
    private lateinit var pageHeader: LinearLayout
    private lateinit var pageTitleView: TextView
    private val nativeBackStack = ArrayList<String>()
    private var chainEditorReturnTab = "action_chains"
    private var voxWebView: WebView? = null
    private var nativeScroll: ScrollView? = null
    @Volatile private var webUiReady = false
    private val navigationLock = Any()
    @Volatile private var pendingNavigationTab: String? = null
    private var navigationDispatchPosted = false
    private var webFileCallback: ValueCallback<Array<Uri>>? = null
    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var currentTab = "home"
    private var chainWorkspaceTab = "workflows"
    private var chainLibraryCategory = "study"
    private var pendingUpdateUri: Uri? = null
    private var statusText = "Готов к работе"
    private var isListening = false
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
    private var snowSensorManager: SensorManager? = null
    private var snowAccelerometer: Sensor? = null
    private var snowSensorRegistered = false
    private var snowActivityResumed = false
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var gravityInitialized = false
    private var lastShakePeakAt = 0L
    private var snowTiltX = 0f
    private var snowTiltY = 0f
    private var voxBootInProgress = true
    private var lastSnowShakeAt = 0L
    private var generationProgressBar: ProgressBar? = null
    private var generationProgressLabel: TextView? = null
    private var aiProgressPercent: Int = -1
    private var aiProgressStage: String = ""
    private var aiProgressRunnable: Runnable? = null
    private var liquidGlassBackdropBitmap: android.graphics.Bitmap? = null
    private var liquidGlassBackdropPixels: IntArray? = null
    private var liquidGlassBackdropRootWidth = 0
    private var liquidGlassBackdropRootHeight = 0
    private var liquidGlassBackdropGeneration = 0
    private var capturingLiquidGlassBackdrop = false


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureBundledRollbackBackup()
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        run {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        window.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        // Force black again after the normal edge-to-edge setup.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        tts = TextToSpeech(this, this)
        refreshHomePrompt(force = true)
        buildUi()
        handleExternalIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 731)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExternalIntent(intent)
    }

    private fun handleExternalIntent(source: Intent?) {
        if (source == null) return
        val scheduled = source.getStringExtra("vox_scheduled_command")?.trim().orEmpty()
        if (scheduled.isNotBlank()) {
            val id = source.getIntExtra("vox_scheduled_id", -1)
            source.removeExtra("vox_scheduled_command")
            source.removeExtra("vox_scheduled_id")
            window.decorView.post {
                execute(scheduled)
                VoxScheduleManager.complete(this, id)
            }
        }
        if (source.getBooleanExtra("vox_listen_now", false)) {
            source.removeExtra("vox_listen_now")
            window.decorView.postDelayed({ startListening() }, 350)
        }
        handleInstallerResult(source)
    }

    private fun handleInstallerResult(source: Intent?) {
        if (source?.action != "com.botcore.vox.ROLLBACK_RESULT") return
        val status = source.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,
            android.content.pm.PackageInstaller.STATUS_FAILURE)
        val message = source.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        setStatus(if (status == android.content.pm.PackageInstaller.STATUS_SUCCESS)
            "Предыдущая версия VOX установлена"
        else "Откат не выполнен" + if (message.isBlank()) "" else ": $message")
    }

    override fun onPause() {
        snowActivityResumed = false
        syncSnowShakeSensor()
        super.onPause()
    }

    private fun syncSnowShakeSensor() {
        val shouldListen = snowActivityResumed &&
            prefs.getBoolean("snow_enabled", false) &&
            currentTab == "conversation" &&
            snowOverlay?.visibility == View.VISIBLE
        if (shouldListen && !snowSensorRegistered) {
            val manager = (getSystemService(Context.SENSOR_SERVICE) as? SensorManager) ?: return
            val sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            snowSensorManager = manager
            snowAccelerometer = sensor
            snowSensorRegistered = manager.registerListener(snowShakeListener, sensor, SensorManager.SENSOR_DELAY_GAME)
        } else if (!shouldListen && snowSensorRegistered) {
            snowSensorManager?.unregisterListener(snowShakeListener)
            snowSensorRegistered = false
            gravityX = 0f; gravityY = 0f; gravityZ = 0f
            gravityInitialized = false
            snowTiltX = 0f; snowTiltY = 0f
            snowOverlay?.setDeviceMotion(0f, 0f)
            lastShakePeakAt = 0L
        }
    }

    private val snowShakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!prefs.getBoolean("snow_enabled", false) || currentTab != "conversation") return
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            if (!gravityInitialized) {
                gravityX = x; gravityY = y; gravityZ = z
                gravityInitialized = true
                return
            }
            val alpha = 0.82f
            gravityX = alpha * gravityX + (1f - alpha) * x
            gravityY = alpha * gravityY + (1f - alpha) * y
            gravityZ = alpha * gravityZ + (1f - alpha) * z
            val ax = x - gravityX
            val ay = y - gravityY
            val az = z - gravityZ
            // Convert the accelerometer's natural-device axes into current screen axes,
            // so turning the phone to landscape or upside down also turns the snow flow.
            val screenGravity = when (windowManager.defaultDisplay.rotation) {
                android.view.Surface.ROTATION_90 -> Pair(gravityY, -gravityX)
                android.view.Surface.ROTATION_180 -> Pair(-gravityX, -gravityY)
                android.view.Surface.ROTATION_270 -> Pair(-gravityY, gravityX)
                else -> Pair(gravityX, gravityY)
            }
            snowTiltX = (screenGravity.first / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
            snowTiltY = (screenGravity.second / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
            snowOverlay?.setDeviceMotion(snowTiltX, snowTiltY, ax, ay)
            val magnitude = kotlin.math.sqrt(ax * ax + ay * ay + az * az)
            val now = android.os.SystemClock.elapsedRealtime()
            // One clear acceleration peak is enough; cooldown filters duplicate callbacks.
            if (magnitude >= 12.5f && now - lastSnowShakeAt >= 900L) {
                lastSnowShakeAt = now
                lastShakePeakAt = 0L
                // Shake only the settled snow bank off the panel; falling flakes continue.
                snowOverlay?.scatterAccumulatedSnow(ax, ay)
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun updateSnowControls() {
        val enabled = prefs.getBoolean("snow_enabled", false)
        snowOverlay?.visibility = if (enabled) View.VISIBLE else View.GONE
        snowMachineButton?.visibility = if (enabled && currentTab == "conversation") View.VISIBLE else View.GONE
        syncSnowShakeSensor()
        snowOverlay?.invalidate()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.ColorDrawable(Color.BLACK)
            setPadding(0, 0, 0, 0)
        }
        rootView = root
        // Draw the selected wallpaper behind both Android system bars while
        // keeping app content inside their safe area.
        root.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            val topInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                ).top
            } else insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val bottomInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars()
                ).bottom
            } else insets.systemWindowInsetBottom
            view.setPadding(0, topInset, 0, bottomInset)
            insets
        }
        val frame = FrameLayout(this)
        val web = WebView(this)
        voxWebView = web
        web.setBackgroundColor(Color.TRANSPARENT)
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        web.addJavascriptInterface(VoxJsBridge(), "VOX")
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // A reload starts a fresh initialization cycle. Do not let stale
                // touch/bridge events reach the previous page state.
                webUiReady = false
            }
            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                // Keep the chats hamburger on the conversation screen only.
                // Page commits can happen after native navigation, so never force it
                // visible without checking the currently selected native tab.
                val nativeScreen = currentTab != "conversation" && currentTab != "home"
                view?.evaluateJavascript(
                    "(function(){var b=document.getElementById('burger');var active=$nativeScreen;if(b){b.style.setProperty('display',active?'none':'flex','important');b.style.setProperty('visibility',active?'hidden':'visible','important');b.style.setProperty('pointer-events',active?'none':'auto','important');b.setAttribute('aria-hidden',active?'true':'false');if(active)b.setAttribute('aria-expanded','false');b.style.setProperty('z-index','10001','important')}if(typeof window.voxSetNativeScreen==='function')window.voxSetNativeScreen(active)})()",
                    null
                )
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // onPageFinished only means navigation completed. The page's
                // integration script must explicitly confirm readiness via ready().
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                webFileCallback?.onReceiveValue(null)
                webFileCallback = filePathCallback
                val accept = fileChooserParams?.acceptTypes?.joinToString(" ").orEmpty()
                val mime = if (accept.contains("image", true)) "image/*" else "*/*"
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                }
                return try {
                    startActivityForResult(Intent.createChooser(intent, "Выбрать файл"), 735)
                    true
                } catch (_: Exception) {
                    webFileCallback?.onReceiveValue(null)
                    webFileCallback = null
                    false
                }
            }
        }
        // A WebView can receive touches while its HTML is still being parsed.
        // Consume them until vox_panel_bridge.js calls VOX.ready().
        web.setOnTouchListener { _, _ -> !webUiReady }
        frame.addView(web, FrameLayout.LayoutParams(-1, -1))

        val pageScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(dp(16), dp(12), dp(16), dp(22))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            clipToOutline = false
            elevation = 0f
            visibility = View.GONE
        }
        // Internal screens use the available workspace directly. No redundant
        // back-arrow/title bar is inserted above every tab.
        pageHeader = LinearLayout(this)
        pageTitleView = label("", 18f, white, true)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        pageScroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        nativeScroll = pageScroll
        pageScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            invalidateLiquidGlassBackdrop()
        }
        frame.addView(pageScroll, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
            topMargin = dp(12)
            bottomMargin = 0
            gravity = Gravity.TOP
        })
        frame.addView(pageHeader, FrameLayout.LayoutParams(-1, dp(60), Gravity.TOP).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
            topMargin = dp(8)
        })

        snowOverlay = SnowOverlay(this).apply {
            isClickable = false
            isFocusable = false
            visibility = if (prefs.getBoolean("snow_enabled", false)) View.VISIBLE else View.GONE
        }
        frame.addView(snowOverlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        applyBackdrop()
        root.isFocusableInTouchMode = true
        root.requestFocus()
        web.loadUrl("file:///android_asset/vox_panel.html")
    }

    private fun showNativeContent() {
        // Keep the WebView alive as the wallpaper/navigation layer. Only the
        // conversation feed and composer are hidden while the native page is open.
        if (webUiReady) voxWebView?.evaluateJavascript("voxSetNativeScreen(true);voxSetChatButtonVisible(false)", null)
        (nativeScroll?.parent as? FrameLayout)?.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        voxWebView?.visibility = View.VISIBLE
        nativeScroll?.let { scroll ->
            val frame = scroll.parent as? FrameLayout
            val availableHeight = frame?.height?.takeIf { it > 0 }
                ?: (resources.displayMetrics.heightPixels - dp(24))
            val lp = scroll.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                // Fill the workspace without reserving space for the removed back header.
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                lp.leftMargin = dp(12)
                lp.rightMargin = dp(12)
                lp.topMargin = dp(12)
                lp.bottomMargin = dp(210) // Keep the complete WebView dock, including the upper 'Ещё' tray, above this overlay
                lp.gravity = Gravity.TOP
                scroll.layoutParams = lp
            }
            scroll.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            scroll.elevation = 0f
            scroll.visibility = View.VISIBLE
            scroll.bringToFront()
        }
    }

    private fun nativePageTitle(tab: String): String = when (tab) {
        "options" -> "Опции"
        "action_chains" -> "Цепи · Сценарии"
        "chain_library_study" -> "Цепи · Библиотека · Учёба"
        "chain_library_games" -> "Цепи · Библиотека · Игры"
        "chain_library_work" -> "Цепи · Библиотека · Работа"
        "chain_library_phone" -> "Цепи · Библиотека · Телефон"
        "chain_integrations" -> "Цепи · Интеграции"
        "chain_assistant" -> "Цепи · AI-центр"
        "chain_sections" -> "Разделы цепей"
        "chain_editor" -> "Редактор цепи"
        "chain_window_styles" -> "Оформление окна цепей"
        "create_workspace" -> "Создать"
        "settings" -> "Настройки VOX"
        "profile" -> "Профиль"
        "voice" -> "Голос и озвучка"
        "history" -> "История"
        "history_search" -> "Поиск по истории"
        "local_models" -> "Локальные модели"
        "styles" -> "Оформление"
        "button_styles" -> "Настройка кнопок"
        "customization" -> "Настройки интерфейса"
        "ai_personality" -> "Характер VOX"
        "commands" -> "Команды"
        "plans" -> "Планы"
        "smart_planner" -> "Умно"
        else -> "VOX"
    }

    private fun runIfWebUiReady(action: () -> Unit) {
        // Check before posting as well as on the UI thread: events queued while
        // the page is loading must not become valid merely because ready() ran.
        if (!webUiReady || isFinishing || isDestroyed) return
        runOnUiThread {
            if (webUiReady && !isFinishing && !isDestroyed) action()
        }
    }

    private fun queueNativeNavigation(tab: String) {
        if (!webUiReady || isFinishing || isDestroyed) return
        synchronized(navigationLock) {
            pendingNavigationTab = tab
            if (navigationDispatchPosted) return
            navigationDispatchPosted = true
        }
        runOnUiThread {
            val target = synchronized(navigationLock) {
                val value = pendingNavigationTab
                pendingNavigationTab = null
                navigationDispatchPosted = false
                value
            }
            if (target == null || !webUiReady || isFinishing || isDestroyed || currentTab == target) return@runOnUiThread
            nativeBackStack.clear()
            when (target) {
                "conversation" -> showConversation()
                "commands" -> showCommands()
                "plans" -> showPlans()
                "smart_planner" -> showSmartPlanner()
            }
        }
    }

    private fun pushCurrentNativeScreen() {
        if (nativeBackStack.lastOrNull() != currentTab) nativeBackStack.add(currentTab)
    }

    private fun chainNativeTab(): String = when (chainWorkspaceTab) {
        "library" -> "chain_library_" + chainLibraryCategory
        "integrations" -> "chain_integrations"
        "assistant" -> "chain_assistant"
        else -> "action_chains"
    }

    private fun openNativeScreen(tab: String) {
        // Ignore navigation events until the WebView bridge confirms that the
        // complete page and its native integration layer are initialized.
        if (!webUiReady || isFinishing || isDestroyed) return
        // JS bridge events can arrive more than once during a fast touch sequence.
        // Once the requested native page is already visible, do not rebuild its
        // complete view tree or restart its entrance animation on duplicate events.
        if (tab.isBlank() || isFinishing || isDestroyed) return
        if (currentTab == tab && nativeScroll?.visibility == View.VISIBLE) return
        if (currentTab != tab) pushCurrentNativeScreen()
        when (tab) {
            "options" -> showOptionsScreen()
            "action_chains" -> { chainWorkspaceTab = "workflows"; showActionChains() }
            "create_workspace" -> showCreateWorkspace()
            "local_models" -> showLocalModels()
            else -> showConversation()
        }
    }

    private fun openOptionsChild(action: () -> Unit) {
        pushCurrentNativeScreen()
        action()
    }

    private fun showNativeTab(tab: String) {
        when (tab) {
            "conversation" -> showConversation()
            "commands" -> showCommands()
            "plans" -> showPlans()
            "smart_planner" -> showSmartPlanner()
            "options" -> showOptionsScreen()
            "action_chains" -> { chainWorkspaceTab = "workflows"; showActionChains() }
            "chain_library_study", "chain_library_games", "chain_library_work", "chain_library_phone" -> {
                chainLibraryCategory = tab.removePrefix("chain_library_")
                chainWorkspaceTab = "library"
                showActionChains()
            }
            "chain_integrations" -> { chainWorkspaceTab = "integrations"; showActionChains() }
            "chain_assistant" -> { chainWorkspaceTab = "assistant"; showActionChains() }
            "chain_sections" -> showChainSectionsScreen()
            "chain_editor" -> showActionChains()
            "chain_window_styles" -> showChainWindowCustomization()
            "create_workspace" -> showCreateWorkspace()
            "settings" -> showSettings()
            "profile" -> showLocalProfile()
            "voice" -> showVoiceSettings()
            "history" -> showHistory()
            "history_search" -> showHistorySearch()
            "local_models" -> showLocalModels()
            "styles" -> showStyles()
            "button_styles" -> showButtonCustomization()
            "customization" -> showInterfaceCustomization()
            "ai_personality" -> showAiPersonalitySettings()
            else -> showConversation()
        }
    }

    private fun handleNativeBack() {
        hideKeyboard()
        while (nativeBackStack.isNotEmpty()) {
            val previous = nativeBackStack.removeAt(nativeBackStack.lastIndex)
            if (previous != currentTab) {
                showNativeTab(previous)
                return
            }
        }
        showConversation()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (nativeScroll?.visibility == View.VISIBLE ||
            (currentTab == "conversation" && nativeBackStack.isNotEmpty())) {
            handleNativeBack()
            return
        }
        super.onBackPressed()
    }

    private fun syncCurrentChatToWeb() {
        if (!webUiReady) return
        val messages = currentChat().optJSONArray("messages") ?: JSONArray()
        voxWebView?.evaluateJavascript("voxLoadMessages(${JSONObject.quote(messages.toString())})", null)
    }

    private fun webAppendMessage(role: String, text: String) {
        if (!webUiReady || text.isBlank()) return
        voxWebView?.evaluateJavascript(
            "voxAppendMessage(${JSONObject.quote(role)},${JSONObject.quote(text)})", null
        )
    }

    private fun showOptionsScreen() {
        currentTab = "options"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("ПЕРСОНАЛЬНОЕ ПРОСТРАНСТВО", 10f, accent, true).apply {
            setPadding(0, dp(4), 0, dp(7))
        })
        body.addView(label("Опции VOX", 29f, white, true).apply {
            setPadding(0, 0, 0, dp(5))
        })
        body.addView(label("Управление приложением, голосом и локальными данными.", 12f, muted).apply {
            setPadding(0, 0, 0, dp(17))
        })
        val entries = listOf(
            Triple("Настройки VOX", "Общие параметры и поведение помощника", "⚙"),
            Triple("Голос и озвучка", "Голосовой ввод и системный синтез речи", "♫"),
            Triple("Поиск по истории", "Поиск по сохранённым диалогам", "⌕"),
            Triple("Библиотека ИИ", "Загрузка и управление локальными нейросетями", "◈"),
            Triple("Настройки интерфейса", "Фон и параметры отображения", "▧")
        )
        val actions = listOf<() -> Unit>(
            { showSettings() }, { showVoiceSettings() }, { showHistorySearch() },
            { showLocalModels() }, { showInterfaceCustomization() }
        )
        entries.forEachIndexed { index, item ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(15), dp(14), dp(13), dp(14))
                background = nativeGlass(19)
                elevation = dp(2).toFloat()
                addView(label(item.third, 21f, accent, true).apply {
                    gravity = Gravity.CENTER
                    background = nativeGlass(21)
                }, LinearLayout.LayoutParams(dp(42), dp(42)))
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(5), 0)
                    addView(label(item.first, 15f, white, true))
                    addView(label(item.second, 10.5f, muted).apply { setPadding(0, dp(4), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("›", 24f, muted, true))
                isClickable = true
                isFocusable = true
                setOnClickListener { openOptionsChild { actions[index]() } }
                setOnTouchListener { view, event ->
                    if (event.action == android.view.MotionEvent.ACTION_DOWN) view.alpha = 0.78f
                    if (event.action == android.view.MotionEvent.ACTION_UP || event.action == android.view.MotionEvent.ACTION_CANCEL) view.alpha = 1f
                    false
                }
            }
            body.addView(tile, fullLp(bottom = 9))
        }
        animateScreen()
    }

    private fun loadChatTrash(): JSONArray = try {
        JSONArray(prefs.getString("chat_trash", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun chatListJson(trash: Boolean = false): String {
        val source = if (trash) loadChatTrash() else loadChats()
        val items = (0 until source.length()).mapNotNull { source.optJSONObject(it) }
            .sortedByDescending { it.optLong("updated", 0L) }
        return JSONArray().apply {
            items.forEach { item ->
                put(JSONObject().put("id", item.optString("id"))
                    .put("title", item.optString("title", "Новый чат"))
                    .put("updated", item.optLong("updated", 0L)))
            }
        }.toString()
    }

    private fun softDeleteChat(id: String) {
        val all = loadChats()
        val trash = loadChatTrash()
        val kept = JSONArray()
        var removed: JSONObject? = null
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("id") == id) removed = item else kept.put(item)
        }
        removed?.let { trash.put(it) }
        if (removed == null) return
        val currentId = prefs.getString("current_chat_id", "") ?: ""
        var nextId = currentId
        if (currentId == id) {
            val next = (0 until kept.length()).mapNotNull { kept.optJSONObject(it) }
                .maxByOrNull { it.optLong("updated", 0L) }
            if (next != null) nextId = next.optString("id") else {
                val fresh = JSONObject().put("id", System.currentTimeMillis().toString())
                    .put("title", "Новый чат").put("updated", System.currentTimeMillis())
                    .put("messages", JSONArray())
                kept.put(fresh)
                nextId = fresh.optString("id")
            }
        }
        prefs.edit().putString("chats", kept.toString()).putString("chat_trash", trash.toString())
            .putString("current_chat_id", nextId).apply()
        if (currentId == id) syncCurrentChatToWeb()
    }

    private fun restoreChatFromTrash(id: String) {
        val trash = loadChatTrash()
        val keptTrash = JSONArray()
        val all = loadChats()
        for (i in 0 until trash.length()) {
            val item = trash.optJSONObject(i) ?: continue
            if (item.optString("id") == id) all.put(item) else keptTrash.put(item)
        }
        prefs.edit().putString("chats", all.toString()).putString("chat_trash", keptTrash.toString()).apply()
    }

    private inner class VoxJsBridge {
        @JavascriptInterface fun ready() {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                webUiReady = true
                voxWebView?.evaluateJavascript(
                    "voxSetNativeScreen(" + (currentTab != "conversation" && currentTab != "home") +
                        ");voxSetChatButtonVisible(" + (currentTab == "conversation") + ")", null
                )
                syncCurrentChatToWeb()
                voxWebView?.evaluateJavascript("refreshChats()", null)
            }
        }
        @JavascriptInterface fun navigate(key: String) {
            val target = when (key) {
                "chat" -> "conversation"
                "cmd" -> "commands"
                "plan" -> "plans"
                "smart" -> "smart_planner"
                else -> return
            }
            // Coalesce rapid taps while the UI thread is busy. The last selected
            // destination wins instead of queuing dozens of screen rebuilds.
            queueNativeNavigation(target)
        }
        @JavascriptInterface fun quickReply(value: String): String =
            VoxQuickReplies.reply(value).orEmpty()

        @JavascriptInterface fun submitQuickReply(value: String, answer: String) {
            runIfWebUiReady {
                if (value.isBlank() || answer.isBlank()) return@runIfWebUiReady
                appendChatMessage("user", value)
                appendChatMessage("assistant", answer)
                addHistory(value, answer)
                setStatus(answer)
                speak(answer)
                if (currentTab == "conversation") showConversation()
            }
        }

        @JavascriptInterface fun submitCommand(value: String) {
            runIfWebUiReady { if (value.isNotBlank()) execute(value) }
        }
        @JavascriptInterface fun startVoice() {
            runIfWebUiReady { if (isListening) stopListening() else startListening() }
        }
        @JavascriptInterface fun showModels() { runIfWebUiReady { openNativeScreen("local_models") } }
        @JavascriptInterface fun showChains() { runIfWebUiReady { openNativeScreen("action_chains") } }
        @JavascriptInterface fun createCommand() { runIfWebUiReady { openNativeScreen("create_workspace") } }
        @JavascriptInterface fun showOptions() { runIfWebUiReady { openNativeScreen("options") } }
        @JavascriptInterface fun openChats() {
            runIfWebUiReady {
                voxWebView?.evaluateJavascript("refreshChats()", null)
                showChatDrawer()
            }
        }
        @JavascriptInterface fun getChats(): String = chatListJson(false)
        @JavascriptInterface fun getTrash(): String = chatListJson(true)
        @JavascriptInterface fun getMessages(): String = currentChat().optJSONArray("messages")?.toString() ?: "[]"
        @JavascriptInterface fun openChat(id: String) {
            runIfWebUiReady {
                val all = loadChats()
                val exists = (0 until all.length()).any { all.optJSONObject(it)?.optString("id") == id }
                if (exists) {
                    prefs.edit().putString("current_chat_id", id).apply()
                    showingChatId = id
                    currentTab = "conversation"
                    nativeScroll?.visibility = View.GONE
                    syncCurrentChatToWeb()
                }
            }
        }
        @JavascriptInterface fun newChat() {
            runIfWebUiReady {
                createNewChat()
                nativeScroll?.visibility = View.GONE
                voxWebView?.evaluateJavascript("refreshChats()", null)
            }
        }
        @JavascriptInterface fun trashChat(id: String) { runIfWebUiReady { softDeleteChat(id); voxWebView?.evaluateJavascript("refreshChats()", null) } }
        @JavascriptInterface fun restoreChat(id: String) { runIfWebUiReady { restoreChatFromTrash(id); voxWebView?.evaluateJavascript("refreshChats()", null) } }
        @JavascriptInterface fun emptyTrash() { runIfWebUiReady { prefs.edit().putString("chat_trash", "[]").apply(); voxWebView?.evaluateJavascript("refreshChats()", null) } }
        @JavascriptInterface fun attachFile(name: String, type: String, size: Double, content: String) {
            runIfWebUiReady {
                val safeName = name.take(160)
                if (content.isNotBlank()) {
                    execute("Проанализируй прикреплённый файл $safeName:\\n${content.take(20000)}")
                } else {
                    appendChatMessage("user", "Прикреплён файл: $safeName (${type.ifBlank { "неизвестный тип" }}, ${size.toLong().coerceAtLeast(0)} байт)")
                    setStatus("Файл прикреплён. Текстовые файлы можно передать VOX для анализа.")
                }
            }
        }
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
        snowActivityResumed = true
        syncSnowShakeSensor()
        refreshHomePrompt()
        scheduleHourlyPromptRefresh()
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
        if (voxWebView != null) {
            pageHeader.visibility = View.GONE
            nativeScroll?.visibility = View.GONE
            (nativeScroll?.parent as? FrameLayout)?.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            voxWebView?.visibility = View.VISIBLE
            val lp = nativeScroll?.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) { lp.topMargin = dp(64); lp.bottomMargin = dp(158); nativeScroll?.layoutParams = lp }
            if (webUiReady) voxWebView?.evaluateJavascript("voxSetNativeScreen(false);voxSetChatButtonVisible(true)", null)
            syncCurrentChatToWeb()
            return
        }
        body.removeAllViews()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(12))
        }
        // Compact hamburger control, matching the approved side-drawer reference.
        top.addView(TextView(this).apply {
            text = "☰"
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(white)
            background = glassCircle(18, 44)
            contentDescription = "Открыть чаты"
            setOnClickListener { showChatDrawer() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            leftMargin = dp(12)
            rightMargin = dp(8)
        })
        val topSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        top.addView(topSpacer)
        body.addView(top, fullLp(bottom = 8))

        val prompt = label(prefs.getString("home_prompt", "Какие планы?") ?: "Какие планы?", 25f, white, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(dp(12), dp(110), dp(12), dp(110))
            alpha = 1f
        }
        homePromptView = prompt
        body.addView(prompt, fullLp(top = 8, bottom = 8))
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
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = aiProgressPercent
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(48, 52, 54))
            }
            generationProgressBar = bar
            progressBlock.addView(bar, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })
            progressBlock.addView(label(aiProgressStage, 10f, muted).apply { setPadding(0, dp(5), 0, 0) })
            body.addView(progressBlock, fullLp(bottom = 10))
        }
        val recent = currentChat().optJSONArray("messages") ?: JSONArray()
        body.addView(chatHistoryScroll(recent))
        animateScreen()
    }

    private fun showPlans() {
        currentTab = "plans"
        updateSnowControls()
        showNativeContent()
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
        showNativeContent()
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

    private fun chainWorkspaceTabButton(title: String, key: String): TextView {
        val category = key.removePrefix("library_")
        val targetTab = when {
            key.startsWith("library_") -> "chain_library_" + category
            key == "library" -> "chain_library_" + chainLibraryCategory
            key == "integrations" -> "chain_integrations"
            key == "assistant" -> "chain_assistant"
            else -> "action_chains"
        }
        val selected = currentTab == targetTab
        return label(title, 10.5f, if (selected) Color.rgb(7, 18, 14) else muted, true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = dp(44)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            background = chainSurfaceDrawable(16)
            if (selected) setTextColor(chainAccent()) else setTextColor(muted)
            setOnClickListener {
                if (key.startsWith("library_")) {
                    chainLibraryCategory = category
                    chainWorkspaceTab = "library"
                } else chainWorkspaceTab = key
                val destination = chainNativeTab()
                if (destination != currentTab) {
                    pushCurrentNativeScreen()
                    showActionChains()
                }
            }
        }
    }

    private fun showChainWorkspacePopup() {
        pushCurrentNativeScreen()
        showChainSectionsScreen()
    }

    private fun showChainSectionsScreen() {
        currentTab = "chain_sections"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("ЦЕПИ · РАБОЧЕЕ ПРОСТРАНСТВО", 10f, accent, true).apply {
            setPadding(0, dp(4), 0, dp(7))
        })
        body.addView(label("Разделы цепей", 28f, white, true).apply {
            setPadding(0, 0, 0, dp(6))
        })
        body.addView(label("Выбери инструмент. Каждый раздел откроется на отдельной странице.", 12f, muted).apply {
            setPadding(0, 0, 0, dp(16))
        })
        val sections = listOf(
            Triple("Сценарии", "Создание, редактирование и запуск цепочек", "workflows"),
            Triple("Библиотека", "Готовые цепочки для учёбы, игр, работы и телефона", "library"),
            Triple("Интеграции", "Приложения и системные действия Android", "integrations"),
            Triple("AI-центр", "Запросы к общему движку VOX", "assistant")
        )
        sections.forEach { section ->
            body.addView(card().apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = nativeGlass(19)
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(section.first, 16f, white, true))
                    addView(label(section.second, 11f, muted).apply { setPadding(0, dp(5), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("›", 25f, muted, true))
                setOnClickListener {
                    chainWorkspaceTab = section.third
                    if (section.third == "library") chainLibraryCategory = "study"
                    pushCurrentNativeScreen()
                    showActionChains()
                }
                isClickable = true
                isFocusable = true
            }, fullLp(bottom = 10))
        }
        animateScreen()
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
        if (nativeScroll?.visibility == View.VISIBLE) return nativeGlass(radius)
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

    private fun chainActionChip(text: String, action: () -> Unit) = label(text, 10.5f, white, true).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        minHeight = dp(44)
        background = chainSurfaceDrawable(16)
        elevation = 0f
        setPadding(dp(8), dp(9), dp(8), dp(9))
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
        showNativeContent()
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
        animateScreen()
    }


    private data class ChainLibraryTemplate(val category: String, val title: String, val description: String, val steps: List<String>)

    private fun chainLibraryTemplates(): List<ChainLibraryTemplate> = listOf(
        ChainLibraryTemplate("study", "Фокус на учёбе", "Тихий режим, таймер и учебные материалы", listOf("открой календарь", "таймер: 25 минут")),
        ChainLibraryTemplate("study", "Перерыв", "Таймер короткого отдыха", listOf("таймер: 15 минут")),
        ChainLibraryTemplate("study", "Подготовка к контрольной", "Открывает планы и помогает начать подготовку", listOf("проверка планов", "открой заметки")),
        ChainLibraryTemplate("games", "Игровой запуск", "Открывает выбранную игру или игровой лаунчер", listOf("открой игры")),
        ChainLibraryTemplate("games", "Игровой звук", "Переход к настройкам звука перед игрой", listOf("открой настройки звука")),
        ChainLibraryTemplate("games", "После игры", "Возвращает к обычным задачам", listOf("открой календарь")),
        ChainLibraryTemplate("work", "Начать работу", "Открывает рабочие инструменты и планы", listOf("проверка планов", "открой календарь")),
        ChainLibraryTemplate("work", "Рабочий перерыв", "Короткая пауза между задачами", listOf("таймер: 10 минут")),
        ChainLibraryTemplate("work", "Завершить работу", "Проверяет оставшиеся задачи", listOf("проверка планов")),
        ChainLibraryTemplate("phone", "Подключения", "Открывает настройки Bluetooth", listOf("открой Bluetooth")),
        ChainLibraryTemplate("phone", "Экран и яркость", "Открывает настройки экрана", listOf("открой настройки экрана")),
        ChainLibraryTemplate("phone", "Звук телефона", "Открывает системные настройки звука", listOf("открой настройки звука"))
    )

    private fun chainCategoryTitle(category: String): String = when (category) {
        "study" -> "Учёба"
        "games" -> "Игры"
        "work" -> "Работа"
        "phone" -> "Управление телефоном"
        else -> "Мои цепочки"
    }

    private fun addLibraryTemplate(template: ChainLibraryTemplate) {
        val all = loadActionChains()
        val exists = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.any {
            it.optString("template_key") == template.category + ":" + template.title
        }
        if (exists) {
            Toast.makeText(this, "Эта цепочка уже добавлена", Toast.LENGTH_SHORT).show()
            return
        }
        val now = System.currentTimeMillis()
        all.put(JSONObject()
            .put("id", now.toString())
            .put("title", template.title)
            .put("category", template.category)
            .put("template_key", template.category + ":" + template.title)
            .put("steps", JSONArray(template.steps))
            .put("created", now)
            .put("updated", now))
        saveActionChains(all)
        Toast.makeText(this, "Добавлено в профиль «" + chainCategoryTitle(template.category) + "»", Toast.LENGTH_SHORT).show()
        chainWorkspaceTab = "workflows"
        showActionChains()
    }

    private fun activateChainProfile(category: String) {
        val chains = (0 until loadActionChains().length()).mapNotNull { loadActionChains().optJSONObject(it) }
            .filter { it.optString("category", "custom") == category }
        val commands = chains.flatMap { chain ->
            val steps = chain.optJSONArray("steps") ?: JSONArray()
            (0 until steps.length()).map { steps.optString(it).trim() }.filter { it.isNotBlank() }
        }
        if (commands.isEmpty()) {
            val message = "В профиле «" + chainCategoryTitle(category) + "» пока нет цепочек. Добавь их из библиотеки."
            setStatus(message)
            speak(message)
            appendChatMessage("assistant", message)
            if (currentTab == "conversation") showConversation()
            return
        }
        if (activeChainRunToken != null) {
            setStatus("Другая цепочка уже выполняется. Дождись её завершения.")
            speak("Сначала нужно завершить текущую цепочку")
            return
        }
        val token = System.currentTimeMillis().toString()
        val title = "Профиль · " + chainCategoryTitle(category)
        activeChainRunToken = token
        activeChainCommands = commands
        activeChainIndex = 0
        chainWaitingForAi = false
        prefs.edit().putString("active_chain_id", "profile_" + category).apply()
        saveChainProgress("profile_" + category, title, commands, 0, "running", activeIndex = 0)
        setStatus("Активирую профиль «" + chainCategoryTitle(category) + "»")
        speak("Активирую профиль " + chainCategoryTitle(category))
        runActionChainStep(commands, 0, token)
    }

    private fun showChainLibrary() {
        body.addView(label("БИБЛИОТЕКА ЦЕПОЧЕК", 9f, chainAccent(), true).apply { setPadding(0, 0, 0, dp(8)) })
        body.addView(label("Готовые наборы действий. Добавь нужные цепочки в профиль, затем активируй весь профиль одним словом.", 11f, muted).apply { setPadding(0, 0, 0, dp(12)) })
        val categories = listOf("study", "games", "work", "phone")
        val categoryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        categories.forEach { key ->
            categoryRow.addView(chainWorkspaceTabButton(chainCategoryTitle(key), "library_" + key),
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (key != categories.first()) leftMargin = dp(3); if (key != categories.last()) rightMargin = dp(3) })
        }
        body.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryRow)
        }, fullLp(bottom = 12))
        val selected = chainLibraryCategory
        val count = (0 until loadActionChains().length()).mapNotNull { loadActionChains().optJSONObject(it) }
            .count { it.optString("category") == selected }
        body.addView(label("ПРОФИЛЬ «" + chainCategoryTitle(selected).uppercase(Locale("ru")) + "» · ДОБАВЛЕНО: " + count, 9f, chainAccent(), true).apply {
            setPadding(0, 0, 0, dp(9))
        })
        chainLibraryTemplates().filter { it.category == selected }.forEach { template ->
            val alreadyAdded = (0 until loadActionChains().length()).mapNotNull { loadActionChains().optJSONObject(it) }
                .any { it.optString("template_key") == template.category + ":" + template.title }
            body.addView(card().apply {
                background = chainSurfaceDrawable(18)
                setPadding(dp(13), dp(12), dp(13), dp(12))
                addView(label(template.title, 14f, white, true))
                addView(label(template.description, 10f, muted).apply { setPadding(0, dp(5), 0, dp(9)) })
                addView(label("ШАГИ · " + template.steps.size, 9f, chainAccent(), true).apply { setPadding(0, 0, 0, dp(8)) })
                addView(chainActionChip(if (alreadyAdded) "УЖЕ ДОБАВЛЕНО" else "+ ДОБАВИТЬ В ПРОФИЛЬ") {
                    if (!alreadyAdded) addLibraryTemplate(template)
                }.apply { isEnabled = !alreadyAdded; alpha = if (alreadyAdded) 0.5f else 1f })
            }, fullLp(bottom = 8))
        }
        body.addView(label("ГОЛОСОВАЯ АКТИВАЦИЯ", 9f, chainAccent(), true).apply { setPadding(0, dp(10), 0, dp(6)) })
        body.addView(label("Скажи просто: «учёба», «игра», «работа» или «управление телефоном». VOX выполнит все добавленные цепочки выбранного профиля по порядку.", 11f, muted))
    }

    private fun showActionChains() {
        currentTab = chainNativeTab()
        chainActivityAnimator?.cancel()
        chainActivityAnimator = null
        chainActivityView = null
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val green = Color.rgb(112, 235, 157)
        body.addView(label("Автоматизация", 27f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Связывай приложения, команды и задачи в единые рабочие процессы.", 11f, muted).apply { setPadding(0, 0, 0, dp(9)) })
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(chainActionChip("⌄  РАЗДЕЛЫ") { showChainWorkspacePopup() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
            addView(chainActionChip("НАСТРОИТЬ ОКНА") {
                pushCurrentNativeScreen()
                showChainWindowCustomization()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
        }, fullLp(bottom = 13))
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(chainWorkspaceTabButton("Сценарии", "workflows"), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(3) })
            addView(chainWorkspaceTabButton("Библиотека", "library"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
            addView(chainWorkspaceTabButton("Интеграции", "integrations"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
            addView(chainWorkspaceTabButton("AI", "assistant"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(3) })
        }, fullLp(bottom = 15))

        when {
            chainWorkspaceTab == "library" -> showChainLibrary()
            chainWorkspaceTab.startsWith("library_") -> {
                chainLibraryCategory = chainWorkspaceTab.removePrefix("library_")
                chainWorkspaceTab = "library"
                showChainLibrary()
            }
            chainWorkspaceTab == "integrations" -> {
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
                            "Локальный AI" -> ({ chainWorkspaceTab = "assistant"; pushCurrentNativeScreen(); showActionChains() })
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
            chainWorkspaceTab == "assistant" -> {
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
                        addView(chainActionChip("ИНТЕГРАЦИИ") {
                            chainWorkspaceTab = "integrations"
                            pushCurrentNativeScreen()
                            showActionChains()
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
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
        animateChainWorkspace()
    }

    private fun buildChainEditor(existing: JSONObject? = null) {
        chainEditorReturnTab = currentTab
        pushCurrentNativeScreen()
        currentTab = "chain_editor"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label(if (existing == null) "НОВАЯ АВТОМАТИЗАЦИЯ" else "РЕДАКТИРОВАНИЕ", 10f, accent, true).apply {
            setPadding(0, dp(4), 0, dp(7))
        })
        body.addView(label(if (existing == null) "Новая цепочка" else "Изменить цепочку", 27f, white, true).apply {
            setPadding(0, 0, 0, dp(15))
        })
        val titleField = EditText(this).apply {
            hint = "Например: Утренний запуск"
            setTextColor(white); setHintTextColor(muted); textSize = 14f
            setSingleLine(true); background = glass(16)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            setText(existing?.optString("title", "") ?: "")
        }
        val stepsField = EditText(this).apply {
            hint = "проверка системы\nпроверка планов\nплан: проверить задачи\nскажи: доброе утро\nвремя\nтаймер: 25 минут\nоткрой приложение: Telegram"
            setTextColor(white); setHintTextColor(muted); textSize = 13f
            minLines = 7; maxLines = 12; gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = glass(16); setPadding(dp(13), dp(13), dp(13), dp(13))
            val oldSteps = existing?.optJSONArray("steps")
            if (oldSteps != null) setText((0 until oldSteps.length()).joinToString("\n") { oldSteps.optString(it) })
        }
        body.addView(label("НАЗВАНИЕ", 10f, muted, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(titleField, fullLp(bottom = 15))
        body.addView(label("ШАГИ СЦЕНАРИЯ", 10f, muted, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(stepsField, fullLp(bottom = 10))
        body.addView(label("Каждый шаг вводится с новой строки. Поддерживаются команды VOX, приложения, настройки, поиск, планы, таймеры и локальный ИИ.", 11f, muted).apply {
            setPadding(0, 0, 0, dp(16))
        })
        body.addView(actionChip(if (existing == null) "СОХРАНИТЬ ЦЕПОЧКУ" else "СОХРАНИТЬ ИЗМЕНЕНИЯ") {
            val title = titleField.text.toString().trim().ifBlank { "Мой сценарий" }
            val steps = stepsField.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
            if (steps.isEmpty()) {
                stepsField.error = "Добавь хотя бы один шаг"
                setStatus("Добавь хотя бы один шаг")
                return@actionChip
            }
            val all = loadActionChains()
            val id = existing?.optString("id")?.takeIf { it.isNotBlank() } ?: System.currentTimeMillis().toString()
            val updated = JSONObject().put("id", id).put("title", title)
                .put("category", existing?.optString("category", "custom") ?: "custom")
                .put("template_key", existing?.optString("template_key", "") ?: "")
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
            setStatus(if (existing == null) "Цепочка сохранена" else "Цепочка обновлена")
            handleNativeBack()
        }, fullLp(bottom = 8))
        body.addView(actionChip("ОТМЕНИТЬ") { handleNativeBack() }, fullLp(bottom = 8))
        animateScreen()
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
        body.findViewWithTag<View>("chain_run_confirmation")?.let { body.removeView(it) }
        lateinit var confirmation: LinearLayout
        confirmation = LinearLayout(this).apply {
            tag = "chain_run_confirmation"
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb(205, 43, 51, 51), Color.argb(188, 19, 25, 26))).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
            }
            elevation = dp(5).toFloat()
            setPadding(dp(16), dp(15), dp(16), dp(15))
            addView(label("ЗАПУСК ЦЕПОЧКИ", 9f, accent, true))
            addView(label(chain.optString("title", "Моя цепочка"), 17f, white, true).apply {
                setPadding(0, dp(5), 0, dp(7))
            })
            val summary = commands.mapIndexed { index, command ->
                (index + 1).toString() + ". " + command
            }.joinToString("\n")
            addView(label(summary, 11f, muted).apply { setPadding(0, 0, 0, dp(13)) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(actionChip("ОТМЕНА") {
                    confirmation.animate().alpha(0f).setDuration(140).withEndAction {
                        body.removeView(confirmation)
                    }.start()
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
                addView(actionChip("ЗАПУСТИТЬ") {
                    val token = System.currentTimeMillis().toString()
                    activeChainRunToken = token
                    activeChainCommands = commands
                    activeChainIndex = 0
                    chainWaitingForAi = false
                    prefs.edit().putString("active_chain_id", chain.optString("id")).apply()
                    saveChainProgress(chain.optString("id"), chain.optString("title", "сценарий"), commands, 0, "running", activeIndex = 0)
                    setStatus(chainActivityHint(commands.first()))
                    body.removeView(confirmation)
                    runActionChainStep(commands, 0, token)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
            })
        }
        body.addView(confirmation, 0, fullLp(bottom = 12))
        confirmation.alpha = 0f
        confirmation.translationY = dp(8).toFloat()
        confirmation.animate().alpha(1f).translationY(0f).setDuration(190).start()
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
        showNativeContent()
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
        render("")
        animateScreen()
    }

    private fun showHistory() {
        currentTab = "history"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("АКТИВНОСТЬ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(12)) })
        body.addView(label("История", 30f, white, true).apply { setPadding(0, 0, 0, dp(14)) })
        body.addView(label("СОХРАНЁННЫЕ ЧАТЫ", 10f, accent, true).apply { setPadding(0, 0, 0, dp(8)) })
        val chats = loadChats()
        if (chats.length() == 0) body.addView(label("Сохранённых чатов пока нет.", 12f, muted).apply { setPadding(0, 0, 0, dp(10)) })
        else {
            val ordered = (0 until chats.length()).mapNotNull { chats.optJSONObject(it) }
                .sortedByDescending { it.optLong("updated", 0L) }
            ordered.forEach { chat ->
                val id = chat.optString("id")
                body.addView(quickCard(chat.optString("title", "Новый чат"), chatPreview(chat)) {
                    openChat(id)
                }, fullLp(bottom = 8))
            }
        }
        body.addView(dividerLine(), fullLp(top = 8, bottom = 10))
        body.addView(label("ВЫПОЛНЕННЫЕ КОМАНДЫ", 10f, accent, true).apply { setPadding(0, 0, 0, dp(8)) })
        val entries = prefs.getString("history", "")?.lines()?.filter { it.isNotBlank() } ?: emptyList()
        if (entries.isEmpty()) body.addView(label("Здесь появятся выполненные команды.", 12f, muted))
        else entries.forEach { entry -> body.addView(quickCard(entry, "Локальная запись") {}, fullLp(bottom = 8)) }
        body.addView(actionChip("ОЧИСТИТЬ ИСТОРИЮ КОМАНД") { prefs.edit().remove("history").apply(); showHistory() }, fullLp(top = 12))
        animateScreen()
    }

    private fun animateComposerMic(active: Boolean, level: Float = 0f) {
        if (webUiReady) voxWebView?.evaluateJavascript("voxVoiceState(" + active + ")", null)
        val mic = micButtonView ?: return
        mic.text = if (active) "■" else "●"
        mic.animate().scaleX(if (active) 0.92f else 1f).scaleY(if (active) 0.92f else 1f)
            .setDuration(200L).setInterpolator(android.view.animation.PathInterpolator(0.32f, 1.16f, 0.34f, 1f)).start()
        mic.background = glassCircle(18, 38)
    }

    private fun putDictation(text: String) {
        if (text.isBlank()) return
        val field = commandFieldView
        if (field != null) {
            field.setText(text)
            field.setSelection(field.text.length)
        } else if (webUiReady) {
            voxWebView?.evaluateJavascript("voxSetInput(${JSONObject.quote(text)})", null)
        }
    }

    private fun refreshSendButton() {
        val button = sendButtonView ?: return
        val hasText = !commandFieldView?.text.isNullOrBlank()
        button.visibility = View.VISIBLE
        button.isEnabled = hasText && !voiceDictationActive && !isListening
        button.alpha = 1f
        button.background = glassCircle(if (hasText) 51 else 18, 38)
    }

    private fun stopListening() {
        try { speech?.stopListening(); speech?.cancel(); speech?.destroy() } catch (_: Exception) {}
        speech = null
        isListening = false
        animateComposerMic(false)
        setStatus("Прослушивание остановлено")
        }

    private fun showCommands() {
        currentTab = "commands"
        updateSnowControls()
        showNativeContent()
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
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base)))
                setStroke(dp(1), Color.argb(45, 230, 238, 242))
            }
            addView(label(author, 9f, accent, true))
            addView(label(message, 13f * scale, white).apply { setPadding(0, dp(5), 0, dp(5)) })
            addView(label("Копировать", 10f, muted, true).apply {
                gravity = Gravity.END
                setPadding(dp(8), dp(5), dp(2), dp(2))
                setOnClickListener { copyChatText(message) }
            })
        }
    }

    private fun chatHistoryScroll(messages: JSONArray): ScrollView {
        val historyContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until messages.length()) {
            val message = messages.optJSONObject(i) ?: continue
            val isUser = message.optString("role") == "user"
            historyContent.addView(
                chatMessageCard(if (isUser) "ТЫ" else "VOX", message.optString("text")),
                fullLp(bottom = 7)
            )
        }
        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = true
            visibility = if (historyContent.childCount == 0) View.GONE else View.VISIBLE
            addView(historyContent, ViewGroup.LayoutParams(-1, -2))
            layoutParams = fullLp().apply { height = dp(300) }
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
        generationProgressBar?.progress = aiProgressPercent
        generationProgressLabel?.text = "QWEN · $aiProgressPercent%"
        if (currentTab == "conversation" && generationProgressBar == null) showConversation()
    }

    private fun stopAiProgress() {
        aiProgressRunnable?.let { promptHandler.removeCallbacks(it) }
        aiProgressRunnable = null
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
        body.alpha = 0f
        body.translationY = dp(10).toFloat()
        body.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun animateChainWorkspace() {
        hideKeyboard()
        body.animate().cancel()
        body.alpha = 0f
        body.translationY = dp(7).toFloat()
        body.scaleX = 0.992f
        body.scaleY = 0.992f
        body.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(320L)
            .setInterpolator(android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f))
            .start()
    }

    private fun navItem(glyph: String, title: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        elevation = 0f
        setPadding(dp(2), dp(2), dp(2), dp(2))
        val iconView = NavGlyphView(this@MainActivity, glyph).apply {
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15))
        }
        val titleView = label(title, 10f, muted, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, 0)
            maxLines = 1
            includeFontPadding = false
        }
        tag = Pair(iconView, titleView)
        addView(iconView)
        addView(titleView)
        setOnClickListener {
            animate().cancel()
            animate().scaleX(0.96f).scaleY(0.96f).setDuration(100L)
                .withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(180L).start() }.start()
            action()
        }
    }

    private inner class NavGlyphView(context: Context, private val glyph: String) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.35f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private var selected = false
        fun setActiveState(value: Boolean) { selected = value; invalidate() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = minOf(width, height) / 24f
            canvas.save()
            canvas.translate((width - 24f * scale) / 2f, (height - 24f * scale) / 2f)
            canvas.scale(scale * if (selected) 1.05f else 1f, scale * if (selected) 1.05f else 1f, 12f, 12f)
            paint.color = if (selected) Color.WHITE else Color.argb(138, 255, 255, 255)
            when (glyph) {
                "conversation" -> {
                    paint.style = Paint.Style.STROKE
                    canvas.drawRoundRect(3.8f, 4.5f, 20.2f, 17.2f, 4f, 4f, paint)
                    val tail = Path().apply {
                        moveTo(8f, 17f); lineTo(6f, 20f); lineTo(6f, 16f)
                    }
                    canvas.drawPath(tail, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(8.2f, 10.8f, 1.15f, paint)
                    canvas.drawCircle(12f, 10.8f, 1.15f, paint)
                    canvas.drawCircle(15.8f, 10.8f, 1.15f, paint)
                }
                "commands" -> {
                    paint.style = Paint.Style.STROKE
                    val prompt = Path().apply {
                        moveTo(5.5f, 7f); lineTo(11f, 12f); lineTo(5.5f, 17f)
                    }
                    canvas.drawPath(prompt, paint)
                    canvas.drawLine(13f, 17f, 19f, 17f, paint)
                }
                "plans" -> {
                    paint.style = Paint.Style.STROKE
                    canvas.drawRoundRect(4.5f, 5.5f, 19.5f, 20f, 2.5f, 2.5f, paint)
                    canvas.drawLine(4.5f, 9.5f, 19.5f, 9.5f, paint)
                    canvas.drawLine(8f, 3.8f, 8f, 7.2f, paint)
                    canvas.drawLine(16f, 3.8f, 16f, 7.2f, paint)
                    canvas.drawLine(8f, 13f, 10.5f, 15.5f, paint)
                    canvas.drawLine(10.5f, 15.5f, 15.5f, 12.5f, paint)
                }
                "smart" -> {
                    paint.style = Paint.Style.STROKE
                    val spark = Path().apply {
                        moveTo(12f, 3.5f); lineTo(14.1f, 9.4f); lineTo(20f, 12f)
                        lineTo(14.1f, 14.1f); lineTo(12f, 20.5f); lineTo(9.9f, 14.1f)
                        lineTo(4f, 12f); lineTo(9.9f, 9.4f); close()
                    }
                    canvas.drawPath(spark, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(12f, 12f, 1.5f, paint)
                }
                else -> {
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(5.5f, 12f, 1.7f, paint)
                    canvas.drawCircle(12f, 12f, 1.7f, paint)
                    canvas.drawCircle(18.5f, 12f, 1.7f, paint)
                }
            }
            canvas.restore()
        }
    }

    private fun setNavItemSelected(item: View, selected: Boolean) {
        val views = item.tag as? Pair<*, *> ?: return
        (views.first as? NavGlyphView)?.setActiveState(selected)
        (views.second as? TextView)?.apply {
            setTextColor(if (selected) white else Color.argb(138, 255, 255, 255))
            translationY = if (selected) -0.2f else 0f
        }
    }

    private inner class TrayGlyphView(context: Context, private val glyph: String) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            color = Color.argb(199, 255, 255, 255)
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = minOf(width, height) / 24f
            canvas.save()
            canvas.translate((width - 24f * scale) / 2f, (height - 24f * scale) / 2f)
            canvas.scale(scale, scale)
            when (glyph) {
                "chains" -> {
                    canvas.drawLine(5f, 12f, 19f, 12f, paint)
                    canvas.drawLine(14f, 7f, 19f, 12f, paint)
                    canvas.drawLine(14f, 17f, 19f, 12f, paint)
                }
                "open" -> {
                    canvas.drawLine(7f, 17f, 17f, 7f, paint)
                    canvas.drawLine(9f, 7f, 17f, 7f, paint)
                    canvas.drawLine(17f, 7f, 17f, 15f, paint)
                }
                "create" -> {
                    canvas.drawLine(12f, 5f, 12f, 19f, paint)
                    canvas.drawLine(5f, 12f, 19f, 12f, paint)
                }
                else -> {
                    canvas.drawCircle(12f, 12f, 3f, paint)
                    for (i in 0 until 8) {
                        val a = i * Math.PI / 4.0
                        val x1 = (12.0 + kotlin.math.cos(a) * 5.0).toFloat()
                        val y1 = (12.0 + kotlin.math.sin(a) * 5.0).toFloat()
                        val x2 = (12.0 + kotlin.math.cos(a) * 8.0).toFloat()
                        val y2 = (12.0 + kotlin.math.sin(a) * 8.0).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, paint)
                    }
                }
            }
            canvas.restore()
        }
    }

    private inner class GlassNavIndicator(context: Context) : View(context) {
        private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(31, 255, 255, 255) }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = Color.argb(43, 255, 255, 255)
        }
        private var selectedIndex = 0
        private var pillLeft = 0f
        private var pillWidth = 0f
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = Color.argb(66, 255, 255, 255)
        }
        private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = Color.argb(56, 0, 0, 0)
        }
        private var pillTop = dp(4).toFloat()
        private var pillBottom = 0f
        private var positionAnimator: ValueAnimator? = null
        private var widthAnimator: ValueAnimator? = null

        private fun navRow(): LinearLayout? =
            (parent as? FrameLayout)?.let { frame -> frame.getChildAt(frame.childCount - 1) as? LinearLayout }

        fun moveTo(index: Int, animated: Boolean) {
            val row = navRow() ?: return
            if (index !in 0 until row.childCount) return
            selectedIndex = index
            val item = row.getChildAt(index)
            val targetLeft = item.left.toFloat() - dp(5)
            val targetWidth = item.width.coerceAtLeast(dp(1)).toFloat()
            pillBottom = height - dp(4).toFloat()
            positionAnimator?.cancel()
            widthAnimator?.cancel()
            if (animated && isLaidOut) {
                val startLeft = pillLeft
                val startWidth = pillWidth
                positionAnimator = ValueAnimator.ofFloat(startLeft, targetLeft).apply {
                    duration = 480L
                    interpolator = android.view.animation.PathInterpolator(0.32f, 1.16f, 0.34f, 1f)
                    addUpdateListener { pillLeft = it.animatedValue as Float; invalidate() }
                    start()
                }
                widthAnimator = ValueAnimator.ofFloat(startWidth, targetWidth).apply {
                    duration = 380L
                    interpolator = android.view.animation.PathInterpolator(0.32f, 1.16f, 0.34f, 1f)
                    addUpdateListener { pillWidth = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                pillLeft = targetLeft; pillWidth = targetWidth; invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val row = navRow() ?: return
            if (row.childCount == 0) return
            if (pillWidth <= 0f) {
                val item = row.getChildAt(selectedIndex.coerceIn(0, row.childCount - 1))
                pillLeft = item.left.toFloat() + dp(2)
                pillWidth = (item.width - dp(4)).coerceAtLeast(dp(1)).toFloat()
                pillBottom = height - dp(2).toFloat()
            }
            val radius = dp(999).toFloat()
            val rect = android.graphics.RectF(pillLeft, pillTop, pillLeft + pillWidth, pillBottom)
            canvas.drawRoundRect(rect, radius, radius, pillPaint)
            canvas.drawRoundRect(rect, radius, radius, edgePaint)
            val save = canvas.save()
            val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
            canvas.clipPath(clip)
            canvas.drawLine(rect.left + radius * 0.45f, rect.top + dp(1), rect.right - radius * 0.45f, rect.top + dp(1), highlightPaint)
            canvas.drawLine(rect.left + radius * 0.45f, rect.bottom - dp(1), rect.right - radius * 0.45f, rect.bottom - dp(1), shadePaint)
            canvas.restoreToCount(save)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            pillTop = dp(4).toFloat()
            pillBottom = h - dp(4).toFloat()
            post { moveTo(selectedIndex, false) }
        }

        override fun onDetachedFromWindow() {
            positionAnimator?.cancel()
            widthAnimator?.cancel()
            super.onDetachedFromWindow()
        }
    }

    private fun quickCard(title: String, desc: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = if (nativeScroll?.visibility == View.VISIBLE) nativeGlass(18)
            else android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        elevation = if (nativeScroll?.visibility == View.VISIBLE) dp(1).toFloat() else 0f
        setPadding(dp(10), dp(12), dp(10), dp(12))
        isClickable = true
        isFocusable = true
        addView(label(title, 14f, white, true))
        addView(label(desc, 11f, Color.rgb(190, 197, 204)).apply { setPadding(0, dp(5), 0, 0); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
        setOnClickListener { action() }
    }

    private fun invalidateLiquidGlassBackdrop() {
        liquidGlassBackdropBitmap?.recycle()
        liquidGlassBackdropBitmap = null
        liquidGlassBackdropPixels = null
        liquidGlassBackdropRootWidth = 0
        liquidGlassBackdropRootHeight = 0
        liquidGlassBackdropGeneration++
        if (::rootView.isInitialized) {
            rootView.post {
                rootView.invalidate()
                nativeScroll?.invalidate()
            }
        }
    }

    private fun ensureLiquidGlassBackdrop(excludedOwner: View? = null): android.graphics.Bitmap? {
        if (!::rootView.isInitialized || capturingLiquidGlassBackdrop) return null
        val root = rootView
        val rw = root.width
        val rh = root.height
        if (rw <= 0 || rh <= 0) return null
        val cached = liquidGlassBackdropBitmap
        if (cached != null && !cached.isRecycled &&
            liquidGlassBackdropRootWidth == rw &&
            liquidGlassBackdropRootHeight == rh &&
            liquidGlassBackdropPixels != null
        ) return cached

        val scale = minOf(0.42f, 760f / maxOf(rw, rh).toFloat())
        val bw = (rw * scale).toInt().coerceAtLeast(1)
        val bh = (rh * scale).toInt().coerceAtLeast(1)
        val bitmap = android.graphics.Bitmap.createBitmap(
            bw, bh, android.graphics.Bitmap.Config.ARGB_8888
        )
        val oldVisibility = excludedOwner?.visibility
        try {
            // Capture the real UI behind the glass, not merely the wallpaper.
            // Other glass drawables skip themselves during this guarded snapshot,
            // preventing recursive rendering and keeping the source transparent.
            capturingLiquidGlassBackdrop = true
            if (excludedOwner != null) excludedOwner.visibility = View.INVISIBLE
            val snapshotCanvas = Canvas(bitmap)
            snapshotCanvas.scale(bw.toFloat() / rw, bh.toFloat() / rh)
            root.draw(snapshotCanvas)
        } catch (_: Exception) {
            bitmap.recycle()
            return null
        } finally {
            if (excludedOwner != null && oldVisibility != null) {
                excludedOwner.visibility = oldVisibility
            }
            capturingLiquidGlassBackdrop = false
        }

        val pixels = IntArray(bw * bh)
        bitmap.getPixels(pixels, 0, bw, 0, 0, bw, bh)
        liquidGlassBackdropBitmap?.takeIf { !it.isRecycled }?.recycle()
        liquidGlassBackdropBitmap = bitmap
        liquidGlassBackdropPixels = pixels
        liquidGlassBackdropRootWidth = rw
        liquidGlassBackdropRootHeight = rh
        return bitmap
    }

    // Simple matte translucent glass for internal native controls.
    // No refraction, lens distortion, bright gradients or white fill.
    private fun nativeGlass(radius: Int): android.graphics.drawable.Drawable =
        solidGlass(radius)

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        // Every native content card uses the same refractive optical material.
        // The home screen keeps its original background through the existing glass() path.
        background = if (nativeScroll?.visibility == View.VISIBLE) nativeGlass(22) else glass(22)
        elevation = if (nativeScroll?.visibility == View.VISIBLE) dp(1).toFloat() else dp(1).toFloat()
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun actionChip(text: String, action: () -> Unit) = label(text, 11f, white, true).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        minHeight = dp(44)
        background = if (nativeScroll?.visibility == View.VISIBLE) nativeGlass(16) else glass(16)
        elevation = 0f
        setPadding(dp(8), dp(9), dp(8), dp(9))
        setTextColor(accent)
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
                override fun onReadyForSpeech(params: Bundle?) { isListening = true; animateComposerMic(true); setStatus("Слушаю… речь появится в поле ввода") }
                override fun onBeginningOfSpeech() { isListening = true; animateComposerMic(true); setStatus("Говори…") }
                override fun onRmsChanged(rmsdB: Float) { if (isListening) animateComposerMic(true, rmsdB) }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { setStatus("Завершаю распознавание…") }
                override fun onError(error: Int) {
                    isListening = false
                    voiceDictationActive = false
                    refreshSendButton()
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
        val battery = try { (getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (_: Exception) { -1 }
        val freeMb = try { android.os.StatFs(filesDir.absolutePath).availableBytes / (1024L * 1024L) } catch (_: Exception) { -1L }
        val memory = try {
            val info = android.app.ActivityManager.MemoryInfo()
            (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(info)
            info.availMem / (1024L * 1024L)
        } catch (_: Exception) { -1L }
        val micPermission = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val speechAvailable = try { SpeechRecognizer.isRecognitionAvailable(this) } catch (_: Exception) { false }
        val offlineSpeechAvailable = try { Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this) } catch (_: Exception) { false }
        val notifications = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        val notificationListener = try { android.provider.Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true } catch (_: Exception) { false }
        val modelId = VoxLocalAi.selectedModelId(this)
        val modelFileValid = try { VoxLocalAi.isInstalled(this, modelId) } catch (_: Exception) { false }
        val nativeRuntime = try { Class.forName("dev.ffmpegkit.llama.Llama", false, javaClass.classLoader); true } catch (_: Throwable) { false }
        val pendingActions = VoxScheduleManager.pendingCount(this)
        val report = buildString {
            append("Диагностика доступности VOX. Функциональные тесты микрофона и AI-инференса здесь не запускаются.\n")
            append("• Android: ").append(Build.VERSION.RELEASE).append(" · API ").append(Build.VERSION.SDK_INT).append("\n")
            append("• Разрешение микрофона: ").append(if (micPermission) "выдано" else "не выдано").append("\n")
            append("• Сервис распознавания: ").append(if (speechAvailable) "обнаружен" else "не обнаружен").append("\n")
            append("• Офлайн-распознавание: ").append(if (offlineSpeechAvailable) "движок заявляет поддержку" else "не подтверждено").append("\n")
            append("• Разрешение плавающего окна: ").append(if (overlay) "выдано" else "не выдано").append("\n")
            append("• Уведомления: ").append(if (notifications) "разрешены или не требуют разрешения" else "разрешение не выдано").append("\n")
            append("• Доступ к уведомлениям: ").append(if (notificationListener) "включён" else "не включён").append("\n")
            append("• Нативный класс локального AI: ").append(if (nativeRuntime) "доступен" else "не найден").append("\n")
            append("• Файл модели ").append(modelId).append(": ").append(if (modelFileValid) "размер и заголовок GGUF проверены" else "не установлен или не прошёл базовую проверку").append("\n")
            append("• Запланированные действия: ").append(pendingActions).append("\n")
            append("• Свободное место: ").append(if (freeMb >= 0) "$freeMb МБ" else "нет данных").append("\n")
            append("• Доступная RAM: ").append(if (memory >= 0) "$memory МБ" else "нет данных").append("\n")
            append("• Батарея: ").append(if (battery >= 0) "$battery%" else "нет данных")
        }
        setStatus("Диагностика завершена · доступность подсистем проверена")
        addHistory("Диагностика системы", report)
        appendChatMessage("assistant", report)
        speak("Диагностика завершена")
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
        appendChatMessage("user", raw)
        val routed = try { runBlocking { commandRouter.execute(raw) } } catch (_: Exception) { emptyList() }
        var fallbackRaw = raw
        if (routed.isNotEmpty()) {
            if (routed.size == 1 && routed[0] is CommandResult.NeedsAiOrSearch) {
                fallbackRaw = (routed[0] as CommandResult.NeedsAiOrSearch).rawQuery
            } else {
                routed.forEach { result ->
                    when (result) {
                        is CommandResult.Ok -> {
                            setStatus(result.message)
                            speak(result.message)
                            addHistory(raw, result.message)
                            appendChatMessage("assistant", result.message)
                        }
                        is CommandResult.Cancelled -> {
                            setStatus(result.message)
                            speak(result.message)
                            appendChatMessage("assistant", result.message)
                        }
                        is CommandResult.NeedsAiOrSearch -> execute(result.rawQuery)
                    }
                }
                if (currentTab == "conversation") showConversation()
                return
            }
        }
        // Local small-talk is evaluated only after the native command router.
        // Exact phrase matching prevents greetings from swallowing real phone commands.
        VoxQuickReplies.reply(fallbackRaw)?.let { quickAnswer ->
            setStatus(quickAnswer)
            speak(quickAnswer)
            addHistory(raw, quickAnswer)
            appendChatMessage("assistant", quickAnswer)
            if (currentTab == "conversation") showConversation()
            return
        }
        val command = fallbackRaw.lowercase(Locale("ru")).trim()
        when (command) {
            "учёба", "учеба" -> { activateChainProfile("study"); return }
            "игра", "игры" -> { activateChainProfile("games"); return }
            "работа" -> { activateChainProfile("work"); return }
            "управление телефоном", "управляй телефоном" -> { activateChainProfile("phone"); return }
        }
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
            command.contains("прочитай последние уведомления") || command.contains("прочитай последнее сообщение") ||
                command.contains("последние уведомления") ->
                readRecentNotifications()
            command.contains("напомни") || command.contains("напомнить") ->
                setVoiceReminder(raw)
            command.contains("запиши заметку") || command.contains("создай заметку") || command.contains("сохрани заметку") ->
                saveVoiceNote(raw)
            command.contains("найди заметку") || command.contains("покажи заметки") || command.contains("прочитай заметки") ->
                findVoiceNote(raw)
            (command.contains("найди фотографию") || command.contains("найди фото") || command.contains("открой последний скриншот")) ->
                openMediaPicker(false)
            command.contains("найди видео") || command.contains("покажи видео") ->
                openMediaPicker(true)
            command.contains("погода") || command.contains("новости") || command.contains("ближайшая аптека") || command.contains("скорость интернета") ->
                searchYandex(raw)
            command.contains("переведи") && (command.contains("англий") || command.contains("текст")) -> {
                val textToTranslate = raw.replace(Regex("(?i)\\b(переведи|текст|на|английский|английском)\\b"), " ").trim()
                val url = "https://translate.yandex.com/?text=" + Uri.encode(textToTranslate) + "&source_lang=ru&target_lang=en"
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                setStatus("Открываю переводчик")
            }
            (command.contains("telegram") || command.contains("телеграм") || command.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(command)) &&
                (command.contains("напиши") || command.contains("отправь") || command.contains("сообщение")) ->
                prepareTelegramMessage(raw)
            (command.contains("смс") || command.contains("sms") || (command.contains("напиши") && !command.contains("telegram") && !command.contains("телеграм"))) &&
                (command.contains("маме") || command.contains("папе") || command.contains("что")) -> smsContactFromVoice(raw)
            command.contains("позвони") || command.contains("набери номер") ->
                callContactFromVoice(raw)
            command.contains("следующий трек") || command.contains("следующая песня") ->
                sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT, "Следующий трек")
            command.contains("предыдущий трек") || command.contains("предыдущая песня") ->
                sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Предыдущий трек")
            command.contains("пауза") && (command.contains("музык") || command.contains("плеер") || command.contains("трек")) ->
                sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, "Пауза")
            command.contains("продолжи музыку") || command.contains("возобнови музыку") ->
                sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, "Продолжаю воспроизведение")
            command.contains("громче") -> {
                val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
                setStatus("Делаю громче")
            }
            command.contains("тише") -> {
                val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
                setStatus("Делаю тише")
            }
            command.contains("найди песню") || command.contains("найди музыку") || command.contains("включи песню") ||
                command.contains("включи музыку") || command.contains("поставь музыку") || command.contains("найди трек") ->
                searchMusicFromVoice(raw)
            command.contains("фильм") || command.contains("сериал") || command.contains("кино") ->
                openMovieSearch(raw)
            command.contains("открой сайт") || command.contains("перейди на сайт") || command.contains("открой страницу") ->
                openWebUrlFromVoice(raw)
            command.contains("youtube") || command.contains("ютуб") -> {
                val query = raw.replace(Regex("(?i)\\b(открой|запусти|youtube|ютуб|с запросом|найди видео|видео)\\b"), " ").trim()
                if (query.isNotBlank()) {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)))); setStatus("Ищу на YouTube: $query") }
                    catch (_: Exception) { launchByName("youtube") }
                } else launchByName("youtube")
            }
            command.contains("найди") || command.contains("поищи") || command.contains("поиск") || command.contains("загугли") ->
                searchYandex(raw)
            command.contains("яндекс") && (command.contains("открой") || command.contains("запусти")) ->
                openYandex()
            command.contains("telegram") || command.contains("телеграм") || command.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(command) -> launchTelegram()
            command.contains("whatsapp") || command.contains("вотсап") -> launchByName("whatsapp")
            command.contains("youtube") || command.contains("ютуб") -> launchByName("youtube")
            command.contains("браузер") || command.contains("chrome") || command.contains("интернет") -> launchByName("chrome")
            command.contains("калькулятор") -> launchByName("калькулятор")
            command.contains("открой игры") || command.contains("запусти игры") || command.contains("открой игру") -> launchByName("игр")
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
            command.contains("открой музыку") -> launchByName("музык")
            command.contains("позвони") || command.contains("набери номер") -> {
                val number = Regex("[+0-9][+0-9 ()-]{5,}").find(raw)?.value?.trim()
                if (number != null) try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))); setStatus("Открываю набор номера") }
                catch (_: Exception) { setStatus("Не удалось открыть телефон") }
                else { setStatus("Назови номер телефона"); speak("Назови номер телефона") }
            }
            command.contains("мои команд") || command.contains("истори") -> { showCommands(); setStatus("Твои команды на этом телефоне") }
            command.startsWith("открой ") || command.startsWith("запусти ") || command.startsWith("включи ") -> {
                val appName = raw.replace(Regex("(?i)^\\s*(открой|запусти|включи)\\s+"), "").trim()
                if (appName.isNotBlank()) {
                    if (appName.contains(".") || listOf("github", "гитхаб", "google", "гугл", "wikipedia", "википедия", "chatgpt", "чатгпт", "openai", "reddit", "tiktok", "тикток", "instagram", "инстаграм", "vk", "вк", "яндекс").any { appName.lowercase(Locale.ROOT).contains(it) }) {
                        openWebUrlFromVoice("открой сайт $appName")
                    } else launchByName(appName)
                } else { setStatus("Какое приложение открыть?"); speak("Какое приложение открыть?") }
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

    private fun runLocalAi(raw: String) {
        if (activeChainRunToken != null) chainWaitingForAi = true
        stopAiProgress()
        updateAiProgress(3, "Подготовка локальной модели…")
        setStatus("Локальная модель готовится к ответу…")
        homePromptView?.text = "Локальная модель готовится к ответу…"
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
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    stopAiProgress()
                    updateAiProgress(100, "Готово")
                    val isCode = answer.contains("<html", ignoreCase = true) || answer.contains("markdown html", ignoreCase = true) ||
                        answer.contains("<!doctype", ignoreCase = true)
                    setStatus(if (isCode) "HTML / код подготовлен локальной моделью" else answer)
                    if (isCode) speak("Код подготовлен. Посмотри результат в сообщении.") else speak(answer)
                    addHistory(raw, answer)
                    appendChatMessage("assistant", answer)
                    if (currentTab == "conversation") showConversation()
                    else if (currentTab == "chain_assistant") showActionChains()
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
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    stopAiProgress()
                    aiProgressPercent = -1
                    generationProgressBar = null
                    generationProgressLabel = null
                    val fallback = conversationReply(raw)
                    val message = "Локальная модель пока недоступна. Встроенный режим: $fallback"
                    setStatus(message)
                    speak(fallback)
                    addHistory(raw, message)
                    appendChatMessage("assistant", message)
                    if (currentTab == "conversation") showConversation()
                    else if (currentTab == "chain_assistant") showActionChains()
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


    // Дополнительные голосовые действия. UI не затрагивается.
    private fun openWebUrlFromVoice(raw: String) {
        val candidate = raw.replace(Regex("(?i)\\b(открой|перейди|зайди|запусти|сайт|страницу)\\b"), "")
            .trim().trim(',', '.', ' ')
        if (candidate.isBlank()) { setStatus("Назови сайт или адрес"); speak("Какой сайт открыть?"); return }
        val knownSites = mapOf(
            "github" to "github.com", "гитхаб" to "github.com",
            "youtube" to "youtube.com", "ютуб" to "youtube.com",
            "google" to "google.com", "гугл" to "google.com",
            "wikipedia" to "wikipedia.org", "википедия" to "wikipedia.org",
            "openai" to "openai.com", "чатгпт" to "chatgpt.com", "chatgpt" to "chatgpt.com",
            "reddit" to "reddit.com", "tiktok" to "tiktok.com", "тикток" to "tiktok.com",
            "instagram" to "instagram.com", "инстаграм" to "instagram.com",
            "vk" to "vk.com", "вк" to "vk.com", "яндекс" to "ya.ru"
        )
        val normalized = knownSites[candidate.lowercase(Locale.ROOT)] ?: candidate
        val url = if (normalized.startsWith("http://") || normalized.startsWith("https://")) normalized
                  else if (normalized.contains(".") && !normalized.contains(" ")) "https://$normalized"
                  else "https://www.google.com/search?q=" + Uri.encode(normalized)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            setStatus("Открываю: $candidate")
            addHistory(raw, "Открыт сайт или поиск")
        } catch (_: Exception) { setStatus("Не удалось открыть сайт") }
    }

    private fun searchMusicFromVoice(raw: String) {
        val query = raw.replace(Regex("(?i)\\b(vox|вокс|найди|найти|включи|поставь|воспроизведи|найди мне|музыку|песню|песни|трек|треков|послушать|на\\s+ютубе|на\\s+youtube)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', ',', '.', '—', '-')
        val target = if (query.isBlank()) "популярная музыка" else query
        val url = "https://music.youtube.com/search?q=" + Uri.encode(target)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            setStatus("Ищу музыку: $target")
            speak("Ищу музыку")
            addHistory(raw, "Открыт поиск музыки")
        } catch (_: Exception) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(target)))); setStatus("Ищу музыку на YouTube") }
            catch (_: Exception) { setStatus("Не удалось открыть поиск музыки") }
        }
    }

    private fun sendMediaKey(keyCode: Int, label: String) {
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode)
            val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode)
            audio.dispatchMediaKeyEvent(down)
            audio.dispatchMediaKeyEvent(up)
            setStatus(label)
            speak(label)
        } catch (_: Exception) { setStatus("Плеер не поддерживает эту команду") }
    }

    private fun findContactNumber(name: String): String? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val uri = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
            val selection = android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?"
            val cursor = contentResolver.query(uri, projection, selection, arrayOf("%$name%"), null)
            cursor?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { null }
    }

    private fun callContactFromVoice(raw: String) {
        val name = raw.replace(Regex("(?i)^.*?(позвони|набери)\\s+"), "").trim().trim(',', '.', ' ')
        val number = Regex("[+0-9][+0-9 ()-]{5,}").find(raw)?.value?.trim()
        if (number != null) {
            try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))); setStatus("Открываю набор номера") }
            catch (_: Exception) { setStatus("Не удалось открыть телефон") }
            return
        }
        if (name.isBlank()) { setStatus("Назови имя контакта"); speak("Кому позвонить?"); return }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putString("vox_pending_contact_command", raw).apply()
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 812)
            setStatus("Разреши доступ к контактам, чтобы найти номер")
            return
        }
        val found = findContactNumber(name)
        if (found.isNullOrBlank()) { setStatus("Контакт «$name» не найден"); speak("Контакт не найден"); return }
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(found))))
            setStatus("Открываю звонок: $name")
        } catch (_: Exception) { setStatus("Не удалось открыть набор номера") }
    }

    private fun smsContactFromVoice(raw: String) {
        val match = Regex("(?i)(?:напиши|отправь сообщение)\\s+(.+?)\\s*(?:,?\\s+(?:что|текст)\\s+)(.+)").find(raw)
        if (match == null) { setStatus("Скажи: «напиши имя, что текст сообщения»"); speak("Кому и что написать?"); return }
        val name = match.groupValues[1].trim()
        val body = match.groupValues[2].trim()
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putString("vox_pending_contact_command", raw).apply()
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 812)
            setStatus("Разреши доступ к контактам, чтобы найти номер")
            return
        }
        val number = findContactNumber(name)
        if (number.isNullOrBlank()) { setStatus("Контакт «$name» не найден"); return }
        try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
            intent.putExtra("sms_body", body)
            startActivity(intent)
            setStatus("Подготовил SMS для $name. Проверь и нажми «Отправить».")
        } catch (_: Exception) { setStatus("Не удалось открыть SMS") }
    }

    private fun openMovieSearch(raw: String) {
        val query = raw.replace(Regex("(?i)\\b(найди|найти|включи|посмотри|открой|фильм|кино|сериал|где смотреть)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val q = if (query.isBlank()) "фильмы онлайн легальные сервисы" else "$query где смотреть легально"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
            setStatus("Ищу фильм и варианты легального просмотра: $query")
        } catch (_: Exception) { setStatus("Не удалось выполнить поиск фильма") }
    }


    private fun saveVoiceNote(raw: String) {
        val text = raw.replace(Regex("(?i)^\\s*(?:vox|вокс)?\\s*(?:запиши|создай|сохрани|запомни)\\s*(?:новую)?\\s*заметку?\\s*[:,—-]?\\s*"), "").trim()
        if (text.isBlank()) { setStatus("Продиктуй текст заметки"); speak("Что записать?"); return }
        val notes = try { JSONArray(prefs.getString("vox_voice_notes", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        notes.put(JSONObject().put("text", text).put("time", System.currentTimeMillis()))
        prefs.edit().putString("vox_voice_notes", notes.toString()).apply()
        setStatus("Заметка сохранена")
        speak("Сохранил заметку")
    }

    private fun findVoiceNote(raw: String) {
        val query = raw.replace(Regex("(?i)\\b(найди|покажи|прочитай|мою|мои|заметку|заметки|про|о)\\b"), " ").trim()
        val notes = try { JSONArray(prefs.getString("vox_voice_notes", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val found = (0 until notes.length()).mapNotNull { notes.optJSONObject(it)?.optString("text") }
            .filter { query.isBlank() || it.contains(query, ignoreCase = true) }
        val answer = if (found.isEmpty()) "Подходящих заметок пока нет." else found.takeLast(5).joinToString(". ")
        setStatus(answer)
        speak(answer)
    }

    private fun setVoiceReminder(raw: String) {
        val hours = Regex("(\\d+)\\s*(?:час|часа|часов)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minutes = Regex("(\\d+)\\s*(?:минут|мин)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val payload = raw.replace(Regex("(?i)^.*?(?:напомни|напомнить)(?:\\s+мне)?\\s*"), "")
            .replace(Regex("(?i)через\\s+\\d+\\s*(?:часа?|часов|минуты?|мин)"), "").trim(' ', ',', '.', '—')
        try {
            if (hours + minutes > 0) {
                val seconds = hours * 3600 + minutes * 60
                startActivity(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, payload.ifBlank { "Напоминание от VOX" }))
                setStatus("Передал напоминание системным часам")
            } else {
                val cal = java.util.Calendar.getInstance()
                if (raw.contains("завтра")) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                cal.set(java.util.Calendar.HOUR_OF_DAY, 9)
                cal.set(java.util.Calendar.MINUTE, 0)
                cal.set(java.util.Calendar.SECOND, 0)
                startActivity(Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, cal.get(java.util.Calendar.HOUR_OF_DAY))
                    .putExtra(AlarmClock.EXTRA_MINUTES, cal.get(java.util.Calendar.MINUTE))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, payload.ifBlank { "Напоминание от VOX" })
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false))
                setStatus("Подготовил будильник-напоминание на 09:00")
            }
        } catch (_: Exception) { setStatus("Не удалось передать напоминание часам") }
    }

    private fun chooseWallpaper() {
        try {
            val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(picker, 910)
            setStatus("Открываю выбор обоев")
        } catch (_: Exception) { setStatus("Не удалось открыть галерею") }
    }

    private fun openMediaPicker(video: Boolean) {
        try {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = if (video) "video/*" else "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            startActivity(Intent.createChooser(intent, if (video) "Выбери видео" else "Выбери фотографию"))
            setStatus(if (video) "Открываю выбор видео" else "Открываю выбор фотографий")
        } catch (_: Exception) { setStatus("Галерея недоступна") }
    }


    private fun readRecentNotifications() {
        val enabled = android.provider.Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        if (!enabled) {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                setStatus("Разреши VOX доступ к уведомлениям, затем повтори команду")
            } catch (_: Exception) { setStatus("Настройки доступа к уведомлениям недоступны") }
            return
        }
        val items = try { JSONArray(prefs.getString("vox_recent_notifications", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val recent = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            .takeLast(5).map { "${it.optString("title")}: ${it.optString("text")}" }
        val answer = if (recent.isEmpty()) "Новых уведомлений пока нет." else recent.joinToString(". ")
        setStatus(answer)
        speak(answer)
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
        showNativeContent()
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
                    val progressCard = card()
                    val progressText = label("Подготовка " + model.name + "…", 11f, accent, true)
                    val progressBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progressTintList = android.content.res.ColorStateList.valueOf(accent)
                    }
                    progressCard.addView(progressText)
                    progressCard.addView(progressBar, fullLp(top = 8))
                    body.addView(progressCard, 0, fullLp(bottom = 10))
                    Thread {
                        try {
                            runBlocking {
                                VoxLocalAi.installModel(applicationContext, model.id) { stage, percent ->
                                    runOnUiThread {
                                        if (!isFinishing && !isDestroyed) {
                                            progressText.text = stage
                                            progressBar.progress = percent
                                        }
                                    }
                                }
                            }
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    setStatus("Локальная модель готова: " + model.name)
                                    showLocalModels()
                                }
                            }
                        } catch (error: Throwable) {
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    progressText.text = "Ошибка установки: " + (error.message ?: "неизвестная ошибка")
                                    setStatus("Не удалось установить модель")
                                }
                            }
                        }
                    }.start()
                }, fullLp())
            }, fullLp(bottom = 10))
        }
        body.addView(label("Выбор модели не запускает загрузку автоматически. Нажми «Установить после выбора». Для загрузки нужен интернет и свободное место.", 10f, muted).apply {
            setPadding(dp(2), dp(8), dp(2), dp(10))
        })
        animateScreen()
    }

    private fun showAiPersonalitySettings() {
        currentTab = "ai_personality"
        updateSnowControls()
        showNativeContent()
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
            handleNativeBack()
        }, fullLp(bottom = 8))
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
        showNativeContent()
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
            body.addView(actionChip("ОТМЕНИТЬ") { handleNativeBack() }, fullLp(bottom = 7))
            animateScreen()
        }
        render()
    }

    private fun showStyles() {
        currentTab = "styles"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("ПЕРСОНАЛИЗАЦИЯ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        body.addView(label("Стили", 28f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("ОБОИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(6)) })
        body.addView(label("Настрой оформление, кнопки и фон приложения.", 12f, muted).apply { setPadding(0, 0, 0, dp(14)) })
        body.addView(actionChip("ВЫБРАТЬ ОБОИ ИЗ ГАЛЕРЕИ") { chooseWallpaper() }, fullLp(bottom = 10))
        body.addView(actionChip("НАСТРОИТЬ КНОПКИ НА ЭКРАНЕ") { nativeBackStack.add("styles"); showButtonCustomization() }, fullLp(bottom = 10))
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
        animateScreen()
    }

    private fun localProfileId(): String {
        val existingId = prefs.getString("local_profile_id", null)
        if (!existingId.isNullOrBlank()) {
            if (!prefs.contains("local_profile_created_at")) {
                prefs.edit().putLong("local_profile_created_at", System.currentTimeMillis()).apply()
            }
            return existingId
        }
        val generatedId = "VOX-" + java.util.UUID.randomUUID().toString()
            .replace("-", "").take(12).uppercase(Locale.ROOT)
        prefs.edit()
            .putString("local_profile_id", generatedId)
            .putLong("local_profile_created_at", System.currentTimeMillis())
            .apply()
        return generatedId
    }

    private fun showLocalProfile() {
        currentTab = "profile"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val localId = prefs.getString("local_profile_id", null)?.takeIf { it.isNotBlank() } ?: run {
            val created = "VOX-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12).uppercase(Locale.ROOT)
            prefs.edit().putString("local_profile_id", created).apply()
            created
        }
        val createdAt = prefs.getLong("local_profile_created_at", 0L).let { saved ->
            if (saved > 0L) saved else {
                val installedAt = try { packageManager.getPackageInfo(packageName, 0).firstInstallTime } catch (_: Exception) { 0L }
                (installedAt.takeIf { it > 0L } ?: System.currentTimeMillis()).also {
                    prefs.edit().putLong("local_profile_created_at", it).apply()
                }
            }
        }
        val days = ((System.currentTimeMillis() - createdAt).coerceAtLeast(0L) / 86_400_000L)
        val years = days / 365L
        val remainingDays = days % 365L
        body.addView(label("ЛОКАЛЬНЫЙ ПРОФИЛЬ", 10f, accent, true).apply { setPadding(0, dp(10), 0, dp(8)) })
        body.addView(label("Твой VOX", 29f, white, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(label("Профиль существует только на этом устройстве. Регистрация и серверная учётная запись не требуются.", 12f, muted).apply { setPadding(0, 0, 0, dp(18)) })
        val identity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(34,37,39), Color.rgb(17,19,20))).apply {
                cornerRadius = dp(24).toFloat(); setStroke(dp(1), Color.argb(48,255,255,255))
            }
            addView(label("VOX / LOCAL ID", 10f, muted, true))
            addView(label(localId, 20f, white, true).apply { setPadding(0, dp(12), 0, dp(12)) })
            addView(label("Идентификатор хранится в локальных настройках приложения.", 11f, muted))
        }
        body.addView(identity, fullLp(bottom = 12))
        val tenure = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(22,255,255,255), Color.argb(5,255,255,255))).apply {
                cornerRadius = dp(24).toFloat(); setStroke(dp(1), Color.argb(38,255,255,255))
            }
            addView(label("ВОЗРАСТ ПРОФИЛЯ", 10f, muted, true))
            addView(label(years.toString(), 46f, white, true).apply { setPadding(0, dp(8), 0, 0) })
            addView(label(if (years > 0) "лет с VOX · ещё $remainingDays дней" else if (days == 1L) "день с VOX" else "$days дней с VOX", 13f, muted).apply { setPadding(0, dp(2), 0, dp(8)) })
            val progress = android.widget.ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 365
                this.progress = (days % 365L).toInt()
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(35,255,255,255))
            }
            addView(progress, LinearLayout.LayoutParams(-1, dp(4)))
            addView(label("Локальная история профиля не зависит от облачных сервисов.", 11f, muted).apply { setPadding(0, dp(12), 0, 0) })
        }
        body.addView(tenure, fullLp(bottom = 12))
        body.addView(actionChip("СКОПИРОВАТЬ LOCAL ID") {
            try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("VOX Local ID", localId))
                setStatus("Local ID скопирован")
            } catch (_: Exception) { setStatus("Не удалось скопировать Local ID") }
        }, fullLp(bottom = 8))
        body.addView(label("VOX не запрашивает банковские данные и не создаёт платёжный профиль.", 11f, muted).apply { setPadding(dp(2), dp(8), dp(2), dp(16)) })
        animateScreen()
    }

    private fun showSettings() {
        currentTab = "settings"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("НАСТРОЙКИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(10)) })
        body.addView(label("Настройки VOX", 29f, white, true).apply { setPadding(0, 0, 0, dp(16)) })
        body.addView(card().apply {
            addView(label("ПЕРСОНАЛИЗАЦИЯ", 9f, muted, true))
            addView(label("Стили", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Обои из галереи, цвета сообщений, акцент и прозрачность.", 12f, muted))
            setOnClickListener { nativeBackStack.add("settings"); showStyles() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("КАСТОМИЗАЦИЯ", 9f, muted, true))
            addView(label("Интерфейс", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            setOnClickListener { nativeBackStack.add("settings"); showInterfaceCustomization() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ОБЩЕНИЕ С VOX", 9f, muted, true))
            addView(label("Характер и стиль ответов", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Режим собеседника, тон, мат и длина ответов.", 12f, muted))
            setOnClickListener { nativeBackStack.add("settings"); showAiPersonalitySettings() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ЛОКАЛЬНЫЙ ИИ", 9f, muted, true))
            addView(label("Модели на телефоне", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Выбери модель от компактной до мощной. Скачивание запускается отдельно после выбора.", 12f, muted))
            setOnClickListener { nativeBackStack.add("settings"); showLocalModels() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ГОЛОС", 9f, muted, true))
            addView(label("Голос и озвучка", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Выбор системного голоса и проверка звучания.", 12f, muted))
            setOnClickListener { nativeBackStack.add("settings"); showVoiceSettings() }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 10))
        body.addView(card().apply {
            addView(label("ПОИСК", 9f, muted, true))
            addView(label("Поиск по всей истории", 17f, white, true).apply { setPadding(0, dp(6), 0, dp(5)) })
            addView(label("Найди сообщения во всех чатах и записи команд на этом телефоне.", 12f, muted))
            setOnClickListener { nativeBackStack.add("settings"); showHistorySearch() }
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
            rootView.background = if (voxBootInProgress) android.graphics.drawable.ColorDrawable(Color.BLACK) else selectedBackdrop()
            invalidateLiquidGlassBackdrop()
            rootView.invalidate()
            // WebView transparency exposes the selected native backdrop on all screens.
            if (webUiReady) voxWebView?.evaluateJavascript("voxBackdropChanged()", null)
        }
        val palette = giftPalettes().firstOrNull { it.name == (prefs.getString("interface_backdrop","Onyx Black") ?: "Onyx Black") } ?: giftPalettes().first()
        // Keep both system bars transparent so the selected wallpaper continues
        // behind the status/navigation areas instead of leaving a solid color strip.
        window.statusBarColor = if (voxBootInProgress) Color.BLACK else Color.TRANSPARENT
        window.navigationBarColor = if (voxBootInProgress) Color.BLACK else Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
    }

    private fun showInterfaceCustomization() {
        currentTab = "customization"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("КАСТОМИЗАЦИЯ · ИНТЕРФЕЙС", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        body.addView(label("Оформление", 28f, white, true).apply { setPadding(0, 0, 0, dp(8)) })
        val selected = prefs.getString("interface_backdrop", "Onyx Black") ?: "Onyx Black"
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
                    prefs.edit().putString("interface_backdrop", palette.name).apply()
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
        body.addView(dividerLine(), fullLp(top = 12, bottom = 12))
        body.addView(label("КАСТОМИЗАЦИЯ ОСТРОВКА", 10f, accent, true).apply { setPadding(0, dp(6), 0, dp(8)) })
        val islandPrefs = IslandPrefs(this)
        var islandConfig = islandPrefs.load()
        fun saveIslandConfig(next: IslandConfig) {
            islandConfig = next
            islandPrefs.save(next)
            try { startService(Intent(this@MainActivity, FloatingService::class.java).setAction(FloatingService.ACTION_APPEARANCE_CHANGED)) } catch (_: Exception) { }
        }
        val islandStyles = listOf(
            "Матовое стекло" to IslandStyle.MATTE_GLASS,
            "Прозрачное стекло" to IslandStyle.TRANSPARENT_GLASS,
            "Искажённое стекло" to IslandStyle.DISTORTED_GLASS,
            "Liquid Glass" to IslandStyle.LIQUID_GLASS,
            "Тонированное стекло" to IslandStyle.TINTED_GLASS,
            "Классическое стекло" to IslandStyle.CLASSIC_GLASS
        )
        body.addView(label("Тип стекла", 12f, muted).apply { setPadding(0, dp(4), 0, dp(4)) })
        val islandStylePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, islandStyles.map { it.first })
            val selectedIndex = islandStyles.indexOfFirst { it.second == islandConfig.style }
                .let { if (it >= 0) it else if (islandConfig.style == IslandStyle.APPLE_GLASS) 3 else 5 }
            setSelection(selectedIndex)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (islandConfig.style != islandStyles[position].second) saveIslandConfig(islandConfig.copy(style = islandStyles[position].second))
                }
            }
        }
        body.addView(islandStylePicker, fullLp(bottom = 8))
        fun islandToggle(title: String, checked: Boolean, change: (Boolean) -> IslandConfig) {
            body.addView(VOXToggle(this).apply {
                text = title
                setTextColor(white)
                isChecked = checked
                setOnCheckedChangeListener { _, value -> saveIslandConfig(change(value)) }
            }, fullLp(bottom = 5))
        }
        islandToggle("Световая окантовка", islandConfig.thinkingBorderEnabled) { islandConfig.copy(thinkingBorderEnabled = it) }
        islandToggle("Радужная окантовка", islandConfig.rainbowEdgeEnabled) { islandConfig.copy(rainbowEdgeEnabled = it) }
        islandToggle("Цветная окантовка во время разговора", islandConfig.conversationColorEnabled) { islandConfig.copy(conversationColorEnabled = it) }
        islandToggle("Радужное кольцо вокруг логотипа", islandConfig.pixelOrbitEnabled) { islandConfig.copy(pixelOrbitEnabled = it) }
        islandToggle("Падающий снег на островке", islandConfig.holidaySnowEnabled) { islandConfig.copy(holidaySnowEnabled = it) }
        islandToggle("Праздничные огни", islandConfig.holidayGarlandEnabled) { islandConfig.copy(holidayGarlandEnabled = it) }
        islandToggle("Праздничные искры", islandConfig.holidaySparklesEnabled) { islandConfig.copy(holidaySparklesEnabled = it) }
        fun islandSlider(title: String, min: Int, max: Int, current: Int, update: (Int) -> IslandConfig) {
            val valueLabel = label(title + ": " + current, 12f, muted)
            body.addView(valueLabel, fullLp(top = 5, bottom = 2))
            body.addView(SeekBar(this).apply {
                this.max = max - min
                progress = current.coerceIn(min, max) - min
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                thumbTintList = android.content.res.ColorStateList.valueOf(white)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        val actual = value + min
                        valueLabel.text = title + ": " + actual
                        if (fromUser) saveIslandConfig(update(actual))
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }, fullLp(bottom = 5))
        }
        islandSlider("Прозрачность", 45, 230, islandConfig.glassOpacity) { islandConfig.copy(glassOpacity = it) }
        islandSlider("Интенсивность свечения", 0, 100, islandConfig.glowIntensity) { islandConfig.copy(glowIntensity = it) }
        islandSlider("Скорость анимации", 30, 250, islandConfig.animationSpeed) { islandConfig.copy(animationSpeed = it) }
        islandSlider("Интенсивность снега", 5, 100, islandConfig.holidaySnowIntensity) { islandConfig.copy(holidaySnowIntensity = it) }
        islandSlider("Скорость падения снега", 30, 250, islandConfig.holidaySnowSpeed) { islandConfig.copy(holidaySnowSpeed = it) }
        body.addView(dividerLine(), fullLp(top = 12, bottom = 12))
        body.addView(label("СНЕГОПАД", 10f, accent, true).apply { setPadding(0, dp(6), 0, dp(8)) })
        val snowSwitch = VOXToggle(this).apply {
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
        animateScreen()
    }

    private data class SnowFlake(var x: Float, var y: Float, var vx: Float, var vy: Float, var phase: Float, var radius: Float)
    private data class SnowGrain(var x: Float, var y: Float, var vx: Float, var vy: Float, var radius: Float)
    private data class SnowDebris(var x: Float, var y: Float, var vx: Float, var vy: Float, var radius: Float, var rotation: Float, var spin: Float, var life: Float)

    private inner class SnowOverlay(context: Context) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val flakes = mutableListOf<SnowFlake>()
        private val groundSnow = ArrayList<SnowGrain>(320)
        private val debris = ArrayList<SnowDebris>(64)
        private var groundSnowScattering = false
        private var lastFrame = 0L
        private var randomSeed = 9173
        private var contactCharge = 0f
        private var sweepX = -1f
        private var removalAnimator: android.animation.ValueAnimator? = null
        private var tiltX = 0f
        private var tiltY = 0f
        private var shakeCleared = false
        private var groundSnowWidth = 0
        private var groundSnowHeight = 0
        private val bankPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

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
            groundSnow.clear()
            groundSnowWidth = 0
            groundSnowHeight = 0
            debris.clear()
            groundSnowScattering = false
            lastFrame = 0L
            contactCharge = 0f
            shakeCleared = false
            invalidate()
        }

        fun setDeviceMotion(x: Float, y: Float, impulseX: Float = 0f, impulseY: Float = 0f) {
            tiltX = x.coerceIn(-1f, 1f)
            tiltY = y.coerceIn(-1f, 1f)
            // Device tilt acts on the settled granular layer, not falling flakes.
        }

        fun scatterAccumulatedSnow(shakeX: Float, shakeY: Float) {
            val level = prefs.getInt("snow_accumulation", 0).coerceIn(0, 100)
            if (level <= 0 || width <= 0 || height <= 0 || groundSnowScattering) return
            ensureGroundSnow(level)
            if (groundSnow.isEmpty()) return
            groundSnowScattering = true
            removalAnimator?.cancel()
            removalAnimator = null
            sweepX = -1f
            snowMachineButton?.translationX = 0f
            val impulseX = shakeX.coerceIn(-1f, 1f)
            val impulseY = shakeY.coerceIn(-1f, 1f)
            groundSnow.forEach { grain ->
                grain.vx = (grain.vx * 1.4f + impulseX * (190f + randomUnit() * 150f) +
                    (randomUnit() - 0.5f) * 100f).coerceIn(-420f, 420f)
                grain.vy = (-95f - randomUnit() * 170f + impulseY * 120f).coerceIn(-320f, 180f)
            }
            prefs.edit().putInt("snow_accumulation", 0).apply()
            contactCharge = 0f
            invalidate()
        }

        fun releaseAccumulatedSnow(shakeX: Float, shakeY: Float) {
            val level = prefs.getInt("snow_accumulation", 0).coerceIn(0, 100)
            if (level <= 0 || width <= 0 || height <= 0 || debris.isNotEmpty()) return
            val density = resources.displayMetrics.density
            val amount = (24 + level * 0.42f).toInt().coerceIn(24, 64)
            val base = height * (0.004f + level / 100f * 0.12f)
            val center = width * 0.5f
            debris.clear()
            repeat(amount) {
                val x = randomUnit() * width
                val ratio = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                val surfaceFactor = 0.78f + kotlin.math.sin(ratio * Math.PI.toFloat() * 2f) * 0.14f
                val y = height - base * surfaceFactor - randomUnit() * dp(5)
                val outward = if (x < center) -1f else 1f
                val radius = (1.1f + randomUnit() * 3.8f) * density
                val impulse = 55f + randomUnit() * 115f
                debris.add(
                    SnowDebris(
                        x = x,
                        y = y,
                        vx = outward * (18f + randomUnit() * 48f) * density + shakeX * impulse * density,
                        vy = -(35f + randomUnit() * 105f) * density - kotlin.math.abs(shakeY) * 24f * density,
                        radius = radius,
                        rotation = randomUnit() * 360f,
                        spin = (randomUnit() - 0.5f) * 420f,
                        life = 1.8f + randomUnit() * 1.1f
                    )
                )
            }
            prefs.edit().putInt("snow_accumulation", 0).apply()
            contactCharge = 0f
            removalAnimator?.cancel()
            sweepX = -1f
            snowMachineButton?.translationX = 0f
            invalidate()
        }

        private fun snowSurfaceY(x: Float, level: Int): Float {
            val base = height * (.004f + level.coerceIn(0, 100) / 100f * .12f)
            val ratio = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
            val broadWave = kotlin.math.sin(ratio * Math.PI.toFloat() * 2f) * .11f
            val fineWave = kotlin.math.sin(ratio * Math.PI.toFloat() * 6f + .7f) * .025f
            // Screen-space gravity changes the bank's slope instead of pinning loose grains
            // against the left/right edge of the overlay.
            val tiltSlope = tiltX.coerceIn(-1f, 1f) * (ratio - .5f) * .22f
            val depthFactor = (.80f + broadWave + fineWave + tiltSlope).coerceIn(.52f, 1.08f)
            return height - base * depthFactor
        }

        private fun drawSnowBank(canvas: android.graphics.Canvas, level: Int) {
            if (level <= 0 || width <= 0 || height <= 0) return
            val step = dp(5).coerceAtLeast(2)
            val path = android.graphics.Path()
            path.moveTo(0f, height.toFloat())
            path.lineTo(0f, snowSurfaceY(0f, level))
            var x = step
            while (x < width) {
                path.lineTo(x.toFloat(), snowSurfaceY(x.toFloat(), level))
                x += step
            }
            path.lineTo(width.toFloat(), snowSurfaceY(width.toFloat(), level))
            path.lineTo(width.toFloat(), height.toFloat())
            path.close()
            val top = snowSurfaceY(width * .5f, level)
            bankPaint.style = android.graphics.Paint.Style.FILL
            bankPaint.shader = android.graphics.LinearGradient(
                0f, top, 0f, height.toFloat(),
                Color.rgb(249, 252, 255), Color.rgb(224, 234, 243),
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, bankPaint)
            bankPaint.shader = null
        }

        private fun ensureGroundSnow(level: Int) {
            if (width <= 0 || height <= 0 || level <= 0 || groundSnowScattering) return
            // The continuous, naturally uneven bank is the collision/rendering surface.
            // These grains add a restrained granular texture; they no longer simulate as
            // independent rigid particles that can jam against the screen boundaries.
            if (groundSnowWidth != width || groundSnowHeight != height) {
                groundSnow.clear()
                groundSnowWidth = width
                groundSnowHeight = height
            }
            val target = (level * 18).coerceIn(36, 1800)
            while (groundSnow.size < target) {
                val x = dp(2).toFloat() + randomUnit() * (width - dp(4)).coerceAtLeast(1).toFloat()
                val surface = snowSurfaceY(x, level)
                val depth = (height - surface).coerceAtLeast(dp(2).toFloat())
                val y = surface + randomUnit() * depth
                val radius = (.45f + randomUnit() * .75f) * resources.displayMetrics.density
                groundSnow.add(SnowGrain(x, y, 0f, 0f, radius))
            }
            while (groundSnow.size > target) groundSnow.removeAt(groundSnow.lastIndex)
            groundSnow.forEach { grain ->
                val surface = snowSurfaceY(grain.x, level)
                if (grain.y < surface + grain.radius) grain.y = surface + grain.radius
                if (grain.y > height - grain.radius) grain.y = height - grain.radius
            }
        }

        fun startSnowRemoval() {
            if (removalAnimator?.isRunning == true) return
            if (prefs.getInt("snow_accumulation", 0) <= 0 && groundSnow.isEmpty()) {
                setStatus("Снег уже чистый")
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
                        groundSnow.clear()
                        groundSnowScattering = false
                        // Keep falling flakes alive; only every accumulated snow grain is cleared.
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
            // Velocities are stored in dp/s and converted to screen pixels exactly once in onDraw.
            return SnowFlake(randomUnit()*w, -randomUnit()*h, (randomUnit()-.5f)*18f, 28f+randomUnit()*34f, randomUnit()*6.28f, size*(.45f+randomUnit()*.9f))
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
            paint.color = Color.rgb(245, 250, 255)
            paint.style = android.graphics.Paint.Style.FILL

            flakes.forEachIndexed { index, flake ->
                flake.phase += dt * (1.2f + index%5*.18f)
                // Downward gravity is always present. Tilt only adds horizontal drift,
                // so a sideways/upside-down phone cannot make flakes float upward.
                flake.vx = (flake.vx + tiltX * 38f * dt).coerceIn(-95f, 95f)
                flake.vy = (flake.vy + 105f * dt).coerceIn(38f, 135f)
                val damping = (1f - 0.10f * dt).coerceAtLeast(0f)
                flake.vx *= damping
                flake.x += (flake.vx + kotlin.math.sin(flake.phase)*9f) * dt * speed * density
                flake.y += flake.vy * dt * speed * density

                if (flake.x < -20f || flake.x > width+20f) {
                    if (flake.x < -20f) flake.x = width + flake.radius
                    else flake.x = -flake.radius
                } else {
                    val surfaceY = snowSurfaceY(flake.x, level)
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
                        flake.x = randomUnit() * width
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

            if (level > 0 && !groundSnowScattering) {
                ensureGroundSnow(level)
                drawSnowBank(canvas, level)
            }
            if (groundSnow.isNotEmpty()) {
                val iterator = groundSnow.iterator()
                val baseForGrains = height * (.004f + level / 100f * .12f)
                while (iterator.hasNext()) {
                    val grain = iterator.next()
                    if (groundSnowScattering) {
                        grain.vy += 520f * density * dt
                        grain.vx *= (1f - 0.10f * dt).coerceAtLeast(0f)
                        grain.vy *= (1f - 0.035f * dt).coerceAtLeast(0f)
                        grain.x += grain.vx * dt
                        grain.y += grain.vy * dt
                        if (grain.x < -dp(24) || grain.x > width + dp(24) ||
                            grain.y > height + dp(24) || grain.y < -dp(90)) {
                            iterator.remove()
                            continue
                        }
                    } else {
                        // Resting grains are surface texture, not free rigid bodies:
                        // the bank's continuous contour responds to tilt without edge-jamming.
                        val surface = snowSurfaceY(grain.x, level)
                        if (grain.y < surface + grain.radius) grain.y = surface + grain.radius
                        if (grain.y > height - grain.radius) grain.y = height - grain.radius
                    }
                    paint.style = android.graphics.Paint.Style.FILL
                    paint.color = Color.rgb(250, 253, 255)
                    canvas.drawCircle(grain.x, grain.y, grain.radius, paint)
                }
                if (groundSnowScattering && groundSnow.isEmpty()) groundSnowScattering = false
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
            if (debris.isNotEmpty()) {
                canvas.save()
                // Canvas is clipped to the overlay bounds: fragments visibly leave the panel
                // and disappear only after falling beyond its edge.
                paint.style = android.graphics.Paint.Style.FILL
                val iterator = debris.iterator()
                while (iterator.hasNext()) {
                    val bit = iterator.next()
                    bit.life -= dt
                    bit.vy += 520f * density * dt
                    bit.vx *= (1f - 0.16f * dt).coerceAtLeast(0f)
                    bit.x += bit.vx * dt
                    bit.y += bit.vy * dt
                    bit.rotation += bit.spin * dt
                    if (bit.life <= 0f || bit.y - bit.radius > height + dp(12) ||
                        bit.x < -dp(30) || bit.x > width + dp(30)) {
                        iterator.remove()
                        continue
                    }
                    paint.color = Color.rgb(250, 253, 255)
                    canvas.save()
                    canvas.rotate(bit.rotation, bit.x, bit.y)
                    canvas.drawCircle(bit.x, bit.y, bit.radius, paint)
                    canvas.drawCircle(bit.x - bit.radius * 0.55f, bit.y - bit.radius * 0.25f, bit.radius * 0.58f, paint)
                    canvas.drawCircle(bit.x + bit.radius * 0.48f, bit.y - bit.radius * 0.18f, bit.radius * 0.46f, paint)
                    canvas.restore()
                }
                canvas.restore()
            }
            postInvalidateOnAnimation()
        }
    }

    private fun dividerLine(): View = View(this).apply { setBackgroundColor(Color.argb(55,255,255,255)) }

    private fun showVoiceSettings() {
        currentTab = "voice"
        updateSnowControls()
        showNativeContent()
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

    private fun showCreateWorkspace() {
        currentTab = "create_workspace"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(label("ИНСТРУМЕНТЫ VOX", 10f, accent, true).apply { setPadding(0, dp(4), 0, dp(7)) })
        body.addView(label("Создать", 29f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Создавай собственные команды и автоматизации. Все данные хранятся локально.", 12f, muted).apply {
            setPadding(0, 0, 0, dp(17))
        })
        body.addView(card().apply {
            addView(label("НОВАЯ ЦЕПОЧКА", 9f, accent, true))
            addView(label("Сценарий из нескольких действий", 16f, white, true).apply { setPadding(0, dp(5), 0, dp(4)) })
            addView(label("Объедини команды VOX в последовательную автоматизацию.", 11f, muted))
            setOnClickListener { buildChainEditor(null) }
            isClickable = true
            isFocusable = true
        }, fullLp(bottom = 13))
        body.addView(label("СОБСТВЕННАЯ КОМАНДА", 10f, accent, true).apply { setPadding(0, 0, 0, dp(8)) })
        val phrase = EditText(this).apply {
            hint = "Например: открой рабочее"
            setSingleLine(true); setTextColor(white); setHintTextColor(muted)
            background = glass(16); setPadding(dp(13), dp(13), dp(13), dp(13))
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Открыть приложение", "Открыть Wi-Fi", "Открыть настройки", "Поставить будильник"))
        }
        val payload = EditText(this).apply {
            hint = "Приложение или время, например Telegram / 07:30"
            setSingleLine(true); setTextColor(white); setHintTextColor(muted)
            background = glass(16); setPadding(dp(13), dp(13), dp(13), dp(13))
        }
        body.addView(label("ФРАЗА ДЛЯ АКТИВАЦИИ", 10f, muted, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(phrase, fullLp(bottom = 12))
        body.addView(label("ДЕЙСТВИЕ", 10f, muted, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(spinner, fullLp(bottom = 12))
        body.addView(label("ПАРАМЕТР ДЕЙСТВИЯ", 10f, muted, true).apply { setPadding(0, 0, 0, dp(6)) })
        body.addView(payload, fullLp(bottom = 15))
        body.addView(actionChip("СОХРАНИТЬ КОМАНДУ") {
            val p = phrase.text.toString().trim()
            val v = payload.text.toString().trim()
            if (p.length < 2) { phrase.error = "Напиши фразу для команды"; return@actionChip }
            val kind = when (spinner.selectedItemPosition) { 0 -> "app"; 1 -> "wifi"; 2 -> "settings"; else -> "alarm" }
            if ((kind == "app" || kind == "alarm") && v.isBlank()) {
                payload.error = "Укажи приложение или время"
                return@actionChip
            }
            val arr = loadCommands()
            arr.put(JSONObject().put("phrase", p).put("type", kind).put("value", v))
            prefs.edit().putString("custom_commands", arr.toString()).apply()
            setStatus("Команда сохранена на телефоне")
            Toast.makeText(this, "Команда сохранена", Toast.LENGTH_SHORT).show()
            phrase.text.clear()
            payload.text.clear()
        }, fullLp(bottom = 10))
        animateScreen()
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
                val serviceIntent = Intent(this, FloatingService::class.java)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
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
            AlertDialog.Builder(this)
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
            AlertDialog.Builder(this)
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
            val callback = Intent(this, MainActivity::class.java)
                .setAction("com.botcore.vox.ROLLBACK_RESULT")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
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
        if (requestCode == 735) {
            val callback = webFileCallback
            webFileCallback = null
            callback?.onReceiveValue(if (resultCode == RESULT_OK) data?.data?.let { arrayOf(it) } else null)
            return
        }
        if (requestCode == 910 && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                try {
                    val grantFlags = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
                    if (grantFlags == 0) throw SecurityException("Галерея не выдала разрешение на чтение")
                    contentResolver.takePersistableUriPermission(uri, grantFlags)
                    prefs.edit().putString("style_wallpaper_uri", uri.toString()).apply()
                    applyBackdrop()
                    if (currentTab == "styles") showStyles()
                    setStatus("Обои обновлены")
                } catch (_: Exception) { setStatus("Не удалось сохранить доступ к изображению") }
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
        webAppendMessage(role, text)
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

    private fun deleteChat(id: String) {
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
        chatDrawer?.dismiss()
        showChatDrawer()
    }

    private fun openChat(id: String) {
        if (currentTab != "conversation") nativeBackStack.add(currentTab)
        prefs.edit().putString("current_chat_id", id).apply()
        showingChatId = id
        showConversation()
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
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Удалить чат?")
                        .setMessage("Диалог «${chat.optString("title", "Новый чат")}» будет удалён без возможности восстановления.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            item.animate().cancel()
                            item.animate().alpha(0f).translationX(-dp(26).toFloat()).scaleY(0.82f)
                                .setDuration(220L)
                                .setInterpolator(android.view.animation.AccelerateInterpolator())
                                .withEndAction { deleteChat(id) }
                                .start()
                        }
                        .show()
                }
            }, LinearLayout.LayoutParams(dp(38), dp(48)))
            panel.addView(item, fullLp(bottom = 3))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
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
            showAtLocation(window.decorView, Gravity.START or Gravity.TOP, dp(8), dp(30))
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
        prefs.edit().putString("history", (line + "\n" + old).lines().take(5000).joinToString("\n")).apply()
        prefs.edit().putString("last_transcript", "«$command»").apply()
    }

    private fun setStatus(value: String) {
        statusText = value
        statusView?.text = value
        if (webUiReady) voxWebView?.evaluateJavascript("voxToast(${JSONObject.quote(value)})", null)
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
        } else if (requestCode == 812) {
            val pending = prefs.getString("vox_pending_contact_command", null)
            prefs.edit().remove("vox_pending_contact_command").apply()
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && !pending.isNullOrBlank()) {
                execute(pending)
            } else setStatus("Доступ к контактам не предоставлен")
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
        snowSensorManager?.unregisterListener(snowShakeListener)
        snowSensorRegistered = false
        snowSensorManager = null
        snowOverlay = null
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

    private fun solidGlass(radius: Int): android.graphics.drawable.Drawable =
        object : android.graphics.drawable.Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
            private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(0.7f).toFloat(); color = Color.argb(24, 244, 250, 255) }
            private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = Color.argb(58, 255, 255, 255) }
            private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = Color.argb(30, 0, 0, 0) }
            private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun draw(canvas: Canvas) {
                val rect = android.graphics.RectF(bounds).apply { inset(0.5f, 0.5f) }
                if (rect.width() <= 0f || rect.height() <= 0f) return
                val r = dp(radius).toFloat().coerceAtMost(rect.height() / 2f)
                fillPaint.shader = android.graphics.LinearGradient(rect.left, rect.top, rect.right, rect.bottom, intArrayOf(Color.argb(31, 246, 252, 255), Color.argb(12, 176, 205, 218), Color.argb(20, 232, 244, 250), Color.argb(9, 135, 174, 190)), floatArrayOf(0f, .38f, .72f, 1f), android.graphics.Shader.TileMode.CLAMP)
                borderPaint.shader = android.graphics.LinearGradient(rect.left, rect.top, rect.right, rect.bottom, intArrayOf(Color.argb(76, 110, 211, 255), Color.argb(54, 248, 252, 255), Color.argb(42, 255, 184, 137), Color.argb(58, 135, 203, 242)), floatArrayOf(0f, .34f, .68f, 1f), android.graphics.Shader.TileMode.CLAMP)
                sheenPaint.shader = android.graphics.RadialGradient(rect.left + rect.width() * .24f, rect.top + rect.height() * .04f, rect.width() * .92f, intArrayOf(Color.argb(34, 255, 255, 255), Color.argb(0, 255, 255, 255)), null, android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rect, r, r, fillPaint)
                val save = canvas.save()
                val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawRoundRect(rect, r, r, sheenPaint)
                canvas.drawLine(rect.left + r * .42f, rect.top + dp(1), rect.right - r * .42f, rect.top + dp(1), highlightPaint)
                canvas.drawLine(rect.left + r * .42f, rect.bottom - dp(1), rect.right - r * .42f, rect.bottom - dp(1), shadePaint)
                canvas.restoreToCount(save)
                canvas.drawRoundRect(rect, r, r, borderPaint)
                val inner = android.graphics.RectF(rect).apply { inset(dp(1).toFloat(), dp(1).toFloat()) }
                if (inner.width() > 0f && inner.height() > 0f) canvas.drawRoundRect(inner, (r - dp(1)).coerceAtLeast(0f), (r - dp(1)).coerceAtLeast(0f), innerRimPaint)
                fillPaint.shader = null; borderPaint.shader = null; sheenPaint.shader = null
            }
            override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; borderPaint.alpha = alpha; innerRimPaint.alpha = alpha; highlightPaint.alpha = alpha; shadePaint.alpha = alpha; sheenPaint.alpha = alpha; invalidateSelf() }
            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { fillPaint.colorFilter = colorFilter; borderPaint.colorFilter = colorFilter; innerRimPaint.colorFilter = colorFilter; highlightPaint.colorFilter = colorFilter; shadePaint.colorFilter = colorFilter; sheenPaint.colorFilter = colorFilter; invalidateSelf() }
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }

    private fun glassCircle(fillAlpha: Int = 18, borderAlpha: Int = 38): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.argb(fillAlpha, 255, 255, 255))
        setStroke(dp(1), Color.argb(borderAlpha, 255, 255, 255))
    }

    private fun chatDrawerGlass(radius: Int): GradientDrawable = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(
            Color.argb(226, 20, 22, 29),
            Color.argb(218, 25, 28, 36),
            Color.argb(232, 13, 15, 22)
        )
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(48, 235, 242, 247))
    }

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

    private fun liquidGlassSurface(radius: Int): GradientDrawable = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(
            Color.argb(82, 238, 246, 250),
            Color.argb(44, 128, 148, 160),
            Color.argb(25, 44, 52, 58),
            Color.argb(38, 178, 196, 205)
        )
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(78, 238, 248, 252))
    }

    private fun glass(radius: Int): android.graphics.drawable.Drawable {
        if (nativeScroll?.visibility == View.VISIBLE) return nativeGlass(radius)
        return GradientDrawable().apply {
            orientation = GradientDrawable.Orientation.TL_BR
            colors = intArrayOf(Color.argb(32, 255, 255, 255), Color.argb(15, 220, 228, 232), Color.argb(8, 150, 160, 168))
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), Color.argb(34, 230, 238, 242))
        }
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