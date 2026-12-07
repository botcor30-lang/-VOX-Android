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
        VoxModelInfo("qwen05", "Qwen 2.5 · Nano", "0.5B параметров", "≈ 491 МБ", "✦", 0xFF397D78.toInt(),
            "Самая лёгкая модель для простых команд и коротких ответов.", "Рекомендуется от 2 ГБ свободной RAM · контекст 2K",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            450_000_000L, 2048, 2),
        VoxModelInfo("qwen15", "Qwen 2.5 · Lite", "1.5B параметров", "≈ 1.1 ГБ", "◈", 0xFF426AA8.toInt(),
            "Сильнее Nano: лучше держит контекст, инструкции и простые рассуждения.", "Рекомендуется от 3 ГБ свободной RAM · контекст 4K",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            900_000_000L, 4096, 3),
        VoxModelInfo("qwen3", "Qwen 2.5 · Pro", "3B параметров", "≈ 2.1 ГБ", "⬡", 0xFF7557B7.toInt(),
            "Лучше справляется с длинными инструкциями, анализом, планированием и кодом.", "Рекомендуется от 5 ГБ свободной RAM · контекст 4K",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            1_900_000_000L, 4096, 4),
        VoxModelInfo("qwen7", "Qwen 2.5 · Ultra", "7B параметров", "≈ 4.7 ГБ", "✺", 0xFF9B7548.toInt(),
            "Самая мощная модель линейки для сложных запросов, многошаговых задач и программирования.", "Рекомендуется от 8 ГБ свободной RAM и 6 ГБ места · контекст 4K",
            "qwen2.5-7b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-7B-Instruct-GGUF/resolve/main/qwen2.5-7b-instruct-q4_k_m.gguf",
            4_200_000_000L, 4096, 4)
    )

    fun catalog(): List<VoxModelInfo> = models
    fun selectedModelId(context: Context): String =
        context.getSharedPreferences("vox_local", Context.MODE_PRIVATE).getString(PREF_MODEL, "qwen05") ?: "qwen05"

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
        val result = Llama.complete(loadedModel!!, prompt = prompt,
            systemPrompt = "Ты VOX, локальный русскоязычный голосовой помощник. Отвечай естественно, дружелюбно и по делу. " +
                "Учитывай историю диалога в сообщении. Не выдумывай факты о пользователе. Пиши кратко, если не попросили подробно. " +
                "Ты работаешь на телефоне без доступа к интернету.",
            maxTokens = 320)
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
