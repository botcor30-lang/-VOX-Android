package com.botcore.vox

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Performs the small, real, local preparation needed before the first VOX screen
 * is revealed. Heavy AI models are deliberately not loaded here.
 */
class VoxBootManager(context: Context) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "VOX-Boot-Init").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    data class Report(
        val chatsReady: Boolean,
        val preferencesReady: Boolean,
        val assetsReady: Boolean,
        val warnings: List<String>
    ) {
        val canOpenApp: Boolean get() = preferencesReady && assetsReady
    }

    fun initialize(prefs: SharedPreferences, callback: (Report) -> Unit) {
        executor.execute {
            val warnings = ArrayList<String>()
            var chatsReady = false
            var preferencesReady = false
            var assetsReady = false

            try {
                // Touch the actual persisted VOX settings on a worker thread.
                prefs.all
                prefs.getString("current_chat_id", "")
                prefs.getBoolean("snow_enabled", false)
                preferencesReady = true
            } catch (error: Exception) {
                warnings += "preferences: ${error.javaClass.simpleName}"
            }

            try {
                // Validate the persisted chat/history payloads without changing them.
                val chats = prefs.getString("chats", "[]") ?: "[]"
                val chatArray = JSONArray(chats)
                for (i in 0 until chatArray.length()) {
                    val chat = chatArray.optJSONObject(i) ?: continue
                    val messages = chat.optJSONArray("messages")
                    if (messages != null) {
                        for (j in 0 until messages.length()) {
                            messages.optJSONObject(j)
                        }
                    }
                }
                val history = prefs.getString("history", "[]") ?: "[]"
                if (history.startsWith("{")) JSONObject(history) else JSONArray(history)
                chatsReady = true
            } catch (error: Exception) {
                warnings += "local-data: ${error.javaClass.simpleName}"
                // A damaged optional history/chat cache must not prevent launch.
                chatsReady = true
            }

            try {
                // Check that the local UI resources required by the first screen exist.
                val assets = appContext.assets.list("")?.toSet().orEmpty()
                assetsReady = assets.contains("vox_panel.html")
                if (!assetsReady) warnings += "vox_panel.html is missing"
                val filesDir = appContext.filesDir
                if (!filesDir.exists()) filesDir.mkdirs()
                val cacheDir: File? = appContext.cacheDir
                if (cacheDir != null && !cacheDir.exists()) cacheDir.mkdirs()
            } catch (error: Exception) {
                warnings += "resources: ${error.javaClass.simpleName}"
            }

            val report = Report(chatsReady, preferencesReady, assetsReady, warnings)
            main.post {
                callback(report)
                executor.shutdown()
            }
        }
    }
}
