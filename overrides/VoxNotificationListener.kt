package com.botcore.vox

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

class VoxNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        try {
            val prefs = getSharedPreferences("vox_local", MODE_PRIVATE)
            val old = JSONArray(prefs.getString("vox_recent_notifications", "[]") ?: "[]")
            val next = JSONArray()
            for (i in (old.length() - 29).coerceAtLeast(0) until old.length()) {
                old.optJSONObject(i)?.let { next.put(it) }
            }
            next.put(JSONObject()
                .put("title", title.take(120))
                .put("text", text.take(500))
                .put("package", sbn.packageName)
                .put("time", sbn.postTime))
            prefs.edit().putString("vox_recent_notifications", next.toString()).apply()
        } catch (_: Exception) { }
    }
}
