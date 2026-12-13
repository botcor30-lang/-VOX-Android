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
        VoxModelInfo("chat05", "Qwen · Mini", "0.5B параметров", "≈ 491 МБ", "✦", 0xFF397D78.toInt(),
            "Универсальная разговорная модель для коротких диалогов, команд и простых вопросов.", "Для обычных Android-смартфонов · контекст 1K",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/tensorblock/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            380_000_000L, 1024, 2),
        VoxModelInfo("chat15", "Qwen · Plus", "1.5B параметров", "≈ 1.1 ГБ", "◈", 0xFF426AA8.toInt(),
            "Более связные ответы, лучшее понимание контекста и повседневных запросов.", "Нужен запас оперативной памяти · контекст 1.5K",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            950_000_000L, 1536, 2),
        VoxModelInfo("chat3", "Qwen · Max", "3B параметров", "≈ 2.0 ГБ", "⬡", 0xFF7557B7.toInt(),
            "Самая сильная мобильная модель в линейке: лучше держит длинный диалог и сложные вопросы.", "Для телефонов с большим запасом RAM · контекст 2K",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-3B-Instruct-GGUF/resolve/main/Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            1_800_000_000L, 2048, 2)
    )

    fun catalog(): List<VoxModelInfo> = models
    fun selectedModelId(context: Context): String {
        val prefs = context.getSharedPreferences("vox_local", Context.MODE_PRIVATE)
        val stored = prefs.getString(PREF_MODEL, "chat05") ?: "chat05"
        val migrated = when (stored) {
            "coder05", "qwen05", "qwen15", "qwen3", "qwen7" -> "chat05"
            "coder15" -> "chat15"
            "coder3" -> "chat3"
            else -> stored
        }
        if (migrated != stored) prefs.edit().putString(PREF_MODEL, migrated).apply()
        return if (models.any { it.id == migrated }) migrated else "chat05"
    }

    fun selectModel(context: Context, id: String) {
        require(models.any { it.id == id }) { "Неизвестная модель" }
        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).edit().putString(PREF_MODEL, id).apply()
    }

    fun isInstalled(context: Context, id: String): Boolean {
        val model = models.firstOrNull { it.id == id } ?: return false
        val file = File(File(context.filesDir, "vox_models"), model.fileName)
        return file.exists() && file.length() >= model.minimumBytes
    }

    suspend fun installModel(context: Context, id: String, onStatus: (String, Int) -> Unit = { _, _ -> }) = lock.withLock {
        val model = models.firstOrNull { it.id == id } ?: error("Неизвестная модель")
        val directory = File(context.filesDir, "vox_models").apply { mkdirs() }
        val target = File(directory, model.fileName)
        if (target.exists() && target.length() >= model.minimumBytes) {
            selectModel(context, id)
            onStatus("Модель уже установлена · выбрана", 100)
            return@withLock
        }
        onStatus("Подготовка загрузки " + model.name + "…", 0)
        downloadModel(model, target, onStatus)
        selectModel(context, id)
        loadedModel = null
        loadedPath = null
        onStatus(model.name + " установлена и выбрана", 100)
    }

    suspend fun answer(context: Context, prompt: String, onStatus: (String) -> Unit = {}): String = lock.withLock {
        val model = models.firstOrNull { it.id == selectedModelId(context) } ?: models.first()
        val directory = File(context.filesDir, "vox_models").apply { mkdirs() }
        val modelFile = File(directory, model.fileName)
        if (!modelFile.exists() || modelFile.length() < model.minimumBytes) {
            onStatus("Загружаю " + model.name + " на телефон · " + model.sizeLabel + " · один раз…")
            downloadModel(model, modelFile) { stage, _ -> onStatus(stage) }
        }
        if (loadedModel?.isLoaded != true || loadedPath != modelFile.absolutePath) {
            onStatus("Загружаю " + model.name + " в память телефона…")
            loadedModel = Llama.loadModel(modelFile.absolutePath,
                LlamaConfig(contextSize = model.contextSize, threads = model.threads, temperature = 0.68f, topP = 0.88f, topK = 40))
            loadedPath = modelFile.absolutePath
        }
        onStatus("VOX думает локально · " + model.name + "…")
        // Keep native inference within a realistic mobile memory budget.
        // Long chat histories and multi-thousand-token generations can terminate
        // the process inside the native runtime on phones with limited RAM.
        val safePrompt = prompt.trim().takeLast(2600)
        val safeMaxTokens = when (model.id) {
            "chat05" -> 384
            "chat15" -> 512
            else -> 640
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
            " Ты работаешь локально на телефоне. " +
            "ФОРМАТ ОТВЕТА: выдай только готовый ответ пользователю. " +
            "Запрещено выводить историю диалога, слова «Пользователь:» или «VOX:», " +
            "служебные токены, теги think, im_start, im_end, analysis, комментарии о генерации. " +
            "Не продолжай входной текст как стенограмму. Не повторяй запрос. " +
            "Если вопрос простой, ответь прямо и кратко."
        val result = Llama.complete(loadedModel!!, prompt = safePrompt,
            systemPrompt = systemInstruction,
            maxTokens = safeMaxTokens)
        sanitizeModelAnswer(result.text).ifBlank { "Не получилось сформировать ответ. Попробуй переформулировать." }
    }

    private fun sanitizeModelAnswer(raw: String): String {
        var text = raw
            .replace(Regex("(?is)<think>.*?</think>"), " ")
            .replace(Regex("(?is)<\\|(?:im_start|im_end|im_sep|fim_prefix|fim_middle|fim_suffix|endoftext)\\|>"), " ")
            .replace(Regex("(?is)<\\|[^>]{1,40}\\|>"), " ")
        text = text.lineSequence()
            .filterNot { line ->
                val value = line.trim()
                value.startsWith("Пользователь:", true) ||
                    value.startsWith("VOX:", true) ||
                    value.startsWith("assistant:", true) ||
                    value.startsWith("user:", true) ||
                    value == "<think>" || value == "</think>"
            }
            .joinToString("\n")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        listOf("\nПользователь:", "\nVOX:", "\nuser:", "\nassistant:").forEach { marker ->
            val index = text.indexOf(marker, ignoreCase = true)
            if (index >= 0) text = text.substring(0, index).trim()
        }
        return text
    }

    private suspend fun downloadModel(model: VoxModelInfo, target: File, onStatus: (String, Int) -> Unit) =
        withContext(Dispatchers.IO) {
            val partial = File(target.parentFile, target.name + ".part")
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
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) throw IllegalStateException("Не удалось сохранить файл модели")
                onStatus("Модель сохранена на телефоне", 100)
            } finally { connection?.disconnect() }
        }
}
