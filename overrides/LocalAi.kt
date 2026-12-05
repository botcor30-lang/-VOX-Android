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

/** Fully on-device VOX language model. */
object VoxLocalAi {
    private const val MODEL_NAME = "qwen2.5-0.5b-instruct-q4_k_m.gguf"
    private const val MODEL_URL =
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    private const val MIN_MODEL_BYTES = 450_000_000L

    private val lock = Mutex()
    private var loadedModel: LlamaModel? = null

    suspend fun answer(
        context: Context,
        prompt: String,
        onStatus: (String) -> Unit = {},
    ): String = lock.withLock {
        val directory = File(context.filesDir, "vox_models").apply { mkdirs() }
        val modelFile = File(directory, MODEL_NAME)

        if (!modelFile.exists() || modelFile.length() < MIN_MODEL_BYTES) {
            onStatus("Загружаю Qwen на телефон. Это около 491 МБ, только один раз…")
            downloadModel(modelFile, onStatus)
        }

        if (loadedModel?.isLoaded != true) {
            onStatus("Загружаю нейросеть в память телефона…")
            loadedModel = Llama.loadModel(
                modelFile.absolutePath,
                LlamaConfig(contextSize = 2048, threads = 2, temperature = 0.65f, topP = 0.9f, topK = 40),
            )
        }

        onStatus("VOX думает локально…")
        val result = Llama.complete(
            loadedModel!!,
            prompt = prompt,
            systemPrompt = "Ты VOX, локальный русскоязычный голосовой помощник. Отвечай естественно, дружелюбно и по делу. " +
                "Учитывай историю диалога в сообщении. Не выдумывай факты о пользователе. " +
                "Пиши кратко, если не попросили подробно. Ты работаешь на телефоне без доступа к интернету.",
            maxTokens = 220,
        )
        result.text.trim().ifBlank { "Не получилось сформировать ответ. Попробуй переформулировать." }
    }

    private suspend fun downloadModel(target: File, onStatus: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            val partial = File(target.parentFile, target.name + ".part")
            var offset = if (partial.exists()) partial.length() else 0L
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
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
                if (!append) {
                    offset = 0L
                    partial.delete()
                }
                val total = if (connection.contentLengthLong > 0L) {
                    offset + connection.contentLengthLong
                } else 491_000_000L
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
                            if (percent >= lastPercent + 2 || percent == 100) {
                                lastPercent = percent
                                onStatus("Скачиваю модель на телефон: $percent%")
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (partial.length() < MIN_MODEL_BYTES) {
                    throw IllegalStateException("Файл модели скачался не полностью (" + partial.length() + " байт)")
                }
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) throw IllegalStateException("Не удалось сохранить файл модели")
                onStatus("Модель сохранена на телефоне")
            } finally {
                connection?.disconnect()
            }
        }
}
