package com.botcore.vox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.CalendarContract
import android.view.KeyEvent
import java.net.URLEncoder
import java.util.Calendar
import java.util.regex.Pattern

sealed interface CommandResult {
    data class Ok(val message: String, val showInIsland: Boolean = true) : CommandResult
    data class Cancelled(val message: String = "Отменено") : CommandResult
    data class NeedsAiOrSearch(val rawQuery: String) : CommandResult
}

interface IslandHost {
    fun setThinking(active: Boolean)
    fun showIslandBanner(title: String, subtitle: String? = null, durationMs: Long = 3500L)
    fun scheduleIslandAlarm(triggerAtMillis: Long, label: String)
    fun cancelPendingActions()
}

class VoxCommandRouter(
    private val context: Context,
    private val host: IslandHost
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    suspend fun execute(rawInput: String): List<CommandResult> {
        val normalized = rawInput.trim()
        if (normalized.isEmpty()) return emptyList()

        host.setThinking(true)
        try {
            if (isCancelCommand(normalized)) {
                host.cancelPendingActions()
                return listOf(CommandResult.Cancelled())
            }

            val parts = splitMultiCommands(normalized)
            val results = mutableListOf<CommandResult>()
            for (part in parts) {
                val cmd = part.trim()
                if (cmd.isEmpty()) continue
                if (isCancelCommand(cmd)) {
                    host.cancelPendingActions()
                    results += CommandResult.Cancelled()
                    break
                }
                results += executeSingle(cmd)
            }
            return results
        } finally {
            host.setThinking(false)
        }
    }

    private fun splitMultiCommands(text: String): List<String> {
        val delimiters = listOf(" и потом ", " затем ", " потом ", " && ", ";")
        var current = listOf(text)
        for (d in delimiters) {
            current = current.flatMap { it.split(d, ignoreCase = true) }
        }
        return current
    }

    private fun isCancelCommand(text: String): Boolean {
        val lower = text.lowercase()
        return lower == "отмена" || lower == "отмени" || lower == "стоп" || lower.startsWith("отменить ")
    }

    private fun executeSingle(text: String): CommandResult {
        val lower = text.lowercase()

        if (isMusicCommand(lower)) {
            val query = extractMusicQuery(text).ifBlank { "популярная музыка" }
            return if (openWebSearch(query)) CommandResult.Ok("Открываю поиск музыки в браузере: $query") else CommandResult.Ok("Не удалось открыть браузер")
        }

        if (lower.contains("фонарик")) {
            val enable = !lower.contains("выключ") && !lower.contains("офф") && !lower.contains("off")
            return try {
                setFlashlight(enable)
                CommandResult.Ok(if (enable) "Фонарик включён" else "Фонарик выключен")
            } catch (e: Exception) {
                CommandResult.Ok("Ошибка фонарика: ${e.message ?: "нет доступа"}")
            }
        }

        if (lower.contains("громкост") || lower.startsWith("звук ")) {
            return handleVolume(lower)
        }

        when {
            lower.contains("пауз") || lower == "стоп музыка" -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                return CommandResult.Ok("Пауза")
            }
            lower.contains("продолж") || lower == "плей" || lower == "play" -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                return CommandResult.Ok("Воспроизведение")
            }
            lower.contains("следующ") || lower.contains("дальше") || lower.contains("next") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                return CommandResult.Ok("Следующий трек")
            }
            lower.contains("предыдущ") || lower.contains("назад трек") || lower.contains("prev") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                return CommandResult.Ok("Предыдущий трек")
            }
        }

        if (lower.contains("будильник")) return handleIslandAlarm(lower)
        if (lower.contains("календар") || lower.contains("событи") || lower.contains("встреч")) return handleCalendar(text)
        if (lower.contains("буфер")) return handleClipboard(text, lower)
        if (lower.contains("сеть") || lower.contains("интернет") || lower.contains("wi-fi") || lower.contains("вайфай")) {
            return CommandResult.Ok(checkNetwork())
        }

        extractMathExpression(lower)?.let { expr ->
            val value = SafeMathParser.eval(expr)
            if (value != null) {
                val formatted = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
                return CommandResult.Ok("= $formatted")
            }
        }

        if (isSearchIntent(lower)) {
            val q = extractSearchQuery(text)
            return if (openWebSearch(q)) CommandResult.Ok("Открываю браузер: $q") else CommandResult.Ok("Не удалось открыть браузер")
        }

        return CommandResult.NeedsAiOrSearch(text)
    }

    private fun isMusicCommand(lower: String): Boolean {
        val hasMusicTarget = lower.contains("музык") || lower.contains("песн") || lower.contains("трек")
        val hasAction = listOf("включи", "вруби", "поставь", "найди", "найти", "послушай", "воспроизведи", "запусти").any { lower.contains(it) }
        return hasMusicTarget && hasAction
    }

    private fun extractMusicQuery(text: String): String {
        return text.replace(Regex("(?i)\\b(vox|вокс|включи|вруби|поставь|найди|найти|послушай|воспроизведи|запусти|мне|музыку|музыка|песню|песня|песни|трек|треков|послушать|на\\s+ютубе|на\\s+youtube)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', ',', '.', '—', '-')
    }

    private fun isSearchIntent(lower: String): Boolean {
        val prefixes = listOf("найди ", "найти ", "поищи ", "поиск ", "загугли ", "посмотри в интернете ", "проверь в интернете ",
            "что такое ", "кто такой ", "кто такая ", "где находится ", "где найти ", "сколько стоит ", "какая цена ",
            "когда вышел ", "когда вышла ", "как называется ", "покажи в интернете ")
        return prefixes.any { lower.startsWith(it) } || lower.contains("найди в интернете ") || lower.contains("поищи в интернете ")
    }

    private fun extractSearchQuery(text: String): String {
        val prefixes = listOf("посмотри в интернете", "проверь в интернете", "покажи в интернете", "найди в интернете",
            "поищи в интернете", "кто такой", "кто такая", "где находится", "где найти", "сколько стоит", "какая цена",
            "когда вышел", "когда вышла", "как называется", "что такое", "найди", "найти", "поищи", "поиск", "загугли")
        var query = text.trim()
        for (prefix in prefixes) {
            if (query.startsWith(prefix, ignoreCase = true)) {
                query = query.substring(prefix.length).trim()
                break
            }
        }
        return query.ifBlank { text.trim() }
    }

    private fun openWebSearch(query: String): Boolean {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun setFlashlight(enabled: Boolean) {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cm.cameraIdList.firstOrNull() ?: error("Камера не найдена")
        cm.setTorchMode(cameraId, enabled)
    }

    private fun handleVolume(lower: String): CommandResult {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val percentMatch = Regex("(\\d{1,3})\\s*%?").find(lower)
        if (percentMatch != null) {
            val pct = percentMatch.groupValues[1].toInt().coerceIn(0, 100)
            val target = ((pct / 100f) * max).toInt()
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            return CommandResult.Ok("Громкость: $pct%")
        }
        return when {
            lower.contains("тише") || lower.contains("убав") || lower.contains("вниз") -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                CommandResult.Ok("Громкость снижена")
            }
            lower.contains("громче") || lower.contains("прибав") || lower.contains("вверх") -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                CommandResult.Ok("Громкость повышена")
            }
            else -> CommandResult.Ok("Громкость: ${audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)}/$max")
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, action, keyCode, 0))
        }
    }

    private fun handleIslandAlarm(lower: String): CommandResult {
        val timeMatch = Regex("(\\d{1,2})[:.](\\d{2})").find(lower)
            ?: return CommandResult.Ok("Укажите время, например: будильник на 07:30")
        val hour = timeMatch.groupValues[1].toInt().coerceIn(0, 23)
        val minute = timeMatch.groupValues[2].toInt().coerceIn(0, 59)

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val label = "Будильник %02d:%02d".format(hour, minute)
        host.scheduleIslandAlarm(cal.timeInMillis, label)
        return CommandResult.Ok("В островке: $label")
    }

    private fun handleCalendar(text: String): CommandResult {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (intent.resolveActivity(context.packageManager) != null) {
            context.startActivity(intent)
            CommandResult.Ok("Открыт календарь")
        } else {
            CommandResult.Ok("Календарь недоступен")
        }
    }

    private fun handleClipboard(raw: String, lower: String): CommandResult {
        if (lower.contains("очист")) {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            return CommandResult.Ok("Буфер очищен")
        }
        if (lower.contains("прочита") || lower.contains("покаж") || lower.contains("что в буфер")) {
            val item = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            return CommandResult.Ok(if (item.isBlank()) "Буфер пуст" else "Буфер: ${item.take(80)}")
        }
        val payload = raw.substringAfter("буфер", "").trim().removePrefix(":").trim()
        if (payload.isNotEmpty()) {
            clipboard.setPrimaryClip(ClipData.newPlainText("VOX", payload))
            return CommandResult.Ok("Скопировано в буфер")
        }
        return CommandResult.Ok("Команда буфера не распознана")
    }

    private fun checkNetwork(): String {
        val active = connectivity.activeNetwork ?: return "Нет сети"
        val caps = connectivity.getNetworkCapabilities(active) ?: return "Нет сети"
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Мобильная сеть"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Сеть"
        }
        val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } else true
        return if (internet && validated) "$transport: доступ в интернет OK" else "$transport: нет доступа"
    }

    private fun openWebSearch(query: String) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun extractMathExpression(lower: String): String? {
        val cleaned = lower
            .removePrefix("посчитай")
            .removePrefix("сколько будет")
            .replace("плюс", "+")
            .replace("минус", "-")
            .replace("умножить на", "*")
            .replace("разделить на", "/")
            .replace(',', '.')
            .trim()
        return if (Regex("^[0-9+\\-*/().\\s]+$").matches(cleaned) && cleaned.any { it.isDigit() }) cleaned else null
    }
}

private object SafeMathParser {
    fun eval(expr: String): Double? = try {
        val parser = Parser(expr)
        val result = parser.parse()
        if (parser.pos == expr.length && result.isFinite()) result else null
    } catch (_: Exception) {
        null
    }

    private class Parser(private val s: String) {
        var pos = 0
        fun parse(): Double = parseExpr()
        private fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        private fun parseExpr(): Double {
            var v = parseTerm()
            while (true) {
                skipWs()
                if (pos >= s.length) break
                v = when (s[pos]) {
                    '+' -> { pos++; v + parseTerm() }
                    '-' -> { pos++; v - parseTerm() }
                    else -> break
                }
            }
            return v
        }
        private fun parseTerm(): Double {
            var v = parseFactor()
            while (true) {
                skipWs()
                if (pos >= s.length) break
                v = when (s[pos]) {
                    '*' -> { pos++; v * parseFactor() }
                    '/' -> {
                        pos++
                        val d = parseFactor()
                        if (d == 0.0) throw ArithmeticException()
                        v / d
                    }
                    else -> break
                }
            }
            return v
        }
        private fun parseFactor(): Double {
            skipWs()
            if (pos < s.length && s[pos] == '-') { pos++; return -parseFactor() }
            if (pos < s.length && s[pos] == '+') { pos++; return parseFactor() }
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = parseExpr()
                skipWs()
                if (pos < s.length && s[pos] == ')') pos++
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            return s.substring(start, pos).toDouble()
        }
    }
}