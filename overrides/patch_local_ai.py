from pathlib import Path
import sys
root = Path(sys.argv[1])
local_ai = root / "LocalAi.kt"
main = root / "MainActivity.kt"

def once(text, old, new, label):
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"Patch {label}: expected exactly one match, got {count}")
    return text.replace(old, new, 1)

s = local_ai.read_text(encoding="utf-8")
s = once(s,
    '    val fileName: String, val url: String, val minimumBytes: Long, val contextSize: Int, val threads: Int,\n)',
    '    val fileName: String, val url: String, val minimumBytes: Long, val contextSize: Int, val threads: Int,\n' +
    '    val category: String = "Универсальные", val level: String = "Умная",\n' +
    '    val recommendedRamGb: Int = 6, val sha256: String = "",\n)',
    "model metadata")
s = once(s, '    )\n\n    fun catalog(): List<VoxModelInfo> = models',
          '    ) + VoxExtraModels.models\n\n    fun catalog(): List<VoxModelInfo> = models',
          "append verified models")
s = once(s, '    fun catalog(): List<VoxModelInfo> = models\n',
          '    fun catalog(): List<VoxModelInfo> = models.map { model -> when (model.id) {\n' +
          '        "chat05", "coder05" -> model.copy(category = if (model.id.startsWith("coder")) "Программирование" else "Универсальные", level = "Лёгкая", recommendedRamGb = 3)\n' +
          '        "chat15", "coder15" -> model.copy(category = if (model.id.startsWith("coder")) "Программирование" else "Универсальные", recommendedRamGb = 4)\n' +
          '        "coder3" -> model.copy(category = "Программирование", recommendedRamGb = 6)\n' +
          '        else -> model\n' +
          '    } }\n' +
          '    fun compatibilityReason(context: Context, id: String): String? {\n' +
          '        val model = models.firstOrNull { it.id == id } ?: return "Модель не найдена"\n' +
          '        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager\n' +
          '        val memory = android.app.ActivityManager.MemoryInfo()\n' +
          '        activityManager?.getMemoryInfo(memory)\n' +
          '        val totalGb = memory.totalMem / (1024.0 * 1024.0 * 1024.0)\n' +
          '        if (totalGb > 0 && totalGb < model.recommendedRamGb) return "Нужно не менее " + model.recommendedRamGb + " ГБ RAM; в телефоне около " + totalGb.toInt() + " ГБ"\n' +
          '        val free = android.os.StatFs(context.filesDir.absolutePath).availableBytes\n' +
          '        if (free < model.minimumBytes + 350_000_000L) return "Недостаточно свободного места для загрузки и запуска"\n' +
          '        return null\n' +
          '    }\n\n' +
          '    fun deleteModel(context: Context, id: String): Boolean {\n' +
          '        val model = models.firstOrNull { it.id == id } ?: return false\n' +
          '        val file = File(File(context.filesDir, "vox_models"), model.fileName)\n' +
          '        val removed = !file.exists() || file.delete()\n' +
          '        if (loadedPath == file.absolutePath) { loadedModel = null; loadedPath = null }\n' +
          '        return removed\n' +
          '    }\n',
          "device compatibility and model deletion")

s = once(s,
    '    fun selectModel(context: Context, id: String) {\n' +
    '        require(models.any { it.id == id }) { "Неизвестная модель" }\n' +
    '        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).edit().putString(PREF_MODEL, id).apply()\n' +
    '    }',
    '    fun selectModel(context: Context, id: String) {\n' +
    '        require(models.any { it.id == id }) { "Неизвестная модель" }\n' +
    '        if (selectedModelId(context) != id) { loadedModel = null; loadedPath = null; System.gc() }\n' +
    '        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).edit().putString(PREF_MODEL, id).apply()\n' +
    '    }',
    "release old native model when switching")
s = once(s,
    '                if (partial.length() < model.minimumBytes) throw IllegalStateException("Файл модели скачался не полностью: " + partial.length() + " байт")\n' +
    '                if (!hasValidGgufHeader(partial)) {\n' +
    '                    partial.delete()\n' +
    '                    throw IllegalStateException("Загруженный файл не является моделью GGUF")\n' +
    '                }\n' +
    '                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить повреждённую модель")',
    '                if (partial.length() < model.minimumBytes) throw IllegalStateException("Файл модели скачался не полностью: " + partial.length() + " байт")\n' +
    '                if (model.sha256.isNotBlank()) {\n' +
    '                    val digest = java.security.MessageDigest.getInstance("SHA-256")\n' +
    '                    partial.inputStream().use { input ->\n' +
    '                        val block = ByteArray(1024 * 1024)\n' +
    '                        while (true) { val n = input.read(block); if (n < 0) break; digest.update(block, 0, n) }\n' +
    '                    }\n' +
    '                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }\n' +
    '                    if (!actual.equals(model.sha256, ignoreCase = true)) { partial.delete(); throw IllegalStateException("Контрольная сумма модели не совпала; файл удалён") }\n' +
    '                }\n' +
    '                if (!hasValidGgufHeader(partial)) {\n' +
    '                    partial.delete()\n' +
    '                    throw IllegalStateException("Загруженный файл не является моделью GGUF")\n' +
    '                }\n' +
    '                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить повреждённую модель")',
    "model sha256 verification")
local_ai.write_text(s, encoding="utf-8")

s = main.read_text(encoding="utf-8")
s = s.replace('            "local_models" -> showLocalModels()', '            "model_picker" -> showModelPicker()\n            "local_models" -> showLocalModels()')
s = once(s, '        "local_models" -> "Локальные модели"\n',
          '        "local_models" -> "Библиотека ИИ"\n        "model_picker" -> "Выбор модели"\n',
          "native screen title")
s = once(s,
    '@JavascriptInterface fun showModels() { runIfWebUiReady { openNativeScreen("local_models") } }',
    '@JavascriptInterface fun showModels() { runIfWebUiReady { openNativeScreen("model_picker") } }\n' +
    '        @JavascriptInterface fun showModelLibrary() { runIfWebUiReady { openNativeScreen("local_models") } }',
    "separate picker bridge")

start = s.find('    private fun showLocalModels() {')
end = s.find('    private fun showAiPersonalitySettings() {', start)
if start < 0 or end < 0 or end <= start:
    raise SystemExit("Cannot locate showLocalModels() replacement boundaries")

replacement = r'''    private fun showModelPicker() {
        currentTab = "model_picker"
        updateSnowControls()
        showNativeContent()
        nativeScroll?.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        pageHeader.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(18,255,255,255), Color.argb(3,255,255,255))).apply { cornerRadius = dp(20).toFloat(); setStroke(dp(1), Color.argb(42,255,255,255)) }
        body.removeAllViews()
        body.addView(label("АКТИВНЫЙ ЛОКАЛЬНЫЙ ИИ", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(7)) })
        body.addView(label("Выбор модели", 27f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Здесь отображаются только модели, уже установленные на телефоне.", 12f, muted).apply { setPadding(0, 0, 0, dp(14)) })
        val installed = VoxLocalAi.catalog().filter { VoxLocalAi.isInstalled(this, it.id) }
        if (installed.isEmpty()) body.addView(label("Пока нет установленных моделей.", 14f, white, true).apply { setPadding(dp(2), dp(12), dp(2), dp(8)) })
        installed.forEach { model ->
            val selected = model.id == VoxLocalAi.selectedModelId(this)
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(13), dp(15), dp(13))
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(17,255,255,255), Color.argb(4,255,255,255))).apply {
                    cornerRadius = dp(20).toFloat()
                    setStroke(dp(1), Color.argb(48,255,255,255))
                }
                addView(label(model.name, 15f, white, true))
                addView(label(model.parameterLabel + " · " + model.sizeLabel, 11f, muted).apply { setPadding(0, dp(4), 0, dp(8)) })
                addView(label(if (selected) "СЕЙЧАС ИСПОЛЬЗУЕТСЯ" else "НАЖМИТЕ, ЧТОБЫ ВЫБРАТЬ", 10f, if (selected) Color.rgb(115,220,165) else accent, true))
                setOnClickListener {
                    VoxLocalAi.selectModel(this@MainActivity, model.id)
                    setStatus("Выбрана локальная модель: " + model.name)
                    showConversation()
                }
                isClickable = true
                isFocusable = true
            }
            body.addView(item, fullLp(bottom = 9))
        }
        val libraryButton = TextView(this).apply {
            text = "Открыть библиотеку ИИ  ›"
            textSize = 14f
            setTextColor(white)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(23,255,255,255), Color.argb(5,255,255,255))).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.argb(62,255,255,255))
            }
            setOnClickListener { showLocalModels() }
        }
        body.addView(libraryButton, fullLp(top = 8, bottom = 10))
        animateScreen()
    }

    private fun showLocalModels() {
        currentTab = "local_models"
        updateSnowControls()
        showNativeContent()
        nativeScroll?.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        pageHeader.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(18,255,255,255), Color.argb(3,255,255,255))).apply { cornerRadius = dp(20).toFloat(); setStroke(dp(1), Color.argb(42,255,255,255)) }
        body.removeAllViews()

        fun glassBackground(radius: Int = 20): GradientDrawable =
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(19,255,255,255), Color.argb(3,255,255,255))).apply {
                cornerRadius = dp(radius).toFloat()
                setStroke(dp(1), Color.argb(48,255,255,255))
            }
        fun glassButton(title: String, enabled: Boolean = true, action: () -> Unit): TextView =
            TextView(this).apply {
                text = title
                textSize = 12f
                setTextColor(if (enabled) white else muted)
                gravity = Gravity.CENTER
                setPadding(dp(13), dp(11), dp(13), dp(11))
                background = glassBackground(16)
                alpha = if (enabled) 1f else .45f
                isEnabled = enabled
                setOnClickListener { if (enabled) action() }
            }

        body.addView(label("ЛОКАЛЬНЫЕ МОДЕЛИ · ANDROID", 10f, accent, true).apply { setPadding(0, dp(8), 0, dp(7)) })
        body.addView(label("Библиотека ИИ", 27f, white, true).apply { setPadding(0, 0, 0, dp(5)) })
        body.addView(label("Настоящие модели на телефоне. После установки работают без интернета.", 12f, muted).apply { setPadding(0, 0, 0, dp(13)) })
        val installedCount = VoxLocalAi.catalog().count { VoxLocalAi.isInstalled(this, it.id) }
        val storage = android.os.StatFs(filesDir.absolutePath).let { it.availableBytes / (1024L * 1024L * 1024L) }
        body.addView(label("Установлено: $installedCount · Свободно: около $storage ГБ", 11f, muted).apply { setPadding(dp(2), 0, 0, dp(12)) })

        val search = EditText(this).apply {
            hint = "Найти модель"
            textSize = 14f
            setTextColor(white)
            setHintTextColor(Color.argb(145,220,225,232))
            setSingleLine(true)
            background = glassBackground(17)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        body.addView(search, fullLp(bottom = 10))
        val categories = listOf("Все", "Универсальные", "Рассуждения", "Программирование", "Зрение", "Голос", "Лёгкие")
        var activeCategory = "Все"
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val categoryScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow, ViewGroup.LayoutParams(-2, -2))
        }
        body.addView(categoryScroll, fullLp(bottom = 12))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(list, fullLp())

        fun render() {
            list.removeAllViews()
            val query = search.text?.toString()?.trim()?.lowercase() ?: ""
            val all = VoxLocalAi.catalog().filter { model ->
                val categoryMatch = activeCategory == "Все" ||
                    (activeCategory == "Лёгкие" && model.level == "Лёгкая") ||
                    model.category.equals(activeCategory, true)
                categoryMatch && (query.isBlank() || model.name.lowercase().contains(query) ||
                    model.description.lowercase().contains(query) || model.parameterLabel.lowercase().contains(query))
            }
            if (all.isEmpty()) list.addView(label("Ничего не найдено.", 13f, muted).apply { setPadding(dp(4), dp(16), dp(4), dp(16)) })
            all.forEach { model ->
                val installed = VoxLocalAi.isInstalled(this@MainActivity, model.id)
                val selected = model.id == VoxLocalAi.selectedModelId(this@MainActivity)
                val incompatible = VoxLocalAi.compatibilityReason(this@MainActivity, model.id)
                val cardView = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    background = glassBackground(21)
                }
                val top = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(model.icon, 24f, Color.WHITE, true).apply {
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.argb(18,255,255,255))
                            setStroke(dp(1), Color.argb(65,255,255,255))
                        }
                    }, LinearLayout.LayoutParams(dp(47), dp(47)))
                    val info = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(11), 0, 0, 0)
                        addView(label(model.name, 14f, white, true))
                        addView(label(model.category + " · " + model.level, 10f, accent).apply { setPadding(0, dp(4), 0, 0) })
                    }
                    addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                    if (installed) addView(label(if (selected) "✓" else "УСТАНОВЛЕНА", 10f, Color.rgb(112,220,160), true))
                }
                cardView.addView(top)
                cardView.addView(label(model.parameterLabel + " · " + model.sizeLabel + " · RAM от " + model.recommendedRamGb + " ГБ", 10.5f, muted).apply { setPadding(0, dp(9), 0, dp(5)) })
                cardView.addView(label(model.description, 11f, white).apply { setPadding(0, 0, 0, dp(5)) })
                cardView.addView(label(model.requirements, 10f, muted).apply { setPadding(0, 0, 0, dp(10)) })
                if (!installed && incompatible != null) cardView.addView(label("Недоступна для этого устройства: " + incompatible, 10f, Color.rgb(235,174,125)).apply { setPadding(0, 0, 0, dp(8)) })
                val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                if (installed) {
                    actions.addView(glassButton(if (selected) "Активна" else "Выбрать") {
                        VoxLocalAi.selectModel(this@MainActivity, model.id)
                        setStatus("Выбрана модель " + model.name)
                        render()
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    actions.addView(glassButton("Удалить") {
                        if (VoxLocalAi.deleteModel(this@MainActivity, model.id)) {
                            if (selected) VoxLocalAi.catalog().firstOrNull { it.id != model.id && VoxLocalAi.isInstalled(this@MainActivity, it.id) }?.let {
                                VoxLocalAi.selectModel(this@MainActivity, it.id)
                            }
                            render()
                        } else setStatus("Не удалось удалить файл модели")
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(7) })
                } else {
                    actions.addView(glassButton("Скачать · " + model.sizeLabel, incompatible == null) {
                        val progressText = label("Подготовка загрузки…", 10.5f, accent, true)
                        val progress = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 100
                            progressTintList = android.content.res.ColorStateList.valueOf(accent)
                        }
                        cardView.addView(progressText)
                        cardView.addView(progress, fullLp(top = 7))
                        Thread {
                            try {
                                runBlocking {
                                    VoxLocalAi.installModel(applicationContext, model.id) { stage, percent ->
                                        runOnUiThread {
                                            if (!isFinishing && !isDestroyed) {
                                                progressText.text = stage
                                                progress.progress = percent
                                            }
                                        }
                                    }
                                }
                                runOnUiThread {
                                    if (!isFinishing && !isDestroyed) {
                                        setStatus("Модель установлена: " + model.name)
                                        render()
                                    }
                                }
                            } catch (error: Throwable) {
                                runOnUiThread {
                                    if (!isFinishing && !isDestroyed) {
                                        progressText.text = "Ошибка: " + (error.message ?: "неизвестно")
                                        setStatus("Не удалось установить модель")
                                    }
                                }
                            }
                        }.start()
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                cardView.addView(actions, fullLp())
                list.addView(cardView, fullLp(bottom = 9))
            }
        }

        categories.forEach { category ->
            val chip = TextView(this).apply {
                text = category
                textSize = 10.5f
                setTextColor(if (activeCategory == category) white else muted)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = glassBackground(18)
                setOnClickListener {
                    activeCategory = category
                    for (i in 0 until chipRow.childCount) {
                        val chipView = chipRow.getChildAt(i) as? TextView ?: continue
                        chipView.setTextColor(if (chipView.text == activeCategory) white else muted)
                    }
                    render()
                }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        render()
        animateScreen()
    }

'''
s = s[:start] + replacement + s[end:]
main.write_text(s, encoding="utf-8")
print("Patched local model catalog metadata, device checks, picker and glass library UI.")
