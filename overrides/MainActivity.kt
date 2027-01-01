package com.botcore.vox

import android.Manifest
import android.app.Activity
import com.botcore.vox.VoxControls.Icon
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
    private val muted = Color.rgb(181, 188, 198)
    private val accent: Int
        get() = prefs.getInt("style_accent", Color.rgb(170, 207, 207))
    private var controlCache: Pair<Int,VoxControls>? = null
    private val controls: VoxControls
        get() {
            val color = accent
            controlCache?.let { if (it.first == color) return it.second }
            return VoxControls(this,color).also { controlCache = color to it }
        }
    private lateinit var body: LinearLayout
    private lateinit var rootView: LinearLayout
    private lateinit var pageHeader: LinearLayout
    private lateinit var pageTitleView: TextView
    private var trayVisible = false
    private var visibleScreen = "conversation"
    private val scrollPositions = mutableMapOf<String, Int>()
    private var pendingRestore: String? = null
    private var formPhrase = ""
    private var formPayload = ""
    private var formAction = 0
    private var historyQuery = ""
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
        // The APK can be several MB. Never copy or parse it on the first frame.
        Thread({ ensureBundledRollbackBackup() }, "VOX-Backup").start()
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { splash -> splash.remove() }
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
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                // adjustResize already removes the IME on some releases.
                val resized = (window.decorView.height - view.height).coerceAtLeast(0)
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom - resized))
            } else {
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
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
                syncScreen()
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
            setPadding(0, 0, 0, 0)
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            clipToOutline = false
            elevation = 0f
            visibility = View.GONE
        }
        // Header and body scroll together, so large type and the keyboard never trap a form.
        pageTitleView = label("", 21f, white, true).apply {
            includeFontPadding = true
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        pageHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            addView(controls.iconButton(Icon.BACK, "Назад") { onBackPressed() }, LinearLayout.LayoutParams(dp(48),dp(48)))
            addView(pageTitleView, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(16) })
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            isFocusableInTouchMode = true
            setPadding(dp(16), dp(4), dp(16), dp(22))
        }
        pageScroll.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(pageHeader, fullLp())
            addView(body, fullLp())
        }, ViewGroup.LayoutParams(-1, -2))
        nativeScroll = pageScroll
        pageScroll.setOnScrollChangeListener { _, _, y, _, _ ->
            scrollPositions[visibleScreen] = y
            invalidateLiquidGlassBackdrop()
        }
        frame.addView(pageScroll, FrameLayout.LayoutParams(-1, -1))
        frame.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) layoutNativePage()
        }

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

    private fun layoutNativePage() {
        val scroll = nativeScroll ?: return
        val frame = scroll.parent as? FrameLayout ?: return
        val params = scroll.layoutParams as FrameLayout.LayoutParams
        val inset = ((frame.width - dp(720)) / 2).coerceAtLeast(0)
        params.leftMargin = inset
        params.rightMargin = inset
        params.topMargin = 0
        params.bottomMargin = dp(if (trayVisible) 158 else 90)
        scroll.layoutParams = params
    }

    private fun syncScreen() {
        if (!webUiReady) return
        val active = currentTab != "conversation" && currentTab != "home"
        voxWebView?.evaluateJavascript("voxSetNativeScreen($active, " + JSONObject.quote(currentTab) + ")", null)
    }

    private fun showNativeContent() {
        if (visibleScreen != currentTab) clearFeedback.run()
        val same = visibleScreen == currentTab
        val y = if (same || pendingRestore == currentTab) scrollPositions[currentTab] ?: 0 else 0
        pendingRestore = null
        visibleScreen = currentTab
        val screen = currentTab
        trayVisible = false
        syncScreen()
        layoutNativePage()
        pageHeader.visibility = View.VISIBLE
        pageTitleView.text = nativePageTitle(screen)
        applyTypography(pageTitleView)
        val density = if (screen.startsWith("chain") || screen == "action_chains")
            prefs.getInt("chain_window_dim", 78).coerceIn(40, 95) else 92
        nativeScroll?.let { scroll ->
            (scroll.parent as? FrameLayout)?.setBackgroundColor(Color.argb(density * 255 / 100, 16, 18, 22))
            scroll.isVerticalFadingEdgeEnabled = true
            scroll.setFadingEdgeLength(dp(14))
            scroll.visibility = View.VISIBLE
            body.requestFocus()
            scroll.post {
                if (currentTab == screen) scroll.scrollTo(0, y)
            }
        }
    }

    private fun nativePageTitle(tab: String): String = when (tab) {
        "options" -> "Настройки"
        "action_chains" -> "Цепи"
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
        val page = if (currentTab == "home") "conversation" else currentTab
        if (nativeBackStack.lastOrNull() != page) nativeBackStack.add(page)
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
        // Switching between siblings in «Ещё» should never build a loop.
        if (tab in setOf("options", "action_chains", "create_workspace")) {
            while (nativeBackStack.lastOrNull() !in listOf(null, "conversation", "commands", "plans", "smart_planner")) {
                nativeBackStack.removeAt(nativeBackStack.lastIndex)
            }
            if (currentTab in setOf("home", "conversation", "commands", "plans", "smart_planner")) pushCurrentNativeScreen()
        } else if (currentTab != tab) pushCurrentNativeScreen()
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
                pendingRestore = previous
                showNativeTab(previous)
                return
            }
        }
        showConversation()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (webUiReady) {
            voxWebView?.evaluateJavascript("typeof voxHandleBack === 'function' && voxHandleBack()") {
                if (it != "true" && !isFinishing && !isDestroyed) finishBackNavigation()
            }
        } else finishBackNavigation()
    }

    @Suppress("DEPRECATION")
    private fun finishBackNavigation() {
        if (nativeScroll?.visibility == View.VISIBLE || nativeBackStack.isNotEmpty()) handleNativeBack()
        else super.onBackPressed()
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
        settingSection("Помощник") {
            addView(settingAction("Личность VOX", "Стиль общения и инструкции") { openOptionsChild { showAiPersonalitySettings() } })
            addView(settingAction("Голос и озвучка") { openOptionsChild { showVoiceSettings() } })
            addView(settingAction("Библиотека ИИ", "Модели на устройстве") { openOptionsChild { showLocalModels() } })
        }
        settingSection("Внешний вид") {
            addView(settingAction("Оформление", "Обои, сообщения и цвет акцента") { openOptionsChild { showStyles() } })
            addView(settingAction("Настройки интерфейса", "Палитры, шрифты и эффекты") { openOptionsChild { showInterfaceCustomization() } })
            addView(settingAction("Кнопки на экране") { openOptionsChild { showButtonCustomization() } })
        }
        settingSection("Данные и приложение") {
            addView(settingAction("История", "Сохранённые чаты и выполненные команды") { openOptionsChild { showHistory() } })
            addView(settingAction("Поиск по истории") { openOptionsChild { showHistorySearch() } })
            addView(settingAction("Настройки VOX", "Профиль, обновления и обслуживание") { openOptionsChild { showSettings() } })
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
                    .put("active", !trash && item.optString("id") == prefs.getString("current_chat_id", ""))
                    .put("updated", item.optLong("updated", 0L)))
            }
        }.toString()
    }

    private fun softDeleteChat(id: String) = softDeleteChats(setOf(id))

    private fun softDeleteChats(ids: Set<String>) {
        val all = loadChats()
        val trash = loadChatTrash()
        val kept = JSONArray()
        var removed = false
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("id") in ids) {
                trash.put(item)
                removed = true
            } else kept.put(item)
        }
        if (!removed) return
        val currentId = prefs.getString("current_chat_id", "") ?: ""
        var nextId = currentId
        if (currentId in ids) {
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
        if (currentId in ids) syncCurrentChatToWeb()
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

    private fun syncPanelStyle() {
        if (webUiReady) voxWebView?.evaluateJavascript("voxApplyStyle()", null)
    }

    private fun panelPreferences(): String {
        val ids = mapOf("conversation" to "chat", "commands" to "cmd", "plans" to "plan",
            "smart" to "smart", "chains" to "chain", "open" to "open", "create" to "add", "settings" to "gear",
            "model" to "model", "mic" to "mic", "send" to "send")
        val bubbles = listOf("#2b393e", "#2a3a30", "#3b3043", "#42352b", "#2d3138", "#2a3e44")
        val textColors = listOf("#f0f2f3", "#b4e1eb", "#aae1cd", "#cdbeF5", "#f5dcbe", "#b9c0c8")
        val backdrop = giftPalettes().firstOrNull { it.name == prefs.getString("interface_backdrop", "Onyx Black") }
        val image = !prefs.getBoolean("style_use_palette", false) && !prefs.getString("style_wallpaper_uri", "").isNullOrEmpty()
        return JSONObject().apply {
            put("order", JSONArray(buttonOrder().mapNotNull { ids[it] }))
            put("hidden", JSONArray(ids.filterKeys { !buttonVisible(it) }.values.toList()))
            put("lightBackdrop", image || (backdrop != null && Color.luminance(tuneColor(backdrop.edge)) > .18f))
            put("animations", ValueAnimator.areAnimatorsEnabled())
            put("buttonScale", prefs.getInt("style_button_scale", 100))
            put("fontFamily", prefs.getString("font_family", "sans-serif"))
            put("fontScale", prefs.getInt("font_scale", 100))
            put("fontStyle", prefs.getInt("font_style", 0))
            put("chatTextScale", prefs.getInt("style_chat_text_scale", 100))
            put("accent", String.format(Locale.US, "#%06X", accent and 0xffffff))
            if (prefs.contains("font_color_index")) put("fontColor", textColors[prefs.getInt("font_color_index", 0).coerceIn(0,5)])
            if (prefs.contains("style_bubble_alpha")) put("bubbleAlpha", prefs.getInt("style_bubble_alpha",94))
            if (prefs.contains("style_user_bubble")) put("userBubble", bubbles[prefs.getInt("style_user_bubble",0).coerceIn(0,5)])
            if (prefs.contains("style_vox_bubble")) put("voxBubble", bubbles[prefs.getInt("style_vox_bubble",4).coerceIn(0,5)])
        }.toString()
    }

    private inner class VoxJsBridge {
        @JavascriptInterface fun getPanelStyle(): String = panelPreferences()
        @JavascriptInterface fun openApps() { runIfWebUiReady { openAppsDialog() } }
        @JavascriptInterface fun setMoreOpen(open: Boolean) {
            runIfWebUiReady {
                if (trayVisible != open) {
                    trayVisible = open
                    layoutNativePage()
                }
            }
        }
        @JavascriptInterface fun trashChats(raw: String) {
            runIfWebUiReady {
                val list = runCatching { JSONArray(raw) }.getOrNull() ?: return@runIfWebUiReady
                softDeleteChats((0 until list.length()).map { list.optString(it) }.toSet())
                voxWebView?.evaluateJavascript("refreshChats()", null)
            }
        }
        @JavascriptInterface fun ready() {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                webUiReady = true
                syncScreen()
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
                hideKeyboard()
                appendChatMessage("user", value)
                appendChatMessage("assistant", answer)
                addHistory(value, answer)
                setStatus(answer)
                speak(answer)
                if (currentTab == "conversation") showConversation()
            }
        }

        @JavascriptInterface fun submitCommand(value: String) {
            runIfWebUiReady {
                if (value.isBlank()) return@runIfWebUiReady
                hideKeyboard()
                execute(value)
            }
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
                if (currentTab != "conversation" && currentTab != "home") showConversation()
                voxWebView?.evaluateJavascript("voxOpenChats()", null)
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
                    showConversation()
                    voxWebView?.evaluateJavascript("refreshChats()", null)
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

    private var returningFromNotificationSettings = false

    override fun onResume() {
        super.onResume()
        if (returningFromNotificationSettings) {
            returningFromNotificationSettings = false
            if (currentTab == "settings") showSettings()
        }
        snowActivityResumed = true
        syncSnowShakeSensor()
        refreshHomePrompt()
        scheduleHourlyPromptRefresh()
    }

    private fun showHome() {
        showConversation()
    }

    private fun showConversation() {
        clearFeedback.run()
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
            visibleScreen = "conversation"
            trayVisible = false
            syncScreen()
            syncCurrentChatToWeb()
            return
        }
        body.removeAllViews()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(12))
        }
        top.addView(controls.iconButton(Icon.MENU,"Открыть чаты") { showChatDrawer() },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply {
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
            generationProgressLabel = label("QWEN · $aiProgressPercent%", 14f, accent, true)
            progressBlock.addView(generationProgressLabel)
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = aiProgressPercent
                controls.meter(this)
            }
            generationProgressBar = bar
            progressBlock.addView(bar, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) })
            progressBlock.addView(label(aiProgressStage, 14f, muted).apply { setPadding(0, dp(5), 0, 0) })
            body.addView(progressBlock, fullLp(bottom = 10))
        }
        val recent = currentChat().optJSONArray("messages") ?: JSONArray()
        body.addView(chatHistoryScroll(recent))
        animateScreen()
    }

    private var planDraft = ""

    private fun invalidInput(field: EditText, message: String) {
        field.requestFocus()
        showFeedback(message)
    }

    private fun showPlans() {
        currentTab = "plans"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val plans = plansForToday()
        val date = SimpleDateFormat("EEEE, d MMMM", Locale("ru")).format(Date())
        val progress = label("", 16f, white, true)
        val meter = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            max = plans.size.coerceAtLeast(1)
            controls.meter(this)
        }
        fun refreshCount() {
            val count = plans.count { it.optBoolean("done") }
            progress.text = if (plans.isEmpty()) "На сегодня планов нет" else "Выполнено $count из ${plans.size}"
            meter.progress = count
        }
        body.addView(sectionLabel(date.replaceFirstChar { it.uppercase() }))
        body.addView(progress, fullLp(top=4))
        if (plans.isNotEmpty()) body.addView(meter, LinearLayout.LayoutParams(-1, dp(18)))
        refreshCount()
        val field = entryField("Что нужно сделать?").apply {
            setText(planDraft)
            setSelection(text.length)
            addTextChangedListener(onText { planDraft = it })
        }
        fun submit() {
            val text = field.text.toString().trim()
            if (text.isEmpty()) { invalidInput(field, "Введите задачу"); return }
            savePlan(text)
            planDraft = ""
            showPlans()
        }
        field.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        field.setOnEditorActionListener { _, id, _ ->
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        body.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(field, LinearLayout.LayoutParams(0,-2,1f))
            addView(primaryAction("+") { submit() }.apply {
                contentDescription = "Добавить план"
                textSize = 23f
            }, LinearLayout.LayoutParams(dp(52),dp(52)).apply { leftMargin = dp(8) })
        },fullLp(top=16,bottom=12))
        if (plans.isEmpty()) {
            body.addView(label("Можно продиктовать в чате «Запиши план на сегодня» и назвать задачу.",14f,muted))
        } else settingSection("Задачи") {
            plans.forEach { plan ->
                val id = plan.optString("id")
                val title = plan.optString("text")
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val check = CheckBox(this@MainActivity).apply {
                        text = title
                        textSize = 15f * prefs.getInt("font_scale",100) / 100f
                        controls.mark(this)
                        isChecked = plan.optBoolean("done")
                    }
                    fun style(checked: Boolean) {
                        check.setTextColor(if (checked) muted else white)
                        check.paintFlags = if (checked) check.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                            else check.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                    }
                    style(check.isChecked)
                    check.setOnCheckedChangeListener { _, checked ->
                        updatePlanDone(id, checked)
                        plan.put("done",checked)
                        style(checked)
                        refreshCount()
                    }
                    addView(check, LinearLayout.LayoutParams(0,-2,1f))
                    addView(removeButton(title) { deletePlan(id); showPlans() })
                },fullLp())
            }
        }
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
        body.addView(descriptionRow("Расписание на сегодня", "VOX оценивает длительность и приоритет незавершённых задач на устройстве."))
        val schedule = if (prefs.getString("smart_schedule_date", "") == planDate()) {
            try { JSONArray(prefs.getString("smart_schedule", "[]") ?: "[]") } catch (_: Exception) { buildSmartSchedule() }
        } else buildSmartSchedule()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderSchedule(data: JSONArray) {
            list.removeAllViews()
            if (data.length() == 0) {
                list.addView(settingAction("Открыть планы", "Добавьте задачи, чтобы составить расписание.") {
                    pushCurrentNativeScreen()
                    showPlans()
                })
            } else {
                list.addView(sectionLabel("Задач в расписании · ${data.length()}"))
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val start = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.optLong("start")))
                    val end = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.optLong("end")))
                    val priority = when (item.optInt("priority")) { 3 -> "Высокий приоритет"; 2 -> "Средний приоритет"; else -> "Обычная задача" }
                    list.addView(LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(label("$start\n$end", 14f, accent, true).apply {
                            setPadding(0,0,dp(16),0)
                            setLineSpacing(dp(4).toFloat(),1f)
                        })
                        addView(descriptionRow(item.optString("text"), "${item.optInt("duration")} мин · $priority"),
                            LinearLayout.LayoutParams(0,-2,1f))
                    },fullLp())
                    if (i < data.length()-1) list.addView(dividerLine())
                }
            }
        }
        renderSchedule(schedule)
        body.addView(list, fullLp())
        body.addView(primaryAction("Пересчитать расписание") {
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
        return label(title, 14f, if (selected) accent else muted, selected).apply {
            gravity = Gravity.CENTER
            isSelected = selected
            minHeight = dp(48)
            isFocusable = true
            isSingleLine = true
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = pressFill(13, if (selected) Color.argb(30,255,255,255) else Color.TRANSPARENT)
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

    private fun chainSegments(choices: List<Pair<String, String>>) {
        val tabs = LinearLayout(this).apply {
            background = surfaceFill(16, Color.argb(16,255,255,255))
            setPadding(dp(3), dp(3), dp(3), dp(3))
            choices.forEach { (name,key) ->
                addView(chainWorkspaceTabButton(name,key), LinearLayout.LayoutParams(-2,-2,1f))
            }
        }
        body.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(tabs)
            post {
                for (i in 0 until tabs.childCount) {
                    val child = tabs.getChildAt(i)
                    if (child.isSelected) scrollTo((child.left + child.right - width) / 2,0)
                }
            }
        }, fullLp(bottom=12))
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
        val sections = listOf(
            Triple("Сценарии", "Создание, редактирование и запуск цепочек", "workflows"),
            Triple("Библиотека", "Готовые цепочки для учёбы, игр, работы и телефона", "library"),
            Triple("Интеграции", "Приложения и системные действия Android", "integrations"),
            Triple("AI-центр", "Запросы к общему движку VOX", "assistant")
        )
        settingSection("Инструменты") {
            sections.forEach { section ->
                addView(settingAction(section.first,section.second) {
                    chainWorkspaceTab = section.third
                    if (section.third == "library") chainLibraryCategory = "study"
                    if (nativeBackStack.lastOrNull() == chainNativeTab()) {
                        nativeBackStack.removeAt(nativeBackStack.lastIndex)
                    }
                    showActionChains()
                })
            }
        }
        animateScreen()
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

    private fun chainAccent(): Int =
        tuneChainColor(chainPalette().symbol).takeIf { Color.luminance(it) >= .4f } ?: accent

    private fun chainSurfaceDrawable(radius: Int = prefs.getInt("chain_window_radius", 24)): android.graphics.drawable.Drawable {
        val palette = chainPalette()
        val base = GiftBackdropDrawable(palette, dp(radius.coerceIn(0,42)), Color.TRANSPARENT, true, true, true)
        val shade = surfaceFill(radius, Color.argb(148, 14,17,21))
        return android.graphics.drawable.LayerDrawable(arrayOf(base,shade))
    }

    private fun chainActionChip(text: String, action: () -> Unit) = actionChip(text,action)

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
            if (running && ValueAnimator.areAnimatorsEnabled()) motion.start()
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
        val preview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = chainSurfaceDrawable(corner)
            addView(label("Предпросмотр", 14f, chainAccent(), true))
            addView(label("Новый сценарий", 18f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) })
            addView(label("Название · шаги · сохранение", 14f, muted))
            addView(ChainDropConnector(this@MainActivity, false, chainAccent()), LinearLayout.LayoutParams(dp(76), dp(24)).apply { topMargin = dp(12) })
        }
        body.addView(preview, fullLp(bottom = 14))

        fun store(key: String, value: Int) {
            prefs.edit().putInt("chain_window_$key", value).apply()
            preview.background = chainSurfaceDrawable(corner)
        }
        settingSection("Поверхность") {
            addView(paletteRow(chainPalette().name) {
                prefs.edit().putString("chain_window_palette", it).apply()
                showChainWindowCustomization()
            })
            addView(tuningRow("Скругление",corner,0,42," dp") { corner = it; store("radius",it) })
            addView(tuningRow("Затемнение",dim,40,95) {
                dim = it
                store("dim",it)
                (nativeScroll?.parent as? FrameLayout)?.setBackgroundColor(Color.argb(it*255/100,16,18,22))
            })
        }
        settingSection("Цвет и узор") {
            fun adjust(title: String, key: String, low: Int, high: Int, initial: Int) {
                addView(tuningRow(title, prefs.getInt("chain_window_$key",initial), low, high) { store(key,it) })
            }
            adjust("Яркость","brightness",-70,70,0)
            adjust("Насыщенность","saturation",0,180,100)
            adjust("Сила свечения","glow",0,100,0)
            val pattern = patternIndex(true)
            addView(choiceRow("Узор",patternChoices,pattern) {
                store("pattern", it)
                showChainWindowCustomization()
            })
            if (pattern != noPattern) adjust("Видимость узора","pattern_opacity",0,100,24)
            addView(choiceRow("Направление",listOf("Сверху вниз","Слева направо","По диагонали вниз","По диагонали вверх"),prefs.getInt("chain_window_gradient",0)) { store("gradient",it) })
        }
        body.addView(primaryAction("Готово") { handleNativeBack() },fullLp(top=12,bottom=6))
        body.addView(actionChip("Сбросить оформление окна") {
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
        ChainLibraryTemplate("study", "Фокус на учёбе", "Открывает календарь и устанавливает таймер на 25 минут", listOf("открой календарь", "таймер: 25 минут")),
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
            showFeedback("Эта цепочка уже добавлена")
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
        chainWorkspaceTab = "workflows"
        showActionChains()
        showFeedback("Добавлено в профиль «" + chainCategoryTitle(template.category) + "»")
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
        chainSegments(listOf("study", "games", "work", "phone").map { chainCategoryTitle(it) to "library_$it" })
        val selected = chainLibraryCategory
        val saved = loadActionChains()
        val profile = (0 until saved.length()).mapNotNull { saved.optJSONObject(it) }
            .filter { it.optString("category") == selected }
        val keys = profile.mapTo(mutableSetOf()) { it.optString("template_key") }
        val name = chainCategoryTitle(selected)
        settingSection("$name · добавлено ${profile.size}",
            "Назовите профиль голосом. VOX выполнит добавленные в него сценарии по порядку.") {
            chainLibraryTemplates().filter { it.category == selected }.forEach { template ->
                val added = template.category + ":" + template.title in keys
                addView(descriptionRow(template.title, template.description))
                addView(label("Шагов в сценарии · ${template.steps.size}", 13f, muted))
                addView(chainActionChip(if (added) "Уже в профиле" else "Добавить в профиль") {
                    if (!added) addLibraryTemplate(template)
                }.apply {
                    isEnabled = !added
                    if (added) setTextColor(muted)
                }, fullLp(top=8,bottom=12))
            }
        }
    }

    private fun renderChainChat(target: LinearLayout, messages: JSONArray) {
        target.removeAllViews()
        if (messages.length() == 0) {
            target.addView(descriptionRow("Диалог с VOX", "Задайте вопрос или выберите готовый запрос."))
            return
        }
        for (i in messages.length() - 1 downTo (messages.length() - 6).coerceAtLeast(0)) {
            val message = messages.optJSONObject(i) ?: continue
            val isUser = message.optString("role") == "user"
            target.addView(label(if (isUser) "Вы" else "VOX", 13f, if (isUser) muted else accent, true),
                fullLp(top=12, bottom=4))
            target.addView(label(message.optString("text"), 15f, white).apply {
                setTextIsSelectable(true)
            }, fullLp(bottom=4))
        }
    }

    private fun showActionChains() {
        currentTab = chainNativeTab()
        chainActivityAnimator?.cancel()
        chainActivityAnimator = null
        chainActivityView = null
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val green = accent
        chainSegments(listOf("Сценарии" to "workflows", "Библиотека" to "library",
            "Интеграции" to "integrations", "ИИ" to "assistant"))
        body.addView(LinearLayout(this).apply {
            addView(actionChip("Разделы") { showChainWorkspacePopup() }, LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin = dp(4) })
            addView(actionChip("Оформление") {
                pushCurrentNativeScreen()
                showChainWindowCustomization()
            }, LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin = dp(4) })
        },fullLp(bottom=12))
        when {
            chainWorkspaceTab == "library" -> showChainLibrary()
            chainWorkspaceTab.startsWith("library_") -> {
                chainLibraryCategory = chainWorkspaceTab.removePrefix("library_")
                chainWorkspaceTab = "library"
                showChainLibrary()
            }
            chainWorkspaceTab == "integrations" -> {
                settingSection("Встроенные инструменты",
                    "VOX открывает приложения и настройки телефона. Сторонние аккаунты подключаются отдельно.") {
                    addView(settingAction("Telegram", "Открыть приложение и подготовить сообщение") { execute("открой Telegram") })
                    addView(settingAction("Календарь", "Открыть календарь устройства") { execute("открой календарь") })
                    addView(settingAction("Планы и задачи", "Планы VOX и напоминания") { pushCurrentNativeScreen(); showPlans() })
                    addView(settingAction("Поиск", "Найти информацию через браузер") { execute("найди информацию в интернете") })
                    addView(settingAction("Файлы", "Выбрать файл на телефоне") { execute("открой файлы") })
                    addView(settingAction("Локальный ИИ", "Обработка запросов на устройстве") {
                        pushCurrentNativeScreen()
                        chainWorkspaceTab = "assistant"
                        showActionChains()
                    })
                    addView(settingAction("Wi-Fi", "Перейти к настройкам сети") { openSettings(Settings.ACTION_WIFI_SETTINGS, "Открываю Wi-Fi") })
                    addView(settingAction("Музыка", "Открыть проигрыватель") { execute("открой музыку") })
                }
            }
            chainWorkspaceTab == "assistant" -> {
                val input = entryField("Вопрос или команда VOX")
                fun submitQuestion() {
                    val query = input.text.toString().trim()
                    if (query.isBlank()) return invalidInput(input, "Введите команду")
                    input.text.clear()
                    execute(query)
                }
                input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                input.setOnEditorActionListener { _, id, _ ->
                    if (id == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { submitQuestion(); true } else false
                }
                body.addView(input,fullLp(bottom=8))
                body.addView(primaryAction("Отправить") { submitQuestion() },fullLp(bottom=8))
                body.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    tag = "chain_messages"
                    renderChainChat(this, currentChat().optJSONArray("messages") ?: JSONArray())
                }, fullLp(bottom=8))
                settingSection("Быстрые запросы") {
                    listOf("Суммируй мои планы", "Помоги разобрать задачи", "Придумай сценарий автоматизации").forEach { prompt ->
                        addView(settingAction(prompt) { execute(prompt) })
                    }
                }
            }
            else -> {
                val chains = loadActionChains()
                val count = chains.length()
                val progress = currentChainProgress()
                if (count == 0) {
                    body.addView(descriptionRow("Первый сценарий", "Например, проверить планы, подготовить сообщение и открыть Telegram."))
                } else body.addView(sectionLabel("Мои сценарии · $count"))
                body.addView(primaryAction("Создать сценарий") { createActionChainDialog() },fullLp(bottom=14))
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
                                addView(label(chain.optString("title", "Сценарий"), 17f, white, true))
                                val state = when {
                                    sameRun && progress.optString("state") == "completed" -> "Завершено"
                                    sameRun && progress.optString("state") == "running" -> "Выполняется"
                                    sameRun && progress.optString("state") == "failed" -> "Ошибка выполнения"
                                    else -> "Готов к запуску"
                                }
                                addView(label("Шагов · ${steps.length()}   $state", 14f, green).apply { setPadding(0, dp(3), 0, 0) })
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(controls.iconButton(Icon.MENU,"Действия со сценарием") {
                                showChoices(chain.optString("title"), listOf("Изменить", "Запустить"), -1) {
                                    if (it == 0) editActionChainDialog(chain) else runActionChain(chain)
                                }
                            }, LinearLayout.LayoutParams(dp(48),dp(48)))
                        })
                        val sideBySide = steps.length() == 2 && resources.configuration.screenWidthDp >= 360 &&
                            resources.configuration.fontScale * prefs.getInt("font_scale",100) <= 120f
                        val flow = LinearLayout(this@MainActivity).apply {
                            orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                        }
                        for (j in 0 until steps.length()) {
                            val command = steps.optString(j)
                            val done = j < completed
                            val failed = j == failedIndex
                            val active = j == activeIndex
                            val tint = if (failed) controls.danger else if (done || active) green else muted
                            val node = LinearLayout(this@MainActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                background = surfaceFill(13, Color.argb(if (active) 38 else 16,255,255,255))
                                setPadding(dp(12), dp(12), dp(12), dp(12))
                                addView(label("Шаг ${j + 1}", 13f, tint, true))
                                addView(label(chainNodeTitle(command, j), 15f, white, true).apply { setPadding(0, dp(6), 0, dp(4)) })
                                addView(label(if (failed) progress.optString("error", "Ошибка") else if (done) "Выполнено" else if (active) progress.optString("activity", "Выполняется") else "Ожидает", 13f, tint))
                            }
                            flow.addView(node, if (sideBySide) LinearLayout.LayoutParams(0,-2,1f) else fullLp())
                            if (j < steps.length() - 1) {
                                val link = ChainDropConnector(this@MainActivity, active, if (done || active) chainAccent() else muted)
                                if (!sideBySide) link.rotation = 90f
                                val span = dp(if (sideBySide) 28 else 22)
                                flow.addView(link, LinearLayout.LayoutParams(span,span))
                            }
                        }
                        addView(flow, fullLp(top=12,bottom=8))
                        val actions = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            addView(actionChip("Запустить") { runActionChain(chain) }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
                            addView(actionChip("Изменить") { editActionChainDialog(chain) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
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
        pageTitleView.text = if (existing == null) "Новая цепочка" else "Изменить цепочку"
        val titleField = entryField("Например, утренний запуск").apply {
            setText(existing?.optString("title", "") ?: "")
        }
        val stepsField = EditText(this).apply {
            hint = "проверка системы\nпроверка планов\nплан: проверить задачи\nскажи: доброе утро\nвремя\nтаймер: 25 минут\nоткрой приложение: Telegram"
            setTextColor(white); setHintTextColor(muted); textSize = 15f
            minLines = 7; maxLines = 12; gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = controls.field()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            val oldSteps = existing?.optJSONArray("steps")
            if (oldSteps != null) setText((0 until oldSteps.length()).joinToString("\n") { oldSteps.optString(it) })
        }
        body.addView(sectionLabel("Название"))
        body.addView(titleField, fullLp(bottom = 8))
        body.addView(sectionLabel("Шаги сценария"))
        body.addView(stepsField, fullLp(bottom = 10))
        body.addView(label("Каждый шаг вводится с новой строки. Поддерживаются команды VOX, приложения, настройки, поиск, планы, таймеры и локальный ИИ.", 14f, muted).apply {
            setPadding(0, 0, 0, dp(16))
        })
        body.addView(primaryAction(if (existing == null) "Сохранить цепочку" else "Сохранить изменения") {
            val title = titleField.text.toString().trim().ifBlank { "Мой сценарий" }
            val steps = stepsField.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
            if (steps.isEmpty()) {
                invalidInput(stepsField, "Добавьте хотя бы один шаг")
                return@primaryAction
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
        body.addView(actionChip("Отменить") { handleNativeBack() }, fullLp(bottom = 8))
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
        val summary = commands.mapIndexed { i, command -> "${i + 1}. $command" }.joinToString("\n")
        controls.prompt(chain.optString("title", "Запустить сценарий?"), summary, "Запустить") {
            val token = System.currentTimeMillis().toString()
            activeChainRunToken = token
            activeChainCommands = commands
            activeChainIndex = 0
            chainWaitingForAi = false
            prefs.edit().putString("active_chain_id", chain.optString("id")).apply()
            saveChainProgress(chain.optString("id"), chain.optString("title", "сценарий"), commands, 0, "running", activeIndex = 0)
            setStatus(chainActivityHint(commands.first()))
            runActionChainStep(commands, 0, token)
        }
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
            if (!hasWindowFocus()) Toast.makeText(this, "Шаг " + (index + 1) + " не выполнен: " + message, Toast.LENGTH_LONG).show()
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
        val field = entryField("Слово или фраза").apply { setText(historyQuery) }
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun render(queryText: String) {
            historyQuery = queryText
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
                        if (chatId.isNotBlank()) openChat(chatId)
                        else if (nativeBackStack.lastOrNull() == "history") handleNativeBack()
                        else openOptionsChild { showHistory() }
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
        render(historyQuery)
        animateScreen()
    }

    private fun showHistory() {
        currentTab = "history"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        body.addView(settingAction("Поиск по истории") {
            if (nativeBackStack.lastOrNull() == "history_search") handleNativeBack()
            else openOptionsChild { showHistorySearch() }
        }, fullLp())
        body.addView(sectionLabel("Сохранённые чаты"))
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
        body.addView(dividerLine(8,10))
        body.addView(sectionLabel("Выполненные команды"))
        val entries = prefs.getString("history", "")?.lines()?.filter { it.isNotBlank() } ?: emptyList()
        if (entries.isEmpty()) body.addView(label("Здесь появятся выполненные команды.", 12f, muted))
        else {
            entries.forEach { entry ->
                body.addView(label(entry, 14f, white).apply {
                    setTextIsSelectable(true)
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                }, fullLp())
            }
            body.addView(actionChip("Очистить историю команд") {
                confirmRemoval("Очистить историю команд?", "Сохранённые чаты останутся на устройстве.", "Очистить") {
                    prefs.edit().remove("history").apply()
                    showHistory()
                }
            }, fullLp(top = 12))
        }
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

    private fun onText(changed: (String) -> Unit) = object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed(s?.toString().orEmpty()) }
        override fun afterTextChanged(s: android.text.Editable?) {}
    }

    private fun descriptionRow(title: String, detail: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2),dp(11),dp(2),dp(11))
        addView(label(title,15f,white,true))
        if (detail.isNotEmpty()) addView(label(detail,13f,muted),fullLp(top=4))
    }

    private fun removeButton(title: String, action: () -> Unit) =
        controls.iconButton(Icon.DELETE, "Удалить $title", muted) {
            confirmRemoval("Удалить запись?", "«$title» будет удалена без возможности восстановления.", action = action)
        }

    private fun showCommands() {
        currentTab = "commands"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val filter = entryField("Поиск по командам")
        body.addView(filter, fullLp(bottom = 6))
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
            "«Найди погоду в Осло»" to "Открывает поиск в браузере",
            "«Запиши план на сегодня: ...»" to "Сохраняет план на телефоне",
            "«Какие у меня планы?»" to "Зачитывает планы на сегодня",
            "«Проверка системы»" to "Проверяет разрешения, батарею, свободное место и локальную модель",
            "«Проверка планов»" to "Считает выполненные и оставшиеся задачи на сегодня"
        )
        val custom = loadCommands()
        val found = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(found, fullLp())
        fun render(query: String) {
            found.removeAllViews()
            val q = query.trim()
            fun matches(text: String) = text.contains(q, ignoreCase = true)
            val mine = (0 until custom.length()).filter { i ->
                custom.optJSONObject(i)?.let { matches(it.optString("phrase") + " " + actionDescription(it)) } == true
            }
            if (q.isEmpty() || mine.isNotEmpty()) {
                found.addView(sectionLabel("Мои команды"))
                mine.forEach { i ->
                    val item = custom.getJSONObject(i)
                    found.addView(LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(descriptionRow(item.optString("phrase"), actionDescription(item)), LinearLayout.LayoutParams(0,-2,1f))
                        addView(removeButton(item.optString("phrase")) { deleteCommand(i); showCommands() })
                    })
                }
                found.addView(actionChip("Создать команду") { openNativeScreen("create_workspace") }, fullLp(bottom=6))
            }
            val groups = listOf("Приложения и телефон" to examples.take(9),
                "Время и поиск" to examples.subList(9,13), "Планирование и проверки" to examples.drop(13))
            groups.forEach { (title, entries) ->
                val rows = entries.filter { matches(it.first + " " + it.second) }
                if (rows.isNotEmpty()) {
                    found.addView(sectionLabel(title))
                    found.addView(card().apply {
                        setPadding(dp(13),dp(2),dp(13),dp(2))
                        rows.forEach { (phrase, hint) -> addView(descriptionRow(phrase, hint)) }
                    }, fullLp(bottom=6))
                }
            }
            if (found.childCount == 0) found.addView(label("Нет подходящих команд",14f,muted),fullLp(top=14))
        }
        filter.addTextChangedListener(onText { render(it) })
        render("")
        settingSection("Плавающая кнопка", "Для работы поверх приложений потребуется разрешение Android.") {
            addView(settingAction("Включить") { enableFloating() })
            addView(settingAction("Выключить") { disableFloating() })
        }
        settingSection("Telegram", "VOX подготовит текст. Отправку вы подтверждаете в Telegram.") {
            addView(preferenceSwitch("Готовить сообщения без диалога VOX", prefs.getBoolean("auto_prepare_message", true)) {
                prefs.edit().putBoolean("auto_prepare_message", it).apply()
            }, fullLp())
        }
        body.addView(sectionLabel("История"))
        body.addView(settingAction("Журнал команд", "Посмотреть историю и управлять записями") {
            openOptionsChild { showHistory() }
        }, fullLp())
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
            addView(label(author, 13f, accent, true))
            addView(label(message, 15f * scale, white).apply { setPadding(0, dp(5), 0, dp(5)) })
            addView(label("Копировать", 14f, muted, true).apply {
                minHeight = dp(48)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = pressFill(12)
                isFocusable = true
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
        body.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            body.alpha = 1f
            body.translationY = 0f
            return
        }
        body.alpha = .65f
        body.translationY = dp(4).toFloat()
        body.animate().alpha(1f).translationY(0f).setDuration(170).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun animateChainWorkspace() = animateScreen()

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
        background = pressFill(10)
        setPadding(dp(10), dp(12), dp(10), dp(12))
        isClickable = true
        isFocusable = true
        addView(label(title, 14f, white, true))
        addView(label(desc, 13f, muted).apply { setPadding(0, dp(5), 0, 0); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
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

    private fun surfaceFill(radius: Int = 16, fill: Int = Color.argb(222, 34, 37, 43)) =
        controls.surface(radius, fill)

    private fun pressFill(radius: Int, fill: Int = Color.TRANSPARENT) = controls.press(radius,fill)

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = surfaceFill()
        setPadding(dp(15), dp(12), dp(15), dp(12))
    }

    private fun actionChip(text: String, action: () -> Unit) = label(text, 14f, accent, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        background = pressFill(13, Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent)))
        setPadding(dp(10), dp(10), dp(10), dp(10))
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun primaryAction(text: String, action: () -> Unit) = actionChip(text, action).apply {
        background = pressFill(14, accent)
        setTextColor(if (Color.luminance(accent) > .18f) bg else Color.WHITE)
    }

    private fun sectionLabel(title: String) = label(title, 14f, accent, true).apply {
        setPadding(dp(3), dp(12), dp(3), dp(8))
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun settingSection(title: String, description: String = "", content: LinearLayout.() -> Unit) {
        body.addView(sectionLabel(title), fullLp())
        val group = card().apply {
            setPadding(dp(12), dp(3), dp(12), dp(3))
            content()
        }
        body.addView(group, fullLp(bottom = 5))
        if (description.isNotEmpty()) body.addView(label(description, 13f, muted).apply {
            setPadding(dp(4), dp(2), dp(4), dp(9))
        }, fullLp())
    }

    private fun settingAction(title: String, detail: String = "", action: () -> Unit) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            background = pressFill(10)
            setPadding(dp(3),dp(11),dp(3),dp(11))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 15f, white))
                if (detail.isNotEmpty()) addView(label(detail, 13f, muted), fullLp(top=3))
            }, LinearLayout.LayoutParams(0,-2,1f))
            addView(ImageView(this@MainActivity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setImageDrawable(controls.icon(Icon.NEXT, muted))
            }, LinearLayout.LayoutParams(dp(19),dp(19)).apply { marginStart = dp(8) })
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun preferenceSwitch(title: String, checked: Boolean, changed: (Boolean) -> Unit) = Switch(this).apply {
        text = title
        textSize = 15f * prefs.getInt("font_scale",100) / 100f
        setTextColor(white)
        minHeight = dp(52)
        controls.toggle(this)
        isChecked = checked
        setOnCheckedChangeListener { _, value -> changed(value) }
    }

    private fun tuningRow(title: String, initial: Int, low: Int, high: Int, suffix: String = "%", changed: (Int) -> Unit): LinearLayout {
        val value = label("", 14f, white, true).apply { gravity = Gravity.END }
        fun display(v: Int) { value.text = "$v$suffix" }
        display(initial.coerceIn(low,high))
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(title, 14f, white), LinearLayout.LayoutParams(0,-2,1f))
                addView(value.apply { setPadding(dp(6),0,0,0) })
            }, fullLp(top=11))
            addView(SeekBar(this@MainActivity).apply {
                contentDescription = title
                max = high - low
                progress = initial.coerceIn(low,high) - low
                controls.slider(this)
                setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, pos: Int, user: Boolean) {
                        display(low + pos)
                        if (user) changed(low + pos)
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }, LinearLayout.LayoutParams(-1, dp(48)))
        }
    }

    private fun swatch(color: Int) = View(this).apply {
        background = surfaceFill(11, color).apply { setStroke(dp(1),Color.argb(48,255,255,255)) }
    }

    private fun confirmRemoval(title: String, detail: String, button: String = "Удалить", action: () -> Unit) {
        controls.prompt(title, detail, button, destructive = true, accept = action)
    }

    private fun choiceRow(title: String, values: List<String>, selected: Int, colors: IntArray? = null,
                          onSelect: (Int) -> Unit): LinearLayout {
        var index = selected.coerceIn(0,values.lastIndex)
        val summary = label(values[index], 13f, accent)
        val preview = colors?.let { swatch(it[index]) }
        val row = settingAction(title) {
            showChoices(title,values,index,colors) { i ->
                index = i
                summary.text = values[i]
                if (colors != null) preview?.background = surfaceFill(11,colors[i])
                onSelect(i)
            }
        }
        (row.getChildAt(0) as LinearLayout).addView(summary,fullLp(top=3))
        if (preview != null) row.addView(preview,1,LinearLayout.LayoutParams(dp(22),dp(22)))
        return row
    }

    private fun showChoices(title: String, values: List<String>, index: Int, colors: IntArray? = null,
                            onSelect: (Int) -> Unit) {
        if (values.isEmpty() || isFinishing || isDestroyed) return
        val sheet = android.app.Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
        sheet.setTitle(title)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12),dp(12),dp(12),dp(12))
            background = controls.sheet()
        }
        root.addView(label(title, 18f, white, true).apply {
            setPadding(dp(12),dp(8),dp(12),dp(16))
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        })
        // Recycle rows even for the full palette and installed-app lists.
        val list = ListView(this).apply {
            divider = null
            isVerticalScrollBarEnabled = true
            selector = pressFill(12)
            adapter = object : BaseAdapter() {
                override fun getCount() = values.size
                override fun getItem(position: Int) = values[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                    val item = recycled as? TextView ?: if (index >= 0)
                        RadioButton(this@MainActivity).also { controls.mark(it) }
                    else label("", 15f, white)
                    val selected = position == index
                    item.text = values[position]
                    item.textSize = 15f * prefs.getInt("font_scale", 100) / 100f
                    item.setTextColor(if (selected) accent else white)
                    item.minHeight = dp(52)
                    item.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    item.isFocusable = false
                    item.isClickable = false
                    item.setPaddingRelative(dp(12),dp(12),dp(12),dp(12))
                    item.background = if (selected) surfaceFill(12,Color.argb(21,255,255,255)) else null
                    if (item is RadioButton) item.isChecked = selected
                    if (colors != null) {
                        val sample = surfaceFill(10,colors[position]).apply {
                            setSize(dp(20),dp(20))
                            setStroke(1,Color.argb(80,255,255,255))
                        }
                        item.compoundDrawablePadding = dp(12)
                        item.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,sample,null)
                    }
                    return item
                }
            }
            setOnItemClickListener { _, _, position, _ ->
                sheet.dismiss()
                onSelect(position)
            }
        }
        root.addView(list, LinearLayout.LayoutParams(-1,0,1f))
        root.addView(actionChip("Закрыть") { sheet.dismiss() }, fullLp(top=8))
        sheet.setContentView(root)
        sheet.setCanceledOnTouchOutside(true)
        controls.prepare(sheet.window, bottom = true)
        sheet.show()
        val height = rootView.height - rootView.paddingTop - rootView.paddingBottom
        val width = rootView.width - rootView.paddingLeft - rootView.paddingRight
        val size = prefs.getInt("font_scale",100) / 100f * resources.configuration.fontScale
        val wanted = dp(((148 + 56 * values.size) * maxOf(1f, size)).toInt())
        sheet.window?.setLayout(minOf(width - dp(20),dp(560)),minOf((height * .92f).toInt(),wanted))
        if (index > 0) list.post { list.setSelectionFromTop(index, list.height / 3) }
    }

    private fun paletteRow(selected: String, onSelected: (String) -> Unit): LinearLayout {
        val all = giftPalettes()
        return choiceRow("Палитра · " + all.size, all.map { it.name }, all.indexOfFirst { it.name == selected },
            all.map { it.center }.toIntArray()) { onSelected(all[it].name) }
    }

    private fun entryField(hintText: String) = EditText(this).apply {
        hint = hintText
        setSingleLine(true)
        setTextColor(white)
        setHintTextColor(muted)
        textSize = 16f
        background = controls.field()
        minHeight = dp(52)
        setPadding(dp(14),dp(12),dp(14),dp(12))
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
                if (VoxSearch.openYouTubeOnly(raw)) launchByName("youtube")
                else setStatus(commandRouter.search(raw, VoxSearch.App.YOUTUBE))
            }
            command.contains("найди") || command.contains("поищи") || command.contains("поиск") || command.contains("загугли") ->
                searchYandex(raw)
            command.contains("яндекс") && (command.contains("открой") || command.contains("запусти")) ->
                openYandex()
            command.contains("telegram") || command.contains("телеграм") || command.contains("телегу") || Regex("\\bтг\\b").containsMatchIn(command) -> launchTelegram()
            command.contains("whatsapp") || command.contains("вотсап") -> launchByName("whatsapp")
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
        if (prefs.getBoolean("auto_prepare_message", true)) {
            launchTelegramShare(message, recipient, toFavorites, raw)
            return
        }
        controls.prompt("Подтвердите сообщение", "Кому: $recipient\n\n$message\n\nВ Telegram выберите чат и подтвердите отправку.", "Продолжить") {
            launchTelegramShare(message, recipient, toFavorites, raw)
        }
    }

    private fun launchTelegramShare(message: String, recipient: String, toFavorites: Boolean, raw: String) {
        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
                setPackage("org.telegram.messenger")
            }
            if (sendIntent.resolveActivity(packageManager) != null) {
                startActivity(sendIntent)
                setStatus(if (toFavorites) "Текст передан в Telegram. Выбери «Избранное» и отправь" else "Текст передан в Telegram. Выбери чат $recipient и отправь")
                addHistory(raw, "Текст подготовлен: $recipient")
            } else {
                setStatus("Не найдено приложение Telegram")
                speak("Не найдено приложение Telegram")
            }
        } catch (_: Exception) {
            setStatus("Не удалось открыть отправку в Telegram")
        }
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
        val result = commandRouter.search(raw, VoxSearch.App.YOUTUBE_MUSIC)
        setStatus(result)
        speak(result)
        addHistory(raw, result)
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
        setStatus(commandRouter.search(raw))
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
        val result = commandRouter.search(raw, VoxSearch.App.YANDEX)
        setStatus(result)
        speak(result)
        addHistory(raw, result)
    }

    private fun openYandex() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ya.ru")))
            setStatus("Открываю Яндекс")
        } catch (_: Exception) {
            launchByName("яндекс")
        }
    }

    private fun showModelPicker() {
        currentTab = "model_picker"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val installed = VoxLocalAi.catalog().filter { VoxLocalAi.isInstalled(this, it.id) }
        settingSection("На телефоне", if (installed.isEmpty()) "Сначала скачайте модель в библиотеке." else
            "Для разговора без интернета выберите установленную модель.") {
            installed.forEach { model ->
                val selected = model.id == VoxLocalAi.selectedModelId(this@MainActivity)
                val details = (if (selected) "Выбрана · " else "") + model.parameterLabel + " · " + model.sizeLabel
                addView(settingAction(model.name, details) {
                    VoxLocalAi.selectModel(this@MainActivity, model.id)
                    setStatus("Выбрана модель " + model.name)
                    handleNativeBack()
                }, fullLp())
            }
            addView(settingAction("Открыть библиотеку ИИ", "Загрузка и удаление моделей") {
                openOptionsChild { showLocalModels() }
            }, fullLp())
        }
        animateScreen()
    }

    private var modelQuery = ""
    private var modelCategory = 0
    private val modelTransfers = mutableMapOf<String, Pair<String, Int>>()
    private val modelErrors = mutableMapOf<String,String>()
    private var refreshModelList: (() -> Unit)? = null

    private fun showLocalModels() {
        currentTab = "local_models"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val catalog = VoxLocalAi.catalog()
        val capacity = label("", 13f, muted)
        val search = entryField("Найти модель").apply { setText(modelQuery) }
        val categories = listOf("Все", "Универсальные", "Рассуждения", "Программирование", "Зрение", "Голос", "Лёгкие")
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val activeProgress = mutableMapOf<String, Pair<TextView, ProgressBar>>()

        fun render() {
            results.removeAllViews()
            activeProgress.clear()
            val installedCount = catalog.count { VoxLocalAi.isInstalled(this, it.id) }
            val storage = android.os.StatFs(filesDir.absolutePath).availableBytes / (1024L * 1024L * 1024L)
            capacity.text = "Установлено $installedCount · Свободно $storage ГБ"
            val category = categories[modelCategory]
            val query = modelQuery.trim()
            val matches = catalog.filter { model ->
                (category == "Все" || category == "Лёгкие" && model.level == "Лёгкая" ||
                    model.category.equals(category, true)) &&
                    listOf(model.name, model.description, model.parameterLabel).any { it.contains(query, true) }
            }
            if (matches.isEmpty()) results.addView(label("Ничего не найдено. Измените запрос или категорию.", 14f, muted))
            matches.forEachIndexed { index, model ->
                val installed = VoxLocalAi.isInstalled(this, model.id)
                val selected = installed && model.id == VoxLocalAi.selectedModelId(this)
                val incompatible = if (installed) null else VoxLocalAi.compatibilityReason(this, model.id)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(4), dp(14), dp(4), dp(8))
                }
                if (index > 0) results.addView(dividerLine())
                val status = when {
                    selected -> "Выбрана"
                    installed -> "Установлена"
                    else -> model.category
                }
                row.addView(label(status + " · " + model.level, 13f, if (installed) accent else muted))
                row.addView(label(model.name, 17f, white, true), fullLp(top = 5))
                row.addView(label(model.parameterLabel + " · " + model.sizeLabel + " · ОЗУ от " + model.recommendedRamGb + " ГБ", 13f, muted), fullLp(top = 4))
                row.addView(label(model.description, 14f, white), fullLp(top = 8))
                row.addView(label(model.requirements, 13f, muted), fullLp(top = 4, bottom = 8))
                modelErrors[model.id]?.let { error ->
                    row.addView(label(error, 14f, controls.danger).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE },fullLp(bottom=8))
                }
                val transfer = modelTransfers[model.id]
                when {
                    transfer != null -> {
                        val stage = label(transfer.first, 13f, accent)
                        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 100
                            progress = transfer.second
                            controls.meter(this)
                        }
                        row.addView(stage)
                        row.addView(bar, fullLp(top = 6))
                        activeProgress[model.id] = stage to bar
                    }
                    installed -> {
                        if (!selected) row.addView(actionChip("Выбрать") {
                            VoxLocalAi.selectModel(this, model.id)
                            setStatus("Выбрана модель " + model.name)
                            render()
                        }, fullLp())
                        row.addView(settingAction("Удалить с устройства") {
                            confirmRemoval("Удалить модель?", "Файлы модели «${model.name}» будут удалены с устройства. Её можно скачать повторно.") {
                            if (VoxLocalAi.deleteModel(this, model.id)) {
                                if (selected) catalog.firstOrNull { it.id != model.id && VoxLocalAi.isInstalled(this, it.id) }?.let {
                                    VoxLocalAi.selectModel(this, it.id)
                                }
                                render()
                            } else setStatus("Не удалось удалить файл модели")
                            }
                        }, fullLp())
                    }
                    incompatible != null -> row.addView(label(incompatible, 13f, Color.rgb(235, 186, 142)))
                    else -> row.addView(actionChip(if (model.id in modelErrors) "Попробовать снова" else "Скачать · " + model.sizeLabel) {
                        if (model.id in modelTransfers) return@actionChip
                        modelErrors.remove(model.id)
                        modelTransfers[model.id] = "Подготовка загрузки…" to 0
                        render()
                        Thread {
                            val error = runCatching {
                                runBlocking {
                                    VoxLocalAi.installModel(applicationContext, model.id) { stage, percent ->
                                        runOnUiThread {
                                            modelTransfers[model.id] = stage to percent
                                            if (currentTab == "local_models" && !isDestroyed) {
                                                activeProgress[model.id]?.let { (text, bar) ->
                                                    text.text = stage
                                                    bar.progress = percent
                                                }
                                            }
                                        }
                                    }
                                }
                            }.exceptionOrNull()
                            runOnUiThread {
                                modelTransfers.remove(model.id)
                                if (error != null) modelErrors[model.id] = "Не удалось загрузить модель. Проверьте подключение и свободную память."
                                if (!isFinishing && !isDestroyed) {
                                    setStatus(if (error == null) "Модель установлена: " + model.name
                                        else "Не удалось установить модель: " + (error.message ?: "ошибка загрузки"))
                                    if (currentTab == "local_models") refreshModelList?.invoke()
                                }
                            }
                        }.start()
                    }, fullLp())
                }
                results.addView(row, fullLp())
            }
        }

        settingSection("Модели на устройстве", "После установки работают без интернета.") {
            addView(capacity, fullLp(bottom = 10))
            addView(search, fullLp())
            addView(choiceRow("Категория", categories, modelCategory) { modelCategory = it; render() }, fullLp())
        }
        settingSection("Каталог") { addView(results, fullLp()) }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                modelQuery = s?.toString().orEmpty()
                render()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        refreshModelList = ::render
        results.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {}
            override fun onViewDetachedFromWindow(view: View) { refreshModelList = null }
        })
        render()
        animateScreen()
    }

    private fun showAiPersonalitySettings() {
        currentTab = "ai_personality"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val styles = listOf("Дружелюбная", "Нейтральная", "Деловая", "Дерзкая")
        settingSection("Стиль ответов", "Выбор применяется к следующим ответам локальной модели.") {
            addView(choiceRow("Режим", listOf("Обычное общение", "Разработка и код"),
                if (prefs.getString("ai_mode", "chat") == "coder") 1 else 0
            ) { prefs.edit().putString("ai_mode", if (it == 1) "coder" else "chat").apply() }, fullLp())
            addView(choiceRow("Манера общения", styles, prefs.getInt("ai_style", 0)) {
                prefs.edit().putInt("ai_style", it).apply()
            }, fullLp())
        }
        settingSection("Длина и лексика") {
            addView(preferenceSwitch("Короткие ответы", prefs.getBoolean("ai_concise", false)) {
                prefs.edit().putBoolean("ai_concise", it).apply()
            }, fullLp())
            addView(preferenceSwitch("Разрешить мат", prefs.getBoolean("ai_swear", false)) {
                prefs.edit().putBoolean("ai_swear", it).apply()
            }, fullLp())
            addView(label("VOX сможет использовать крепкие выражения по ситуации.", 13f, muted), fullLp(bottom = 8))
        }
        body.addView(actionChip("Готово") { handleNativeBack() }, fullLp(bottom = 8))
        animateScreen()
    }

    private fun buttonVisible(id: String): Boolean = prefs.getBoolean("style_button_visible_$id", id != "open")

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
        body.removeAllViews()
        val names = mapOf(
            "conversation" to "Чат", "commands" to "Команды", "plans" to "Планы",
            "smart" to "Умно", "chains" to "Цепи", "open" to "Приложения",
            "create" to "Создать", "settings" to "Настройки",
            "model" to "Выбор модели", "mic" to "Микрофон", "send" to "Отправка сообщения"
        )
        val visibility = names.keys.associateWith { buttonVisible(it) }.toMutableMap()
        visibility["settings"] = true
        val order = buttonOrder().toMutableList()
        var scale = prefs.getInt("style_button_scale", 100).coerceIn(70, 140)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderOrder() {
            rows.removeAllViews()
            order.forEachIndexed { index, id ->
                val title = names[id] ?: id
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val check = CheckBox(this).apply {
                    text = title
                    setTextColor(white)
                    textSize = 14f
                    minimumHeight = dp(48)
                    controls.mark(this)
                    isChecked = visibility[id] ?: true
                    isEnabled = id != "settings"
                    setOnCheckedChangeListener { _, checked -> visibility[id] = checked }
                }
                row.addView(check, LinearLayout.LayoutParams(0, -2, 1f))
                fun moveBy(delta: Int): ImageButton {
                    val destination = index + delta
                    val up = delta < 0
                    val hint = title + if (up) ", переместить выше" else ", переместить ниже"
                    return controls.iconButton(if (up) Icon.UP else Icon.DOWN, hint, accent) {
                        order.add(destination, order.removeAt(index))
                        renderOrder()
                        rows.getChildAt(destination)?.announceForAccessibility("$title, позиция " + (destination + 1))
                    }.apply {
                        isEnabled = destination in order.indices
                        alpha = if (isEnabled) 1f else .3f
                    }
                }
                row.addView(moveBy(-1), LinearLayout.LayoutParams(dp(48), dp(48)))
                row.addView(moveBy(1), LinearLayout.LayoutParams(dp(48), dp(48)))
                rows.addView(row, fullLp())
            }
        }
        settingSection("Порядок и видимость", "Стрелки меняют порядок разделов. Настройки остаются доступными.") {
            addView(rows, fullLp())
        }
        renderOrder()
        settingSection("Поле ввода") {
            listOf("model", "mic", "send").forEach { id ->
                addView(preferenceSwitch(names.getValue(id), visibility.getValue(id)) { visibility[id] = it }, fullLp())
            }
        }
        settingSection("Размер") {
            addView(tuningRow("Значки кнопок", scale, 70, 140) { scale = it }, fullLp())
        }
        body.addView(primaryAction("Сохранить изменения") {
            val edit = prefs.edit().putString("style_button_order", JSONArray(order).toString())
                .putInt("style_button_scale", scale)
            visibility.forEach { (id, shown) -> edit.putBoolean("style_button_visible_$id", shown) }
            edit.apply()
            syncPanelStyle()
            handleNativeBack()
            setStatus("Расположение кнопок сохранено")
        }, fullLp(bottom = 8))
        body.addView(actionChip("Отменить") { handleNativeBack() }, fullLp(bottom = 8))
        animateScreen()
    }

    private fun showStyles() {
        currentTab = "styles"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val photo = !prefs.getString("style_wallpaper_uri", null).isNullOrBlank()
        val usingPhoto = photo && !prefs.getBoolean("style_use_palette", false)
        val selected = prefs.getString("interface_backdrop", "Onyx Black") ?: "Onyx Black"
        settingSection("Фон и обои", if (usingPhoto) "Сейчас установлена фотография." else "Сейчас выбрана палитра $selected.") {
            addView(backdropPreview(), fullLp(top = 9, bottom = 4).apply { height = dp(96) })
            addView(paletteRow(selected) { name ->
                prefs.edit().putString("interface_backdrop", name).putBoolean("style_use_palette", true).apply()
                applyBackdrop()
                showStyles()
            }, fullLp())
            addView(settingAction(if (photo) "Сменить фото" else "Выбрать обои", "Из галереи телефона") {
                chooseWallpaper()
            }, fullLp())
            if (photo) {
                if (!usingPhoto) addView(settingAction("Вернуть выбранное фото") {
                    prefs.edit().remove("style_use_palette").apply()
                    applyBackdrop()
                    showStyles()
                }, fullLp())
                addView(settingAction("Убрать фото", "Файл останется в галерее") {
                    prefs.edit().remove("style_wallpaper_uri").remove("style_use_palette").apply()
                    applyBackdrop()
                    showStyles()
                }, fullLp())
            }
        }
        settingSection("Затемнение и размытие", if (usingPhoto) "" else "Эти параметры применяются к фото из галереи.") {
            fun adjust(key: String, value: Int) {
                prefs.edit().putInt(key, value).apply()
                if (usingPhoto) {
                    rootView.removeCallbacks(redrawPhoto)
                    rootView.postDelayed(redrawPhoto, 90)
                }
            }
            addView(tuningRow("Затемнение", prefs.getInt("style_wallpaper_dim", 28), 0, 80) {
                adjust("style_wallpaper_dim", it)
            }, fullLp())
            addView(tuningRow("Размытие", prefs.getInt("style_wallpaper_blur", 0), 0, 20, "") {
                adjust("style_wallpaper_blur", it)
            }, fullLp())
        }
        val accentNames = listOf("Ледяной", "Мятный", "Лавандовый", "Тёплый", "Янтарный", "Белый")
        val accents = intArrayOf(Color.rgb(170,207,207), Color.rgb(137,207,170), Color.rgb(190,170,235),
            Color.rgb(225,190,150), Color.rgb(220,165,90), Color.rgb(235,238,240))
        val bubbleNames = listOf("Графит", "Зелёный", "Фиолетовый", "Песочный", "Серый", "Морской")
        val bubbles = intArrayOf(Color.rgb(43,57,62), Color.rgb(42,58,48), Color.rgb(59,48,67),
            Color.rgb(66,53,43), Color.rgb(45,49,56), Color.rgb(42,62,68))
        fun saveValue(key: String, value: Int) {
            prefs.edit().putInt(key, value).apply()
            syncPanelStyle()
        }
        settingSection("Цвета интерфейса") {
            addView(choiceRow("Цвет акцента", accentNames, accents.indexOf(accent), accents) {
                saveValue("style_accent", accents[it])
                showStyles()
            }, fullLp())
            fun bubbleChoice(title: String, key: String, original: Int) =
                choiceRow(title, bubbleNames + "Стандартный", prefs.getInt(key, bubbles.size), bubbles + original) {
                    if (it == bubbles.size) {
                        prefs.edit().remove(key).apply()
                        syncPanelStyle()
                    } else saveValue(key, it)
                }
            addView(bubbleChoice("Сообщения пользователя", "style_user_bubble", Color.rgb(40,95,199)), fullLp())
            addView(bubbleChoice("Сообщения VOX", "style_vox_bubble", Color.rgb(35,38,43)), fullLp())
        }
        settingSection("Сообщения") {
            addView(tuningRow("Непрозрачность фона", prefs.getInt("style_bubble_alpha", 100), 35, 100) {
                saveValue("style_bubble_alpha", it)
            }, fullLp())
            addView(tuningRow("Размер текста", prefs.getInt("style_chat_text_scale", 100), 80, 140) {
                saveValue("style_chat_text_scale", it)
            }, fullLp())
        }
        settingSection("Элементы управления") {
            addView(settingAction("Кнопки на экране", "Порядок, размер и видимость") {
                openOptionsChild { showButtonCustomization() }
            }, fullLp())
            addView(settingAction("Настройки интерфейса", "Свойства фона, шрифты и эффекты") {
                openOptionsChild { showInterfaceCustomization() }
            }, fullLp())
        }
        body.addView(actionChip("Сбросить оформление и кнопки") {
            confirmRemoval("Сбросить оформление?", "Цвета, обои и расположение кнопок вернутся к исходным. Переписка сохранится.", "Сбросить") {
            val edit = prefs.edit()
            listOf("wallpaper_uri", "use_palette", "wallpaper_dim", "wallpaper_blur", "accent", "user_bubble",
                "vox_bubble", "bubble_alpha", "chat_text_scale", "button_order", "button_scale").forEach {
                edit.remove("style_" + it)
            }
            (buttonOrder() + listOf("model", "mic", "send")).forEach { edit.remove("style_button_visible_$it") }
            edit.remove("interface_backdrop").apply()
            applyBackdrop()
            syncPanelStyle()
            showStyles()
            }
        }, fullLp(bottom = 8))
        animateScreen()
    }

    // Avoid repeatedly decoding gallery images on every slider tick.
    private val redrawPhoto = Runnable { if (!isFinishing && !isDestroyed) applyBackdrop() }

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
        settingSection("На этом устройстве", "Профиль хранится в VOX без регистрации и серверной учётной записи.") {
            addView(label(localId, 17f, white, true).apply {
                setTextIsSelectable(true)
                setPadding(dp(4), dp(8), dp(4), dp(6))
            }, fullLp())
            addView(settingAction("Скопировать идентификатор") {
                try {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("VOX Local ID", localId))
                    setStatus("Идентификатор скопирован")
                } catch (_: Exception) { setStatus("Не удалось скопировать идентификатор") }
            }, fullLp())
        }
        settingSection("Возраст профиля", "С " + SimpleDateFormat("d MMMM yyyy", Locale("ru", "RU")).format(Date(createdAt))) {
            val duration = if (years > 0) "$years г. $remainingDays дн." else "$days дн."
            addView(label(duration, 20f, white, true), fullLp(top = 4, bottom = 10))
            addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 365
                progress = remainingDays.toInt()
                controls.meter(this)
                contentDescription = "Дней за текущий год профиля"
            }, LinearLayout.LayoutParams(-1, dp(4)).apply { bottomMargin = dp(12) })
        }
        body.addView(label("VOX не запрашивает банковские данные и не создаёт платёжный профиль.", 13f, muted), fullLp(bottom = 16))
        animateScreen()
    }

    private fun showSettings() {
        currentTab = "settings"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        settingSection("Управление интерфейсом") {
            addView(settingAction("Оформление", "Обои, акцент и цвета сообщений") {
                openOptionsChild { showStyles() }
            }, fullLp())
            addView(settingAction("Кнопки на экране", "Порядок, видимость и размер") {
                openOptionsChild { showButtonCustomization() }
            }, fullLp())
            addView(settingAction("Настройки интерфейса", "Палитры, шрифт, островок и эффекты") {
                openOptionsChild { showInterfaceCustomization() }
            }, fullLp())
        }
        settingSection("Общение с VOX") {
            addView(settingAction("Характер и стиль ответов", "Тон, длина и режим общения") {
                openOptionsChild { showAiPersonalitySettings() }
            }, fullLp())
            addView(settingAction("Голос и озвучка", "Русские голоса Android") {
                openOptionsChild { showVoiceSettings() }
            }, fullLp())
            addView(settingAction("Библиотека ИИ", "Установка и выбор локальной модели") {
                openOptionsChild { showLocalModels() }
            }, fullLp())
        }
        settingSection("Личные данные") {
            addView(settingAction("Локальный профиль") { openOptionsChild { showLocalProfile() } }, fullLp())
            addView(settingAction("История") { openOptionsChild { showHistory() } }, fullLp())
            addView(settingAction("Поиск по истории", "Сообщения и выполненные команды") {
                openOptionsChild { showHistorySearch() }
            }, fullLp())
        }
        settingSection("Обслуживание") {
            if (Build.VERSION.SDK_INT >= 33) {
                val allowed = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                addView(settingAction("Уведомления", if (allowed) "О завершении цепочек и работе островка" else "Разрешить уведомления о выполнении команд") {
                    if (!allowed && !prefs.getBoolean("notifications_asked",false)) {
                        prefs.edit().putBoolean("notifications_asked",true).apply()
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),731)
                    } else {
                        returningFromNotificationSettings = true
                        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
                    }
                })
            }
            addView(settingAction("Установить обновление", "Выбрать APK на устройстве") { chooseLocalUpdate() }, fullLp())
            val detail = if (java.io.File(filesDir, "rollback/vox_previous.apk").exists())
                "Вернуть предыдущую установленную версию VOX"
            else "Копия появится после установки следующего обновления через VOX"
            addView(settingAction("Откатить обновление", detail) { rollbackUpdate() }, fullLp())
        }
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

    // Append the quiet finish without renumbering the five persisted pattern IDs.
    private val patternChoices = listOf("Круги", "Диагонали", "Сетка", "Звёзды", "Точки", "Без узора")
    private val noPattern = patternChoices.lastIndex
    private fun patternIndex(chain: Boolean): Int {
        val key = if (chain) "chain_window_pattern" else "backdrop_pattern"
        val fallback = if (prefs.contains("${key}_opacity")) 0 else noPattern
        return prefs.getInt(key, fallback).coerceIn(0, noPattern)
    }

    private inner class GiftBackdropDrawable(
        private val palette: GiftPalette,
        private val radius: Int = 0,
        private val borderColor: Int = Color.TRANSPARENT,
        private val applyGlow: Boolean = true,
        private val applyTuning: Boolean = true,
        private val chainScope: Boolean = false
    ) : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val clip = Path()
        private var opacityScale = 255
        private var fill: android.graphics.Shader? = null
        private var light: android.graphics.Shader? = null
        private var patternColor = Color.TRANSPARENT
        private val pattern = patternIndex(chainScope)
        private val patternOpacity = if (pattern == noPattern || (!applyTuning && !applyGlow)) 0 else
            prefs.getInt(if (chainScope) "chain_window_pattern_opacity" else "backdrop_pattern_opacity", 24).coerceIn(0,100)

        // A palette edit creates a new drawable. Cache the shaders and rounded
        // clip until the bounds change instead of allocating them on each draw.
        override fun onBoundsChange(b: android.graphics.Rect) {
            if (b.isEmpty) return
            clip.rewind()
            if (radius > 0) clip.addRoundRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(),
                b.bottom.toFloat(), radius.toFloat(), radius.toFloat(), Path.Direction.CW)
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
            fill = android.graphics.LinearGradient(coords[0],coords[1],coords[2],coords[3],
                intArrayOf(c1,c2,c3),null,android.graphics.Shader.TileMode.CLAMP)
            patternColor = if (applyTuning) colorTuner(palette.symbol) else palette.symbol
            val glow = if (applyGlow) prefs.getInt(if (chainScope) "chain_window_glow" else "backdrop_glow", 0).coerceIn(0,100) else 0
            light = if (glow == 0) null else android.graphics.RadialGradient(
                b.left + b.width()*.76f, b.top + b.height()*.18f, b.width()*.82f,
                Color.argb(glow * 2, Color.red(patternColor), Color.green(patternColor), Color.blue(patternColor)),
                Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val save = canvas.save()
            if (radius > 0) canvas.clipPath(clip)
            p.style = Paint.Style.FILL
            p.alpha = opacityScale
            p.shader = fill
            canvas.drawRect(b,p)
            light?.let { p.shader = it; canvas.drawRect(b,p) }
            p.shader = null
            val opacity = patternOpacity
            if (opacity > 0) {
                p.color = patternColor
                p.alpha = opacity * 2 * opacityScale / 255
                p.style = android.graphics.Paint.Style.STROKE
                p.strokeWidth = (1.0f + opacity / 70f) * resources.displayMetrics.density
                val step = (42 * resources.displayMetrics.density).coerceAtLeast(25f)
                when(pattern) {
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
                p.color = borderColor
                p.alpha = Color.alpha(borderColor) * opacityScale / 255
                p.style = Paint.Style.STROKE
                p.strokeWidth=1.4f*resources.displayMetrics.density
                canvas.drawRoundRect(b.left.toFloat(),b.top.toFloat(),b.right.toFloat(),b.bottom.toFloat(),radius.toFloat(),radius.toFloat(),p)
            }
            p.style=android.graphics.Paint.Style.FILL
            canvas.restoreToCount(save)
        }
        override fun setAlpha(alpha: Int) {
            opacityScale = alpha.coerceIn(0,255)
            invalidateSelf()
        }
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
        if (!uriText.isNullOrBlank() && !prefs.getBoolean("style_use_palette", false)) {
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

    private fun backdropPreview(): ImageView = ImageView(this).apply {
        tag = "vox.backdrop.preview"
        contentDescription = "Предпросмотр фона"
        background = surfaceFill(12)
        clipToOutline = true
        bindBackdropPreview(this)
    }

    private fun bindBackdropPreview(preview: ImageView) {
        // Share bitmap storage with the active wallpaper, never its drawable bounds.
        val source = rootView.background
        preview.scaleType = if (source is GiftBackdropDrawable) ImageView.ScaleType.FIT_XY else ImageView.ScaleType.CENTER_CROP
        preview.setImageDrawable(source?.constantState?.newDrawable(resources) ?: selectedBackdrop())
    }

    private fun applyBackdrop() {
        if (::rootView.isInitialized) {
            rootView.background = if (voxBootInProgress) android.graphics.drawable.ColorDrawable(Color.BLACK) else selectedBackdrop()
            if (::body.isInitialized && (currentTab == "styles" || currentTab == "customization")) {
                body.findViewWithTag<ImageView>("vox.backdrop.preview")?.let { bindBackdropPreview(it) }
            }
            invalidateLiquidGlassBackdrop()
            rootView.invalidate()
            // WebView transparency exposes the selected native backdrop on all screens.
            if (webUiReady) voxWebView?.evaluateJavascript("voxBackdropChanged()", null)
            syncPanelStyle()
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
        val selected = prefs.getString("interface_backdrop", "Onyx Black") ?: "Onyx Black"
        val usingPhoto = !prefs.getString("style_wallpaper_uri", null).isNullOrBlank() &&
            !prefs.getBoolean("style_use_palette", false)
        fun backdropValue(key: String, value: Int) {
            prefs.edit().putInt(key, value).apply()
            if (!usingPhoto) applyBackdrop()
        }
        settingSection("Палитра фона", if (usingPhoto) "Сейчас установлено фото. Выберите палитру для настройки цвета и узора." else "") {
            addView(backdropPreview(), fullLp(top = 9, bottom = 4).apply { height = dp(96) })
            addView(paletteRow(selected) { name ->
                prefs.edit().putString("interface_backdrop", name).putBoolean("style_use_palette", true).apply()
                applyBackdrop()
                if (usingPhoto) showInterfaceCustomization()
            }, fullLp())
            fun tune(title: String, key: String, low: Int, high: Int, initial: Int) {
                addView(tuningRow(title, prefs.getInt(key, initial), low, high) {
                    backdropValue(key, it)
                }, fullLp())
            }
            tune("Яркость", "backdrop_brightness", -70, 70, 0)
            tune("Насыщенность", "backdrop_saturation", 0, 180, 100)
            tune("Сила свечения", "backdrop_glow", 0, 100, 0)
            val pattern = patternIndex(false)
            addView(choiceRow("Узор", patternChoices, pattern) {
                backdropValue("backdrop_pattern", it)
                showInterfaceCustomization()
            }, fullLp())
            if (pattern != noPattern) tune("Видимость узора", "backdrop_pattern_opacity", 0, 100, 24)
            addView(choiceRow("Направление градиента", listOf("Сверху вниз", "Слева направо", "Диагональ ↘", "Диагональ ↗"),
                prefs.getInt("backdrop_gradient", 0)) { backdropValue("backdrop_gradient", it) }, fullLp())
            addView(settingAction("Сбросить параметры фона") {
                prefs.edit().remove("backdrop_brightness").remove("backdrop_saturation")
                    .remove("backdrop_glow").remove("backdrop_pattern_opacity")
                    .remove("backdrop_pattern").remove("backdrop_gradient").apply()
                applyBackdrop()
                showInterfaceCustomization()
            }, fullLp())
        }
        val families = listOf("Системный" to "sans-serif", "Современный" to "sans-serif-medium",
            "Тонкий" to "sans-serif-light", "Узкий" to "sans-serif-condensed", "С засечками" to "serif",
            "Моноширинный" to "monospace")
        val fontColors = intArrayOf(Color.rgb(240,242,243), Color.rgb(180,225,235), Color.rgb(170,225,205),
            Color.rgb(205,190,245), Color.rgb(245,220,190), Color.rgb(185,192,200))
        fun refreshText() {
            applyTypography(rootView)
            syncPanelStyle()
        }
        settingSection("Шрифты и текст") {
            val family = prefs.getString("font_family", "sans-serif")
            addView(choiceRow("Гарнитура", families.map { it.first }, families.indexOfFirst { it.second == family }) {
                prefs.edit().putString("font_family", families[it].second).apply()
                refreshText()
            }, fullLp())
            addView(choiceRow("Начертание", listOf("Обычный", "Жирный", "Курсив", "Жирный курсив"),
                prefs.getInt("font_style", 0)) {
                prefs.edit().putInt("font_style", it).apply()
                refreshText()
            }, fullLp())
            addView(choiceRow("Цвет текста", listOf("Белый", "Ледяной", "Мятный", "Лавандовый", "Тёплый", "Серебро"),
                prefs.getInt("font_color_index", 0), fontColors) {
                prefs.edit().putInt("font_color_index", it).apply()
                refreshText()
            }, fullLp())
            addView(tuningRow("Размер текста", prefs.getInt("font_scale", 100), 75, 145) {
                prefs.edit().putInt("font_scale", it).apply()
                refreshText()
            }, fullLp())
            addView(settingAction("Сбросить шрифт") {
                prefs.edit().remove("font_family").remove("font_style").remove("font_color_index").remove("font_scale").apply()
                refreshText()
                showInterfaceCustomization()
            }, fullLp())
        }
        val islandPrefs = IslandPrefs(this)
        var config = islandPrefs.load()
        fun saveIsland(next: IslandConfig) {
            config = next
            islandPrefs.save(config)
            try {
                startService(Intent(this, FloatingService::class.java).setAction(FloatingService.ACTION_APPEARANCE_CHANGED))
            } catch (_: Exception) {
                setStatus("Оформление сохранено и применится при запуске островка")
            }
        }
        fun LinearLayout.islandToggle(title: String, checked: Boolean, update: (Boolean) -> IslandConfig) {
            addView(preferenceSwitch(title, checked) { saveIsland(update(it)) }, fullLp())
        }
        fun LinearLayout.islandSlider(title: String, low: Int, high: Int, current: Int, suffix: String = "%",
                                      update: (Int) -> IslandConfig) {
            addView(tuningRow(title, current, low, high, suffix) { saveIsland(update(it)) }, fullLp())
        }
        settingSection("Плавающий островок", "Оформление поверх других приложений.") {
            val styles = listOf(
                "Матовое стекло" to IslandStyle.MATTE_GLASS,
                "Прозрачное стекло" to IslandStyle.TRANSPARENT_GLASS,
                "Искажённое стекло" to IslandStyle.DISTORTED_GLASS,
                "Liquid Glass" to IslandStyle.LIQUID_GLASS,
                "Тонированное стекло" to IslandStyle.TINTED_GLASS,
                "Классическое стекло" to IslandStyle.CLASSIC_GLASS
            )
            val active = styles.indexOfFirst { it.second == config.style }.let {
                if (it >= 0) it else if (config.style == IslandStyle.APPLE_GLASS) 3 else 5
            }
            addView(choiceRow("Тип стекла", styles.map { it.first }, active) {
                saveIsland(config.copy(style = styles[it].second))
            }, fullLp())
            islandSlider("Непрозрачность", 45, 230, config.glassOpacity, " / 255") { config.copy(glassOpacity = it) }
            islandSlider("Интенсивность свечения", 0, 100, config.glowIntensity) { config.copy(glowIntensity = it) }
            islandSlider("Скорость анимации", 30, 250, config.animationSpeed) { config.copy(animationSpeed = it) }
        }
        settingSection("Оформление островка") {
            islandToggle("Подсветка при обработке", config.thinkingBorderEnabled) { config.copy(thinkingBorderEnabled = it) }
            islandToggle("Радужная окантовка", config.rainbowEdgeEnabled) { config.copy(rainbowEdgeEnabled = it) }
            islandToggle("Цвет при разговоре", config.conversationColorEnabled) { config.copy(conversationColorEnabled = it) }
            islandToggle("Кольцо вокруг логотипа", config.pixelOrbitEnabled) { config.copy(pixelOrbitEnabled = it) }
            islandToggle("Праздничные огни", config.holidayGarlandEnabled) { config.copy(holidayGarlandEnabled = it) }
            islandToggle("Искры", config.holidaySparklesEnabled) { config.copy(holidaySparklesEnabled = it) }
            islandToggle("Снег на островке", config.holidaySnowEnabled) { config.copy(holidaySnowEnabled = it) }
            islandSlider("Интенсивность снега", 5, 100, config.holidaySnowIntensity) { config.copy(holidaySnowIntensity = it) }
            islandSlider("Скорость снегопада", 30, 250, config.holidaySnowSpeed) { config.copy(holidaySnowSpeed = it) }
        }
        settingSection("Снегопад в приложении", "Этот эффект настраивается отдельно от снега на островке.") {
            addView(preferenceSwitch("Показывать снег", prefs.getBoolean("snow_enabled", false)) {
                prefs.edit().putBoolean("snow_enabled", it).apply()
                updateSnowControls()
                snowOverlay?.resetAnimation()
            }, fullLp())
            fun snowSlider(title: String, key: String, low: Int, high: Int, initial: Int, suffix: String = "%") {
                addView(tuningRow(title, prefs.getInt(key, initial), low, high, suffix) {
                    prefs.edit().putInt(key, it).apply()
                    snowOverlay?.resetAnimation()
                }, fullLp())
            }
            snowSlider("Скорость падения", "snow_speed", 30, 300, 100)
            snowSlider("Размер снежинок", "snow_size", 1, 8, 3, " dp")
            snowSlider("Накопление снега", "snow_accumulation_rate", 0, 100, 35)
            addView(choiceRow("Количество частиц", listOf("Экономное · 35", "Стандартное · 75", "Высокое · 130", "Максимальное · 180"),
                prefs.getInt("snow_quality", 1)) {
                prefs.edit().putInt("snow_quality", it).apply()
                snowOverlay?.resetAnimation()
            }, fullLp())
            addView(choiceRow("Вид снежинок", listOf("Классические", "Кристаллы", "Звёздочки", "Мягкие хлопья"),
                prefs.getInt("snow_style", 0)) {
                prefs.edit().putInt("snow_style", it).apply()
                snowOverlay?.invalidate()
            }, fullLp())
        }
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

    private fun dividerLine(top: Int = 0, bottom: Int = 0) = View(this).apply {
        // An empty View with WRAP_CONTENT inside a ScrollView can fill the viewport.
        layoutParams = fullLp(top,bottom).apply { height = 1 }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setBackgroundColor(Color.argb(55,255,255,255))
    }

    private fun showVoiceSettings() {
        currentTab = "voice"
        updateSnowControls()
        showNativeContent()
        body.removeAllViews()
        val voices = tts?.voices?.filter { it.locale.language == "ru" }?.sortedWith(
            compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.latency }.thenBy { it.name }
        ) ?: emptyList()
        if (voices.isEmpty()) {
            settingSection("Русские голоса не найдены", "Добавьте русский голос в настройках синтеза речи Android.") {
                addView(settingAction("Проверить ещё раз") { showVoiceSettings() }, fullLp())
            }
        } else {
            val selected = prefs.getString("tts_voice", "") ?: ""
            val names = voices.mapIndexed { i, voice ->
                val quality = if (voice.quality >= android.speech.tts.Voice.QUALITY_HIGH) "Высокое качество" else "Стандартное качество"
                val name = when {
                    voice.name.equals("ru-RU-language",true) -> "Русский · системный голос"
                    voice.name.startsWith("ru-",true) -> "Русский голос ${i + 1}"
                    else -> voice.name
                }
                name + "\n" + quality + if (voice.isNetworkConnectionRequired) " · Нужна сеть" else " · Локально"
            }
            settingSection("Системный синтез речи", "VOX запомнит выбранный голос на этом телефоне.") {
                addView(choiceRow("Русский голос", names, voices.indexOfFirst { it.name == selected }) {
                    prefs.edit().putString("tts_voice", voices[it].name).apply()
                    applyPreferredVoice()
                    setStatus("Голос обновлён")
                }, fullLp())
            }
            body.addView(actionChip("Проверить звучание") {
                speak("Привет. Я VOX. Готов выполнять твои команды.")
            }, fullLp(bottom = 12))
        }
        body.addView(label("Доступные голоса определяет Android. Голос ElevenLabs Nikolay требует отдельного онлайн-сервиса.", 13f, muted),
            fullLp(bottom = 12))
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
        settingSection("Автоматизация") {
            addView(settingAction("Новая цепочка", "Свяжите несколько действий в один сценарий.") { buildChainEditor(null) })
        }
        val phrase = entryField("Например, открой рабочее").apply {
            setText(formPhrase)
            addTextChangedListener(onText { formPhrase = it })
        }
        val payload = entryField("").apply { setText(formPayload); addTextChangedListener(onText { formPayload = it }) }
        fun updatePayload() {
            payload.visibility = if (formAction == 0 || formAction == 3) View.VISIBLE else View.GONE
            payload.hint = if (formAction == 0) "Название приложения" else "Время, например 07:30"
        }
        updatePayload()
        settingSection("Своя команда", "Для запуска произнесите фразу в чате или через островок.") {
            addView(label("Фраза для запуска",14f,white), fullLp(top=12,bottom=8))
            addView(phrase,fullLp())
            addView(choiceRow("Действие", listOf("Открыть приложение","Открыть Wi-Fi","Открыть настройки","Поставить будильник"),formAction) {
                if (formAction != it) payload.text.clear()
                formAction = it
                updatePayload()
            },fullLp())
            addView(payload,fullLp(bottom=12))
        }
        body.addView(primaryAction("Сохранить команду") {
            val p = phrase.text.toString().trim()
            val v = payload.text.toString().trim()
            if (p.length < 2) { invalidInput(phrase, "Введите фразу для команды"); return@primaryAction }
            val kind = when (formAction) { 0 -> "app"; 1 -> "wifi"; 2 -> "settings"; else -> "alarm" }
            if ((kind == "app" || kind == "alarm") && v.isBlank()) {
                invalidInput(payload, "Укажите приложение или время")
                return@primaryAction
            }
            val arr = loadCommands()
            arr.put(JSONObject().put("phrase", p).put("type", kind).put("value", v))
            prefs.edit().putString("custom_commands", arr.toString()).apply()
            setStatus("Команда сохранена на телефоне")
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
        val labels = apps.map { pm.getApplicationLabel(it).toString() }
        showChoices("Открыть приложение", labels, -1) { which ->
            val launch = pm.getLaunchIntentForPackage(apps[which].packageName)
            if (launch != null && runCatching { startActivity(launch) }.isSuccess) {
                setStatus("Открыто: " + labels[which])
                addHistory("Открыть " + labels[which], "Выполнено")
            } else setStatus("Не удалось открыть приложение")
        }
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
        var pending: java.io.File? = null
        try {
            if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) return
            val staged = java.io.File.createTempFile("vox_seed_", ".apk", folder)
            pending = staged
            assets.open("rollback/vox_previous.apk").use { input ->
                staged.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            val info = packageManager.getPackageArchiveInfo(staged.absolutePath, 0) ?: return
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            // Publish only the validated copy. A user-initiated backup always takes priority.
            runOnUiThread {
                if (backup.length() > 0L || !staged.renameTo(backup)) {
                    staged.delete()
                    return@runOnUiThread
                }
                prefs.edit().putLong("rollback_version_code", version)
                    .putString("rollback_version_name", info.versionName ?: "предыдущая").apply()
            }
            pending = null
        } catch (_: Exception) {
            // Some variants have no bundled backup. Keep the existing copy intact.
        } finally {
            pending?.delete()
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
            controls.prompt("Откат пока недоступен", "Резервная копия появится перед установкой следующего обновления через VOX.", "Понятно", null) {}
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
            controls.prompt("Вернуть предыдущую версию?", "Версия ${prefs.getString("rollback_version_name", "из резервной копии")} заменит текущую. Чаты, планы и настройки останутся на телефоне.", "Продолжить") {
                installRollbackApk(backup)
            }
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
                    prefs.edit().putString("style_wallpaper_uri", uri.toString()).remove("style_use_palette").apply()
                    applyBackdrop()
                    if (currentTab == "styles") showStyles()
                    else if (currentTab == "customization") showInterfaceCustomization()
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
        prefs.edit().putString("plans", all.toString()).remove("smart_schedule_date").apply()
    }

    private fun updatePlanDone(id: String, done: Boolean) {
        val all = loadPlans()
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i) ?: continue
            if (p.optString("id") == id) p.put("done", done)
        }
        prefs.edit().putString("plans", all.toString()).remove("smart_schedule_date").apply()
    }

    private fun deletePlan(id: String) {
        val all = loadPlans()
        val next = JSONArray()
        for (i in 0 until all.length()) {
            val p = all.optJSONObject(i) ?: continue
            if (p.optString("id") != id) next.put(p)
        }
        prefs.edit().putString("plans", next.toString()).remove("smart_schedule_date").apply()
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
            chat.put("title", text.take(80))
        saveChat(chat)
        webAppendMessage(role, text)
        if (currentTab == "chain_assistant") {
            body.findViewWithTag<LinearLayout>("chain_messages")?.let { renderChainChat(it, messages) }
        }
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
                    confirmRemoval("Удалить чат?", "Диалог «${chat.optString("title", "Новый чат")}» будет удалён без возможности восстановления.") {
                            item.animate().cancel()
                            item.animate().alpha(0f).translationX(-dp(26).toFloat()).scaleY(0.82f)
                                .setDuration(220L)
                                .setInterpolator(android.view.animation.AccelerateInterpolator())
                                .withEndAction { deleteChat(id) }
                                .start()
                        }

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

    private var feedback: TextView? = null
    private val clearFeedback = Runnable {
        feedback?.let { (it.parent as? ViewGroup)?.removeView(it) }
        feedback = null
    }

    private fun showFeedback(message: String) {
        val frame = nativeScroll?.parent as? FrameLayout ?: return
        frame.removeCallbacks(clearFeedback)
        clearFeedback.run()
        if (message.isBlank()) return
        val note = label(message, 14f, white).apply {
            background = controls.sheet()
            setPadding(dp(18),dp(12),dp(18),dp(12))
            maxWidth = minOf(dp(500), (frame.width - dp(32)).coerceAtLeast(dp(120)))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            gravity = Gravity.CENTER
            elevation = dp(4).toFloat()
        }
        feedback = note
        frame.addView(note, FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(if (trayVisible) 166 else 98)
        })
        val timeout = if (Build.VERSION.SDK_INT >= 29) getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(3200, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT) else 3200
        frame.postDelayed(clearFeedback,timeout.toLong())
    }

    private fun setStatus(value: String) {
        statusText = value
        statusView?.text = value
        if (nativeScroll?.visibility == View.VISIBLE) showFeedback(value)
        else if (webUiReady) voxWebView?.evaluateJavascript("voxToast(${JSONObject.quote(value)})", null)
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
        if (requestCode == 731 && currentTab == "settings") showSettings()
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
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                // Dark smoke tint: translucent and softly frosted, never milky white.
                color = Color.argb(68, 34, 42, 43)
            }
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1).toFloat()
                color = Color.argb(18, 238, 242, 232)
            }
            private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1).toFloat()
                color = Color.argb(22, 245, 247, 239)
            }
            private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1).toFloat()
                color = Color.argb(42, 0, 0, 0)
            }
            override fun draw(canvas: Canvas) {
                val rect = android.graphics.RectF(bounds).apply { inset(0.5f, 0.5f) }
                val r = dp(radius).toFloat()
                canvas.drawRoundRect(rect, r, r, fillPaint)
                canvas.drawRoundRect(rect, r, r, borderPaint)
                val save = canvas.save()
                val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawLine(rect.left + r * 0.45f, rect.top + dp(1), rect.right - r * 0.45f, rect.top + dp(1), highlightPaint)
                canvas.drawLine(rect.left + r * 0.45f, rect.bottom - dp(1), rect.right - r * 0.45f, rect.bottom - dp(1), shadePaint)
                canvas.restoreToCount(save)
            }
            override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; borderPaint.alpha = alpha; invalidateSelf() }
            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
                fillPaint.colorFilter = colorFilter; borderPaint.colorFilter = colorFilter; invalidateSelf()
            }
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
