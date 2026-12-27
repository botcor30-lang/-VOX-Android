package com.botcore.vox

import android.content.Context
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class VoxModelInfo(
    val id: String, val name: String, val parameterLabel: String, val sizeLabel: String,
    val icon: String, val iconColor: Int, val description: String, val requirements: String,
    val fileName: String, val url: String, val minimumBytes: Long, val contextSize: Int, val threads: Int,
)

object VoxLocalAi {
    private const val PREF_MODEL = "vox_selected_local_model"
    private val lock = Mutex()
    private var loadedModel: LlamaModel? = null
    private var loadedPath: String? = null

    private val models = listOf(
        VoxModelInfo("chat05", "Qwen Instruct · Mini", "0.5B параметров", "≈ 398 МБ", "◉", 0xFF62D995.toInt(),
            "Разговорная модель для обычного общения, вопросов и коротких задач.", "Для Android с 3–4 ГБ RAM · контекст 2K",
            "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            380_000_000L, 2048, 2),
        VoxModelInfo("chat15", "Qwen Instruct · Plus", "1.5B параметров", "≈ 986 МБ", "◈", 0xFF62D995.toInt(),
            "Более сильная модель для связного диалога, объяснений и контекста.", "Рекомендуется при 6 ГБ RAM и свободной памяти",
            "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            900_000_000L, 2048, 3),
        VoxModelInfo("coder05", "Qwen Coder · Mini", "0.5B параметров", "≈ 491 МБ", "✦", 0xFF397D78.toInt(),
            "Самая лёгкая модель для короткого HTML, CSS, JavaScript и простых исправлений.", "Для телефонов с 4 ГБ RAM · облегчённый контекст 1K · начни с неё",
            "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            450_000_000L, 1024, 2),
        VoxModelInfo("coder15", "Qwen Coder · Plus", "1.5B параметров", "≈ 986 МБ", "◈", 0xFF426AA8.toInt(),
            "Основной баланс для создания одностраничных сайтов, адаптивных интерфейсов, скриптов и отладки.", "Для устройств с запасом памяти · облегчённый контекст 1K",
            "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            900_000_000L, 1024, 2),
        VoxModelInfo("coder3", "Qwen Coder · Max", "3B параметров", "≈ 1.93 ГБ", "⬡", 0xFF7557B7.toInt(),
            "Самая сильная из мобильной линейки: более сложная вёрстка, логика JavaScript и длинные фрагменты кода.", "Только для устройств с большим запасом памяти · облегчённый контекст 1K",
            "Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            1_800_000_000L, 1024, 2)
    )

    fun catalog(): List<VoxModelInfo> = models
    fun selectedModelId(context: Context): String {
        val prefs = context.getSharedPreferences("vox_local", Context.MODE_PRIVATE)
        val stored = prefs.getString(PREF_MODEL, if (prefs.contains(PREF_MODEL)) "coder05" else "chat05") ?: "chat05"
        if (stored == "qwen05" || stored == "qwen15" || stored == "qwen3" || stored == "qwen7") {
            prefs.edit().putString(PREF_MODEL, "coder05").apply()
            return "coder05"
        }
        return if (models.any { it.id == stored }) stored else "coder05"
    }

    fun selectModel(context: Context, id: String) {
        require(models.any { it.id == id }) { "Неизвестная модель" }
        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).edit().putString(PREF_MODEL, id).apply()
    }

    private fun hasValidGgufHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return try {
            file.inputStream().use { input ->
                val magic = ByteArray(4)
                var read = 0
                while (read < magic.size) {
                    val count = input.read(magic, read, magic.size - read)
                    if (count < 0) return false
                    read += count
                }
                magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
            }
        } catch (_: Exception) { false }
    }

    fun isInstalled(context: Context, id: String): Boolean {
        val model = models.firstOrNull { it.id == id } ?: return false
        val file = File(File(context.filesDir, "vox_models"), model.fileName)
        return file.exists() && file.length() >= model.minimumBytes && hasValidGgufHeader(file)
    }

    suspend fun installModel(context: Context, id: String, onStatus: (String, Int) -> Unit = { _, _ -> }) = lock.withLock {
        val model = models.firstOrNull { it.id == id } ?: error("Неизвестная модель")
        val directory = File(context.filesDir, "vox_models").apply { mkdirs() }
        val target = File(directory, model.fileName)
        if (target.exists() && target.length() >= model.minimumBytes && hasValidGgufHeader(target)) {
            selectModel(context, id)
            onStatus("Модель проверена · уже установлена и выбрана", 100)
            return@withLock
        }
        if (target.exists()) target.delete()
        onStatus("Подготовка загрузки " + model.name + "…", 0)
        downloadModel(model, target, onStatus)
        selectModel(context, id)
        loadedModel = null
        loadedPath = null
        onStatus(model.name + " установлена и выбрана", 100)
    }

    private fun cleanAssistantText(raw: String): String {
        var text = raw
            .replace(Regex("(?is)<think>.*?</think>"), " ")
            .replace(Regex("(?is)<analysis>.*?</analysis>"), " ")
            .replace(Regex("(?is)<think>.*$"), " ")
            .replace(Regex("<\\|im_start\\|>\\s*(?:assistant|user|system)?"), " ")
            .replace(Regex("<\\|im_end\\|>|<\\|endoftext\\|>|<\\|im_sep\\|>|<\\|fim_suffix\\|>"), " ")
            .replace(Regex("(?i)^\\s*(?:ответ\\s*(?:vox)?|assistant|vox)\\s*:\\s*"), "")
            .trim()
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val compact = mutableListOf<String>()
        for (line in lines) {
            if (compact.lastOrNull()?.equals(line, ignoreCase = true) != true) compact.add(line)
        }
        text = compact.joinToString("\n").trim()
        if (text.length > 6500) text = text.take(6500).substringBeforeLast(' ')
        return text
    }

    suspend fun answer(context: Context, prompt: String, onStatus: (String) -> Unit = {}): String = lock.withLock {
        val model = models.firstOrNull { it.id == selectedModelId(context) } ?: models.first()
        val directory = File(context.filesDir, "vox_models").apply { mkdirs() }
        val modelFile = File(directory, model.fileName)
        if (!modelFile.exists() || modelFile.length() < model.minimumBytes || !hasValidGgufHeader(modelFile)) {
            if (modelFile.exists()) modelFile.delete()
            onStatus("Загружаю " + model.name + " на телефон · " + model.sizeLabel + " · один раз…")
            downloadModel(model, modelFile) { stage, _ -> onStatus(stage) }
        }
        if (loadedModel?.isLoaded != true || loadedPath != modelFile.absolutePath) {
            onStatus("Загружаю " + model.name + " в память телефона…")
            loadedModel = Llama.loadModel(modelFile.absolutePath,
                LlamaConfig(contextSize = model.contextSize, threads = model.threads,
                    temperature = if (model.id.startsWith("chat")) 0.62f else 0.72f,
                    topP = if (model.id.startsWith("chat")) 0.86f else 0.90f, topK = 40))
            loadedPath = modelFile.absolutePath
        }
        onStatus("VOX думает локально · " + model.name + "…")
        // Keep native inference within a realistic mobile memory budget.
        // Long chat histories and multi-thousand-token generations can terminate
        // the process inside the native runtime on phones with limited RAM.
        val safePrompt = prompt.takeLast(2600)
        val safeMaxTokens = when (model.id) {
            "chat05" -> 256
            "chat15" -> 384
            "coder05" -> 512
            "coder15" -> 512
            else -> 512
        }
        val prefs = context.getSharedPreferences("vox_local", Context.MODE_PRIVATE)
        val mode = prefs.getString("ai_mode", "chat") ?: "chat"
        val style = when (prefs.getInt("ai_style", 0).coerceIn(0, 3)) {
            1 -> "Стиль нейтральный: спокойно, прямо, без официоза и без лишней эмоциональности."
            2 -> "Стиль деловой: уверенно, ясно и по делу, но человеческим языком, без канцелярита."
            3 -> "Стиль дерзкий: живой, смелый, с иронией и острым юмором. Не будь хамом без причины."
            else -> "Стиль дружелюбный: общайся непринуждённо, как знакомый собеседник, а не оператор поддержки."
        }
        val swear = if (prefs.getBoolean("ai_swear", false))
            "МАТ РАЗРЕШЁН И ЖЕЛАТЕЛЕН ПО СИТУАЦИИ. Не просто имей разрешение: в неформальном разговоре естественно используй 1-2 крепких разговорных выражения, если это подходит контексту и тону пользователя. Не заменяй матом смысл, не ругай пользователя всерьёз, не вставляй ругательство в каждое предложение. В серьёзных и чувствительных темах сохраняй бережный тон."
        else "Мат не используй. Пиши естественно и без оскорблений."
        val concise = if (prefs.getBoolean("ai_concise", false))
            "Предпочитай короткие естественные ответы, если пользователь не просит подробностей."
        else "Подбирай длину ответа под вопрос: поддерживай беседу коротко, а сложные задачи объясняй подробно."
        val basePrompt = "Ты VOX, локальный русскоязычный ИИ-собеседник и помощник. Ты говоришь от первого лица, у тебя свой голос и манера речи. " +
            "Твоя задача — вести настоящий диалог, а не имитировать эхо пользователя. " +
            "КРИТИЧЕСКИ ВАЖНО: никогда не копируй сообщение пользователя, не цитируй его целиком, не пересказывай его другими словами и не начинай ответ с повторения его фразы. " +
            "Сразу реагируй на смысл: отвечай, спорь, шути, сочувствуй или уточняй по существу. Не поддакивай автоматически. Если пользователь высказал мнение, можешь иметь собственную позицию и аргументированно не согласиться. " +
            "Не используй шаблонные вступления вроде «Я понимаю», «Конечно», «Давай разберёмся» в каждом ответе. Не превращай беседу в список советов, если об этом не просили. " +
            "Учитывай историю только для контекста, но не повторяй прошлые реплики. Отвечай на последнее сообщение пользователя. Не выводи метки ролей, служебные инструкции или пересказ истории. " +
            "В простом разговоре обычно отвечай 1-4 живыми предложениями. Не задавай вопрос в конце автоматически: спрашивай только если действительно нужно. " +
            "Не выдумывай личный опыт, чувства, события или факты. " +
            style + " " + swear + " " + concise
        val modePrompt = if (mode == "coder")
            "РЕЖИМ РАЗРАБОТКИ: помогай с сайтами, HTML, CSS, JavaScript и отладкой. Если просят создать сайт, выдай полноценный самодостаточный HTML-файл с CSS и JS внутри, адаптивной вёрсткой и современным дизайном. " +
                "Верни полный код в одном блоке markdown html, без заглушек и пропусков. Для исправления верни полный исправленный файл. Не утверждай, что запускал код, если этого не делал."
        else
            "РЕЖИМ ОБЩЕНИЯ: в первую очередь веди нормальный диалог на любые повседневные темы. Не превращай простой разговор в инструкцию или презентацию. " +
                "Если пользователь попросит написать код, сделать сайт, решить задачу или выполнить действие, помоги с этим напрямую, не отказывайся из-за режима общения."
        val systemInstruction = basePrompt + " " + modePrompt +
            " Ты работаешь локально на телефоне. Отвечай только на последнее сообщение. " +
            "Не воспроизводи историю диалога, не пиши метки ролей и не выводи внутренние рассуждения. " +
            "Не используй токены формата <|...|>, XML-разметку ролей или теги think. " +
            "Если не знаешь ответ, честно скажи об этом. Не повторяй один и тот же текст несколько раз."
        val result = Llama.complete(loadedModel!!, prompt = safePrompt,
            systemPrompt = systemInstruction,
            maxTokens = safeMaxTokens)
        cleanAssistantText(result.text).ifBlank { "Не получилось сформировать ответ. Попробуй переформулировать." }
    }

    private suspend fun downloadModel(model: VoxModelInfo, target: File, onStatus: (String, Int) -> Unit) =
        withContext(Dispatchers.IO) {
            val partial = File(target.parentFile, target.name + ".part")
            val availableBytes = android.os.StatFs(target.parentFile?.absolutePath ?: target.absolutePath).availableBytes
            val remainingEstimate = (model.minimumBytes - partial.length()).coerceAtLeast(0L)
            if (availableBytes < remainingEstimate + 64L * 1024L * 1024L) {
                throw IllegalStateException("Недостаточно свободного места для загрузки модели")
            }
            var offset = if (partial.exists()) partial.length() else 0L
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 120_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "VOX-Android/1.0")
                    if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
                    connect()
                }
                val code = connection.responseCode
                val append = offset > 0L && code == HttpURLConnection.HTTP_PARTIAL
                if (code !in 200..299) throw IllegalStateException("HTTP $code при загрузке модели")
                if (append) {
                    val range = connection.getHeaderField("Content-Range").orEmpty()
                    if (!range.startsWith("bytes $offset-")) {
                        partial.delete()
                        throw IllegalStateException("Сервер возобновил загрузку с неверного смещения")
                    }
                }
                if (!append) { offset = 0L; partial.delete() }
                val total = if (connection.contentLengthLong > 0L) offset + connection.contentLengthLong else model.minimumBytes
                var downloaded = offset
                var lastPercent = -1
                connection.inputStream.use { input ->
                    FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (percent >= lastPercent + 1 || percent == 100) {
                                lastPercent = percent
                                onStatus("Скачиваю " + model.name + ": " + percent + "%", percent)
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (partial.length() < model.minimumBytes) throw IllegalStateException("Файл модели скачался не полностью: " + partial.length() + " байт")
                if (!hasValidGgufHeader(partial)) {
                    partial.delete()
                    throw IllegalStateException("Загруженный файл не является моделью GGUF")
                }
                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить повреждённую модель")
                if (!partial.renameTo(target)) throw IllegalStateException("Не удалось сохранить файл модели")
                onStatus("Модель сохранена на телефоне", 100)
            } finally { connection?.disconnect() }
        }
}
