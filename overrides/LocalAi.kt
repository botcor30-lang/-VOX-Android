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
            1_800_000_000L, 1024, 2),
        // VOX conversation line: separate from the coding-specialized Qwen Coder models.
        VoxModelInfo("chat06", "VOX Mini", "0.6B параметров", "≈ 429 МБ", "✦", 0xFF397D78.toInt(),
            "Самая лёгкая разговорная модель VOX. Для коротких диалогов, быстрых ответов и повседневных вопросов на телефонах с небольшим запасом памяти.", "Ориентир: от 3 ГБ RAM · контекст 1K · минимальная нагрузка",
            "Qwen3-0.6B-Q4_0.gguf",
            "https://huggingface.co/ggml-org/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_0.gguf",
            400_000_000L, 1024, 2),
        VoxModelInfo("chat17", "VOX Plus", "1.7B параметров", "≈ 1.28 ГБ", "◈", 0xFF426AA8.toInt(),
            "Основная модель VOX для естественного общения, русского языка, повседневных задач и более содержательных ответов. Рекомендуемый баланс качества и скорости.", "Ориентир: от 4 ГБ RAM · контекст 2K · рекомендуемая модель",
            "Qwen3-1.7B-Q4_K_M.gguf",
            "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
            1_200_000_000L, 2048, 2),
        VoxModelInfo("chat4", "VOX Advanced", "4B параметров", "≈ 2.5 ГБ", "⬡", 0xFF7557B7.toInt(),
            "Самая мощная разговорная модель мобильной линейки. Лучше справляется со сложными запросами и длинными инструкциями, но требует заметно больше памяти и работает медленнее.", "Ориентир: от 8 ГБ RAM · контекст 2K · скачивай только при достатке свободной памяти"),
            "Qwen3-4B-Q4_K_M.gguf",
            "https://huggingface.co/ggml-org/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            2_300_000_000L, 2048, 4),
        VoxModelInfo("coder05", "Qwen Coder · Mini", "0.5B параметров", "≈ 491 МБ", "⌘", 0xFF397D78.toInt(),
            "Лёгкая специализированная модель для короткого HTML, CSS, JavaScript и простых исправлений.", "Для телефонов с 4 ГБ RAM · контекст 1K",
            "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            450_000_000L, 1024, 2),
        VoxModelInfo("coder15", "Qwen Coder · Plus", "1.5B параметров", "≈ 986 МБ", "⌘", 0xFF426AA8.toInt(),
            "Специализированная модель для сайтов, адаптивных интерфейсов, скриптов и отладки.", "Для устройств с запасом памяти · контекст 1K",
            "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            900_000_000L, 1024, 2),
        VoxModelInfo("coder3", "Qwen Coder · Max", "3B параметров", "≈ 1.93 ГБ", "⌘", 0xFF7557B7.toInt(),
            "Модель для более сложной вёрстки, логики JavaScript и длинных фрагментов кода.", "Только для устройств с большим запасом памяти · контекст 1K",
            "Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            1_800_000_000L, 1024, 2)
    )

    fun catalog(): List<VoxModelInfo> = models
    fun selectedModelId(context: Context): String {
        val prefs = context.getSharedPreferences("vox_local", Context.MODE_PRIVATE)
        val stored = prefs.getString(PREF_MODEL, "chat17") ?: "chat17"
        if (stored == "qwen05" || stored == "qwen15" || stored == "qwen3" || stored == "qwen7") {
            prefs.edit().putString(PREF_MODEL, "chat17").apply()
            return "chat17"
        }
        return if (models.any { it.id == stored }) stored else "chat17"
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
                LlamaConfig(contextSize = model.contextSize, threads = model.threads, temperature = 0.82f, topP = 0.92f, topK = 50))
            loadedPath = modelFile.absolutePath
        }
        onStatus("VOX думает локально · " + model.name + "…")
        // Keep native inference within a realistic mobile memory budget.
        // Long chat histories and multi-thousand-token generations can terminate
        // the process inside the native runtime on phones with limited RAM.
        val safePrompt = prompt.takeLast(5000)
        val safeMaxTokens = if (model.id.startsWith("chat")) 384 else 512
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
        val systemInstruction = basePrompt + " " + modePrompt + " Ты работаешь локально на телефоне."
        val modelPrompt = if (model.id.startsWith("chat")) safePrompt + "\n/no_think" else safePrompt
        val result = Llama.complete(loadedModel!!, prompt = modelPrompt,
            systemPrompt = systemInstruction,
            maxTokens = safeMaxTokens)
        result.text.trim().ifBlank { "Не получилось сформировать ответ. Попробуй переформулировать." }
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
