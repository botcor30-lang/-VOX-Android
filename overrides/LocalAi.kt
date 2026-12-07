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
            1_800_000_000L, 1024, 2)
    )

    fun catalog(): List<VoxModelInfo> = models
    fun selectedModelId(context: Context): String {
        val prefs = context.getSharedPreferences("vox_local", Context.MODE_PRIVATE)
        val stored = prefs.getString(PREF_MODEL, "coder05") ?: "coder05"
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
                LlamaConfig(contextSize = model.contextSize, threads = model.threads, temperature = 0.65f, topP = 0.9f, topK = 40))
            loadedPath = modelFile.absolutePath
        }
        onStatus("VOX думает локально · " + model.name + "…")
        // Keep native inference within a realistic mobile memory budget.
        // Long chat histories and multi-thousand-token generations can terminate
        // the process inside the native runtime on phones with limited RAM.
        val safePrompt = prompt.takeLast(5000)
        val safeMaxTokens = when (model.id) {
            "coder05" -> 512
            "coder15" -> 512
            else -> 512
        }
        val result = Llama.complete(loadedModel!!, prompt = safePrompt,
            systemPrompt = "Ты VOX, локальный русскоязычный помощник и разработчик. Отвечай по делу и учитывай историю диалога. " +
                "Если просят создать сайт, страницу, HTML, CSS или JavaScript, обязательно выдай полноценный рабочий результат, а не советы. " +
                "Для сайта создавай один самодостаточный HTML-файл: HTML, CSS и JS внутри одного документа, адаптивная вёрстка, аккуратный современный дизайн, " +
                "без внешних библиотек, если их явно не попросили. Верни весь код в одном блоке markdown html, не обрезай начало и конец, не используй заглушки. " +
                "Если задача большая, сначала сделай законченную компактную версию, затем перечисли улучшения. Для исправления кода верни полный исправленный файл. " +
                "Не утверждай, что запускал или проверил код, если этого не делал. Ты работаешь локально на телефоне.",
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
