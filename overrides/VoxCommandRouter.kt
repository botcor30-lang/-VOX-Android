package com.botcore.vox

import android.app.SearchManager
import android.content.ActivityNotFoundException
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
        var current = listOf(VoxSearch.joinLaunchAndSearch(text))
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

        // Search first: terms like «интернет», «фонарик» and «пауза» may be the topic.
        VoxSearch.normalize(text)?.let { return CommandResult.Ok(openSearch(it)) }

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

        return CommandResult.NeedsAiOrSearch(text)
    }

    internal fun search(raw: String, fallback: VoxSearch.App = VoxSearch.App.BROWSER): String {
        val request = VoxSearch.normalize(raw, fallback) ?: return "Что найти?"
        return openSearch(request)
    }

    private fun openSearch(request: VoxSearch.Request): String {
        if (request.query.isBlank()) return "Что найти?"
        val sent = VoxSearch.dispatch(request) { destination ->
            val intent = if (destination.url == null) {
                Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, request.query)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(destination.url)).addCategory(Intent.CATEGORY_BROWSABLE)
            }
            destination.packageName?.let { intent.setPackage(it) }
            // A package can be launchable even when hidden from resolveActivity on Android 11+.
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        return if (sent) "Ищу: ${request.query}" else "Не удалось открыть поиск"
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

/** Shared by the conversation, floating service and scheduled commands. No Android I/O here. */
internal object VoxSearch {
    enum class Kind { WEB, IMAGE, VIDEO, MUSIC }
    enum class App(val packageName: String?, val spoken: String) {
        YOUTUBE_MUSIC("com.google.android.apps.youtube.music", """(?:youtube|ютуб|ютьюб)\s+(?:music|мьюзик|музык[аеу])"""),
        YANDEX_MUSIC("ru.yandex.music", """(?:yandex|яндекс)\s+(?:music|музык[аеу])"""),
        YOUTUBE("com.google.android.youtube", """you\s*tube|ю\s*т(?:ь?ю|у)б(?:е|а)?"""),
        CHROME("com.android.chrome", """(?:(?:google|гугл)\s+)?(?:chrome|хроме?)"""),
        GOOGLE("com.google.android.googlequicksearchbox", """google|гугл(?:е|а)?"""),
        YANDEX("ru.yandex.searchplugin", """yandex|яндекс(?:е|а)?"""),
        RUTUBE("ru.rutube.app", """rutube|рутубе?"""),
        DUCKDUCKGO("com.duckduckgo.mobile.android", """duckduckgo|дакдакго"""),
        WIKIPEDIA("org.wikipedia", """wikipedia|википеди[яию]"""),
        BROWSER(null, """браузер[ае]?|интернете?|сети""")
    }
    data class Request(val intent: Kind, val targetApp: App, val query: String, val confidence: Double)
    data class Destination(val packageName: String?, val url: String?)

    private val spaces = Regex("""\s+""")
    private val platform = App.values().joinToString("|") { "(?:${it.spoken})" }
    private val apps = App.values().associateWith { Regex(it.spoken, RegexOption.IGNORE_CASE) }
    private val launch = Regex("""^(?:открой|запусти|зайди в|перейди на)\s+($platform)\b""", RegexOption.IGNORE_CASE)
    private val routed = Regex("""\b(?:на|в|через|с помощью)\s+($platform)\b""", RegexOption.IGNORE_CASE)
    private val leadingApp = Regex("""^($platform)\b(?=[,:]|\s+(?:и\s+)?(?:найд|поищ|покаж|поиск|ищи|с запросом))""", RegexOption.IGNORE_CASE)
    private val address = Regex("""^(?:эй\s*[,!]?\s*)?(?:vox|вокс|вокc)\b""", RegexOption.IGNORE_CASE)
    private val request = Regex("""^(?:найди(?:те)?|найти|найдёшь|найдешь|поищи(?:те)?|поискать|поищешь|ищи|покажи(?:те)?|показать|загугли(?:ть)?|погугли(?:ть)?|поиск|с запросом|по запросу|введи в поиск)\b""", RegexOption.IGNORE_CASE)
    private val question = Regex("""^(?:что такое|кто так(?:ой|ая)|где находится|где найти|сколько стоит|какая цена|когда выш(?:ел|ла)|как называется)\b""", RegexOption.IGNORE_CASE)
    private val courtesy = Regex("""^(?:пожалуйста|будь добр[а]?|если можешь|ну|давай|можешь ли ты|можешь|можно|не мог(?:ла)? бы ты|мне нужно|я хочу|ты можешь)\b""", RegexOption.IGNORE_CASE)
    private val trailing = Regex("""[,\s]+(?:пожалуйста|если можно|если можешь)$""", RegexOption.IGNORE_CASE)
    private val online = Regex("""^онлайн\b(?![-‑])""", RegexOption.IGNORE_CASE)
    private val example = Regex("""^(?:например|допустим|а именно|с запросом|по запросу)\b""", RegexOption.IGNORE_CASE)
    private val filler = Regex("""^(?:мне|нам|например|пожалуй)\b""", RegexOption.IGNORE_CASE)
    private val lookUp = Regex("""^(?:посмотри|проверь|узнай)\s+""", RegexOption.IGNORE_CASE)
    private val secondaryAction = Regex("""^(?:открой|включи|посмотри)\s+""", RegexOption.IGNORE_CASE)
    private val trailingOnline = Regex("""\s+онлайн$""", RegexOption.IGNORE_CASE)
    private val appTopic = Regex("""^(?:как\b|что такое|кто так(?:ой|ая)|где находится|где найти)""", RegexOption.IGNORE_CASE)
    private val googleProduct = Regex("""^(?:Pixel|Play|Drive|Maps|Docs|Photos|TV|Фото|Карты|Диск)\b""", RegexOption.IGNORE_CASE)
    private val connective = Regex("""^(?:и\s+)?(?:потом|затем|и)\b""", RegexOption.IGNORE_CASE)
    private val video = Regex("""^(?:видео(?:ролик)?|ролик|клип)(?:\s+(?:про|об?|на тему))?\s+""", RegexOption.IGNORE_CASE)
    private val images = Regex("""^(?:фотографи[июя]|фото|картинк[иуа]|изображени[еяю]|изображений)(?:\s+(?:с|про|на тему))?\s+""", RegexOption.IGNORE_CASE)
    private val music = Regex("""^(?:музык[ауи]|песн[ияиью]|трек[иа]?|саундтрек[иа]?|плейлист|альбом)\b""", RegexOption.IGNORE_CASE)
    private val play = Regex("""^(?:включи|вруби|поставь|послушай|воспроизведи|запусти)\s+(?:мне\s+)?""", RegexOption.IGNORE_CASE)
    // Preserve gallery pickers and local commands, unless an external target was specified.
    private val local = Regex("""^(?:мои\b|мне мои\b|(?:заметк[уи]|буфер|уведомления|планы|маршрут|карты|контакты|будильник|настройки|календарь|последние уведомления)\b|(?:фото|фотографию|видео)(?: из галереи| на телефоне)?$)""", RegexOption.IGNORE_CASE)

    private fun String.cleanEdges() = trim(' ', ',', '.', ':', '!', '?', '—', '–')
    private fun String.without(pattern: Regex) = replaceFirst(pattern, "").cleanEdges()

    private fun prefix(raw: String): String {
        var text = raw.replace(spaces, " ").cleanEdges()
        repeat(5) {
            val next = text.without(address).without(courtesy)
            if (next == text) return text
            text = next
        }
        return text
    }

    fun openYouTubeOnly(raw: String): Boolean {
        val text = prefix(raw)
        return apps.getValue(App.YOUTUBE).matches(text) ||
            launch.matchEntire(text)?.let { app(it) == App.YOUTUBE } == true
    }

    // Keep «открой YouTube, затем найди …» together without consuming any later command.
    fun joinLaunchAndSearch(raw: String): String {
        if (!raw.contains("затем", true) && !raw.contains("потом", true)) return raw
        val text = prefix(raw)
        val first = launch.find(text) ?: return raw
        val rest = text.without(launch).without(connective)
        return if (request.containsMatchIn(rest)) first.value + " и " + rest else raw
    }

    /** Null leaves a non-search action with its original handler. Empty queries ask for clarification. */
    fun normalize(raw: String, fallback: App? = null): Request? {
        var text = prefix(raw)
        val commandApp = launch.find(text) ?: leadingApp.find(text)
        var explicit = commandApp?.let { app(it) }
        if (commandApp != null) {
            text = text.removeRange(commandApp.range).cleanEdges().without(connective)
            if (text.isEmpty()) return null // Opening an app by itself is not a search.
        }
        val destination = routed.find(text)
        if (destination != null && destination.range.first == 0) {
            explicit = app(destination)
            text = text.removeRange(destination.range).cleanEdges().without(connective)
        }
        text = text.without(courtesy)
        val verb = request.find(text)?.value
        val isPlay = play.containsMatchIn(text) && music.containsMatchIn(text.without(play)) &&
            !text.endsWith("на паузу", true)
        val isQuestion = question.containsMatchIn(text)
        when {
            verb != null -> text = text.without(request)
            isPlay -> text = text.without(play)
            (destination != null || explicit != null) && lookUp.containsMatchIn(text) -> text = text.without(lookUp)
            !isQuestion && commandApp == null && fallback == null -> return null
        }
        text = text.without(courtesy).without(filler)
        if (explicit == null && destination == null && fallback == null && local.containsMatchIn(text)) return null

        // Only consume routing syntax. Keep product names ("Google Pixel") and questions
        // about a service ("как включить субтитры на YouTube") intact.
        while (true) {
            val route = routed.find(text) ?: break
            val candidate = app(route)
            val left = text.take(route.range.first).cleanEdges()
            val right = text.drop(route.range.last + 1).cleanEdges()
            if (left.isNotEmpty() && (appTopic.containsMatchIn(left) ||
                    candidate == App.GOOGLE && googleProduct.containsMatchIn(right))) break
            if (explicit != null && explicit != candidate && explicit != App.BROWSER && candidate != App.BROWSER) break
            if (explicit == null || explicit == App.BROWSER) explicit = candidate
            text = (left + " " + right.without(online).without(example)).cleanEdges()
            // Only repeated leading routes can be part of the command prefix.
            if (left.isNotEmpty()) break
        }
        if (explicit == null && verb?.contains("гугли", true) == true) explicit = App.GOOGLE
        if (fallback != null) text = text.without(secondaryAction)
        text = text.without(trailing)
        repeat(3) {
            text = text.without(courtesy).without(filler).without(online).without(request)
        }
        text = collapseRepeats(normalizeModels(text.without(trailingOnline)))
        val kind = when {
            images.containsMatchIn(text) -> Kind.IMAGE
            music.containsMatchIn(text) || explicit == App.YOUTUBE_MUSIC || explicit == App.YANDEX_MUSIC -> Kind.MUSIC
            video.containsMatchIn(text) || explicit == App.YOUTUBE || explicit == App.RUTUBE -> Kind.VIDEO
            else -> Kind.WEB
        }
        val target = explicit ?: fallback ?: when (kind) {
            Kind.MUSIC -> App.YOUTUBE_MUSIC
            Kind.VIDEO -> App.YOUTUBE
            else -> App.BROWSER
        }
        val subject = when (kind) {
            Kind.IMAGE -> text.without(images)
            Kind.VIDEO -> text.without(video)
            else -> text
        }
        val query = normalizeSubject(subject, kind)
        val confidence = when {
            query.isBlank() -> 0.0
            explicit != null && verb != null -> 0.98
            verb != null || isPlay -> 0.92
            isQuestion || commandApp != null -> 0.8
            else -> 0.6
        }
        return Request(kind, target, query, confidence)
    }

    private fun app(match: MatchResult) = apps.entries.first { it.value.matches(match.groupValues[1]) }.key

    private fun collapseRepeats(text: String): String {
        val words = text.split(spaces)
        val result = mutableListOf<String>()
        for (word in words) {
            result += word
            // Compare adjacent spans, never a global distinct() that would lose comparisons.
            for (n in minOf(6, result.size / 2) downTo 1) {
                val offset = result.size - n
                if ((0 until n).all { i -> result[offset + i].cleanEdges().equals(result[offset + i - n].cleanEdges(), true) }) {
                    result.subList(offset - n, offset).clear()
                    break
                }
            }
        }
        return result.joinToString(" ")
    }

    private val brands = mapOf("айфон" to "iPhone", "айфона" to "iPhone", "айфоне" to "iPhone",
        "самсунг" to "Samsung", "самсунга" to "Samsung", "галакси" to "Galaxy", "виндовс" to "Windows",
        "виндоус" to "Windows", "айпад" to "iPad", "айпада" to "iPad", "пиксель" to "Pixel")
    private val numbers = buildMap {
        val units = "ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать"
        units.split(' ').forEachIndexed { index, name -> put(name, index) }
        val ordinals = "нулевой первый второй третий четвертый пятый шестой седьмой восьмой девятый десятый одиннадцатый двенадцатый тринадцатый четырнадцатый пятнадцатый шестнадцатый семнадцатый восемнадцатый девятнадцатый"
        ordinals.split(' ').forEachIndexed { index, name ->
            put(name, index)
            put(if (name == "третий") "третьего" else name.dropLast(2) + "ого", index)
        }
        "двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто".split(' ')
            .forEachIndexed { index, name -> put(name, (index + 2) * 10) }
    }
    private val product = Regex("""^(?:iPhone|iPad|Windows|Galaxy|Pixel|Samsung|Xiaomi|PlayStation|Android|MacBook)$""", RegexOption.IGNORE_CASE)

    private fun normalizeModels(text: String): String {
        val words = text.split(spaces).toMutableList()
        fun number(i: Int) = words.getOrNull(i)?.lowercase()?.replace('ё', 'е')?.let(numbers::get)
        var i = 0
        while (i < words.size) {
            words[i] = brands[words[i].lowercase()] ?: words[i]
            if (product.matches(words[i])) {
                val s = words.getOrNull(i + 1)?.lowercase() in listOf("эс", "s")
                val pos = i + if (s) 2 else 1
                val first = number(pos)
                if (first != null) {
                    val unit = number(pos + 1)?.takeIf { first >= 20 && it in 1..9 } ?: 0
                    if (unit != 0) words.removeAt(pos + 1)
                    if (s) words.removeAt(pos - 1)
                    words[i + 1] = (if (s) "S" else "") + (first + unit)
                }
            }
            i++
        }
        return words.joinToString(" ")
    }

    // Inflect only recognized head nouns. A general suffix rule would turn «почему»,
    // «по-русски» or «уроку» into unrelated words.
    private val feminineHeads = setOf("музыку", "подборку", "сборку", "установку", "покупку",
        "настройку", "прошивку", "проверку", "ссылку", "загрузку", "скидку", "подписку",
        "инструкцию", "информацию", "презентацию", "лекцию", "статью", "песню", "историю",
        "версию", "рецензию", "фотографию", "трансляцию", "экскурсию", "документацию")
    private val plurals = mapOf("домов" to "дома", "городов" to "города", "лесов" to "леса",
        "островов" to "острова", "котов" to "коты", "цветов" to "цветы", "садов" to "сады",
        "автомобилей" to "автомобили", "пейзажей" to "пейзажи", "кораблей" to "корабли",
        "зданий" to "здания", "деревьев" to "деревья", "горы" to "горы", "машин" to "машины")
    private fun normalizeSubject(text: String, kind: Kind): String {
        val words = text.split(' ').toMutableList()
        val head = words.first()
        if (head.lowercase() in feminineHeads) {
            words[0] = head.dropLast(1) + if (head.endsWith("ю", true)) "я" else "а"
        }
        if (kind == Kind.IMAGE && words.size >= 2 && (head.endsWith("ых") || head.endsWith("их"))) {
            val plural = plurals[words[1]]
            if (plural != null) {
                words[0] = head.dropLast(1) + "е"
                words[1] = plural
            }
        }
        return words.joinToString(" ")
    }

    /** Try the selected package, its web search, then a generic handler. Never start a blank app. */
    fun dispatch(request: Request, start: (Destination) -> Boolean): Boolean {
        if (request.query.isBlank()) return false
        val q = URLEncoder.encode(request.query, "UTF-8").replace("+", "%20")
        val app = request.targetApp
        val filter = when (request.intent) {
            Kind.IMAGE -> "&tbm=isch"
            Kind.VIDEO -> "&tbm=vid"
            else -> ""
        }
        val google = "https://www.google.com/search?q=$q$filter"
        val url = when (app) {
            App.YOUTUBE -> "https://www.youtube.com/results?search_query=$q"
            App.YOUTUBE_MUSIC -> "https://music.youtube.com/search?q=$q"
            App.YANDEX_MUSIC -> "https://music.yandex.ru/search?text=$q"
            App.YANDEX -> {
                val section = when (request.intent) {
                    Kind.IMAGE -> "images/search"
                    Kind.VIDEO -> "video/search"
                    else -> "search/"
                }
                "https://yandex.ru/$section?text=$q"
            }
            App.RUTUBE -> "https://rutube.ru/search/?query=$q"
            App.DUCKDUCKGO -> "https://duckduckgo.com/?q=$q"
            App.WIKIPEDIA -> "https://ru.wikipedia.org/w/index.php?search=$q"
            else -> google
        }
        val attempts = linkedSetOf<Destination>()
        if (app == App.GOOGLE && request.intent == Kind.WEB) attempts += Destination(app.packageName, null)
        if (app.packageName != null) attempts += Destination(app.packageName, url)
        attempts += Destination(null, url)
        attempts += Destination(null, google)
        attempts += Destination(null, null)
        return attempts.any(start)
    }
}
