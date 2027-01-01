package com.botcore.vox

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

/** Check local storage in parallel with WebView startup, without loading the AI. */
class VoxBootManager(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    data class Report(
        val preferencesReady: Boolean,
        val assetsReady: Boolean,
        val warnings: List<String>
    ) {
        val canOpenApp: Boolean get() = preferencesReady && assetsReady
    }

    fun initialize(prefs: SharedPreferences, callback: (Report) -> Unit) {
        Thread({
            val warnings = ArrayList<String>()
            val preferencesReady = try {
                // WebView reads and decodes the chats. Avoid copying all preferences
                // and parsing the entire chat history twice on the critical path.
                prefs.getString("current_chat_id", "")
                prefs.getBoolean("snow_enabled", false)
                true
            } catch (error: Exception) {
                warnings += "preferences: ${error.javaClass.simpleName}"
                false
            }

            val assetsReady = try {
                val files = appContext.assets.list("").orEmpty()
                val available = "vox_panel.html" in files && "vox_panel_bridge.js" in files
                if (!available) warnings += "Panel assets missing"
                available
            } catch (error: Exception) {
                warnings += "resources: ${error.javaClass.simpleName}"
                false
            }
            val report = Report(preferencesReady, assetsReady, warnings)
            main.post { callback(report) }
        }, "VOX-Boot-Init").start()
    }
}
