package com.botcore.vox
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.util.Calendar

object VoxScheduleManager {
    private const val PREFS = "vox_scheduled"
    private const val ACTION = "com.botcore.vox.action.RUN_SCHEDULED"
    private data class Entry(val triggerAt: Long, val hour: Int, val minute: Int, val command: String)

    fun schedule(context: Context, id: Int, triggerAtMillis: Long, hour: Int, minute: Int, command: String) {
        require(id >= 0 && hour in 0..23 && minute in 0..59 && command.isNotBlank())
        val safe = context.applicationContext
        safe.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(
            id.toString(), JSONObject().put("triggerAt", triggerAtMillis).put("hour", hour)
                .put("minute", minute).put("command", command.trim()).toString()
        ).apply()
        alarmManager(safe).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent(safe, id, command))
    }

    fun restore(context: Context) {
        val safe = context.applicationContext
        val prefs = safe.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        prefs.all.toMap().forEach { (key, raw) ->
            val id = key.toIntOrNull() ?: return@forEach
            val entry = parse(raw as? String) ?: run { prefs.edit().remove(key).apply(); return@forEach }
            cancelLegacyAlarm(safe, id)
            if (entry.triggerAt > 0L && entry.triggerAt <= now) {
                prefs.edit().remove(key).apply()
                return@forEach
            }
            val trigger = if (entry.triggerAt > now) entry.triggerAt else nextOccurrence(entry.hour, entry.minute, now)
            try { schedule(safe, id, trigger, entry.hour, entry.minute, entry.command) }
            catch (_: Exception) { /* Persisted entry remains for a later retry. */ }
        }
    }

    fun complete(context: Context, id: Int) {
        if (id >= 0) context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(id.toString()).apply()
    }

    fun cancelAll(context: Context): Int {
        val safe = context.applicationContext
        val prefs = safe.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = prefs.all.keys.mapNotNull { it.toIntOrNull() }
        ids.forEach { id ->
            try { alarmManager(safe).cancel(pendingIntent(safe, id, null)) } catch (_: Exception) { }
            cancelLegacyAlarm(safe, id)
        }
        prefs.edit().clear().apply()
        return ids.size
    }

    fun pendingCount(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.keys.count { it.toIntOrNull() != null }

    private fun parse(raw: String?): Entry? {
        if (raw.isNullOrBlank()) return null
        try {
            val j = JSONObject(raw)
            val h = j.optInt("hour", -1); val m = j.optInt("minute", -1); val c = j.optString("command", "").trim()
            if (h in 0..23 && m in 0..59 && c.isNotBlank()) return Entry(j.optLong("triggerAt", 0L), h, m, c)
        } catch (_: Exception) { }
        val split = raw.indexOf('|'); if (split <= 0) return null
        val time = raw.substring(0, split).split(':'); if (time.size != 2) return null
        val h = time[0].toIntOrNull() ?: return null; val m = time[1].toIntOrNull() ?: return null
        val c = raw.substring(split + 1).trim()
        if (h !in 0..23 || m !in 0..59 || c.isBlank()) return null
        return Entry(0L, h, m, c)
    }

    private fun nextOccurrence(hour: Int, minute: Int, now: Long): Long =
        Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis

    private fun cancelLegacyAlarm(context: Context, id: Int) {
        val legacyIntent = Intent(context, ScheduledActionReceiver::class.java).putExtra("id", id)
        val legacy = PendingIntent.getBroadcast(
            context, id, legacyIntent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (legacy != null) {
            try { alarmManager(context).cancel(legacy) } catch (_: Exception) { }
            legacy.cancel()
        }
    }

    private fun alarmManager(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private fun pendingIntent(context: Context, id: Int, command: String?): PendingIntent {
        val intent = Intent(context, ScheduledActionReceiver::class.java).setAction(ACTION).putExtra("id", id)
        if (command != null) intent.putExtra("command", command)
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
