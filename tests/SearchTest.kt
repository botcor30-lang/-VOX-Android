package com.botcore.vox

import com.botcore.vox.VoxSearch.App
import com.botcore.vox.VoxSearch.Kind
import java.net.URI
import java.net.URLDecoder

// Compile both files with android.jar on the compile classpath only. No Android device required.
// kotlinc -cp "$ANDROID_HOME/platforms/android-35/android.jar" overrides/VoxCommandRouter.kt tests/SearchTest.kt -include-runtime -d search.jar
// java -jar search.jar
private data class Case(val phrase: String, val intent: Kind, val app: App, val query: String)

private val cases = listOf(
    Case("VOX, найди обзор на YouTube, например обзор iPhone семнадцатого", Kind.VIDEO, App.YOUTUBE, "обзор iPhone 17"),
    Case("Найди обзор на YouTube онлайн обзор Айфона семнадцатого", Kind.VIDEO, App.YOUTUBE, "обзор iPhone 17"),
    Case("VOX, найди обзор на YouTube, обзор iPhone 17", Kind.VIDEO, App.YOUTUBE, "обзор iPhone 17"),
    Case("VOX, поищи на YouTube видео про сборку игрового ПК", Kind.VIDEO, App.YOUTUBE, "сборка игрового ПК"),
    Case("VOX, найди на YouTube лучшие игры 2026 года", Kind.VIDEO, App.YOUTUBE, "лучшие игры 2026 года"),
    Case("VOX, открой YouTube и найди обзор Samsung Galaxy S26 Ultra", Kind.VIDEO, App.YOUTUBE, "обзор Samsung Galaxy S26 Ultra"),
    Case("VOX, найди в интернете инструкцию по установке Windows 11", Kind.WEB, App.BROWSER, "инструкция по установке Windows 11"),
    Case("VOX, поищи в Google, сколько стоит iPhone 17 Pro", Kind.WEB, App.GOOGLE, "сколько стоит iPhone 17 Pro"),
    Case("VOX, найди фотографии красивых домов у моря", Kind.IMAGE, App.BROWSER, "красивые дома у моря"),
    Case("VOX, найди музыку из фильма Интерстеллар", Kind.MUSIC, App.YOUTUBE_MUSIC, "музыка из фильма Интерстеллар"),
    Case("Найди обзор iPhone 17 без рекламы", Kind.WEB, App.BROWSER, "обзор iPhone 17 без рекламы"),
    Case("Найди сравнение iPhone 17 и Samsung S26", Kind.WEB, App.BROWSER, "сравнение iPhone 17 и Samsung S26"),
    Case("Вокс, пожалуйста, найди мне обзор игры на ютубе", Kind.VIDEO, App.YOUTUBE, "обзор игры"),
    Case("покажи видео про северное сияние", Kind.VIDEO, App.YOUTUBE, "северное сияние"),
    Case("в Google найди расписание поездов", Kind.WEB, App.GOOGLE, "расписание поездов"),
    Case("YouTube, поищи уроки Kotlin", Kind.VIDEO, App.YOUTUBE, "уроки Kotlin"),
    Case("поищи через Яндекс гостиницы в Туле до 5000 рублей", Kind.WEB, App.YANDEX, "гостиницы в Туле до 5000 рублей"),
    Case("Открой ютуб затем найди тест Galaxy эс двадцать шесть", Kind.VIDEO, App.YOUTUBE, "тест Galaxy S26"),
    Case("покажи в Google картинки звёздного неба", Kind.IMAGE, App.GOOGLE, "звёздного неба"),
    Case("поищи видео про Kotlin в Google", Kind.VIDEO, App.GOOGLE, "Kotlin"),
    Case("поищи в браузере обзор обзор новых телефонов", Kind.WEB, App.BROWSER, "обзор новых телефонов"),
    Case("Эй, Вокс, можешь найти в интернете обзор Google Pixel восемь Pro без рекламы и без спойлеров", Kind.WEB, App.BROWSER, "обзор Google Pixel 8 Pro без рекламы и без спойлеров"),
    Case("Найди на YouTube Windows одиннадцать и Windows десять", Kind.VIDEO, App.YOUTUBE, "Windows 11 и Windows 10"),
    Case("Найди найди тест камеры тест камеры ночью", Kind.WEB, App.BROWSER, "тест камеры ночью"),
    Case("Загугли C++ & C# 100% #1", Kind.WEB, App.GOOGLE, "C++ & C# 100% #1"),
    Case("поищи в Chrome C++ & C# 100% #1", Kind.WEB, App.CHROME, "C++ & C# 100% #1"),
    Case("найди песню из сериала в Яндекс Музыке", Kind.MUSIC, App.YANDEX_MUSIC, "песня из сериала"),
    Case("найди в YouTube Music саундтрек к игре", Kind.MUSIC, App.YOUTUBE_MUSIC, "саундтрек к игре"),
    Case("покажи на Rutube фильмы 2025 года", Kind.VIDEO, App.RUTUBE, "фильмы 2025 года"),
    Case("найди в Википедии Антарктида", Kind.WEB, App.WIKIPEDIA, "Антарктида"),
    Case("поищи в DuckDuckGo Android 15 & Android 16", Kind.WEB, App.DUCKDUCKGO, "Android 15 & Android 16"),
    Case("поищи картинки маяков в Яндексе", Kind.IMAGE, App.YANDEX, "маяков"),
    Case("Найди на ютубе как включить фонарик и настроить громкость", Kind.VIDEO, App.YOUTUBE, "как включить фонарик и настроить громкость"),
    Case("проверь в интернете скорость интернета", Kind.WEB, App.BROWSER, "скорость интернета"),
    Case("что такое YouTube", Kind.WEB, App.BROWSER, "что такое YouTube"),
    Case("Найди сколько стоит iPhone 17 в Google", Kind.WEB, App.GOOGLE, "сколько стоит iPhone 17"),
    Case("Сколько стоит iPhone 17 в Google", Kind.WEB, App.GOOGLE, "Сколько стоит iPhone 17"),
    Case("Найди на YouTube онлайн-курс английского", Kind.VIDEO, App.YOUTUBE, "онлайн-курс английского"),
    Case("Найди онлайн-курс для начинающих", Kind.WEB, App.BROWSER, "онлайн-курс для начинающих"),
    Case("Найди в интернете на YouTube обзор камеры", Kind.VIDEO, App.YOUTUBE, "обзор камеры"),
    Case("Найди доступ к фотографиям в Google Фото", Kind.WEB, App.BROWSER, "доступ к фотографиям в Google Фото"),
    Case("Покажи уроку альтернативу", Kind.WEB, App.BROWSER, "уроку альтернативу"),
    Case("Покажи Баку летом", Kind.WEB, App.BROWSER, "Баку летом"),
    Case("найди как включить субтитры на YouTube", Kind.WEB, App.BROWSER, "как включить субтитры на YouTube"),
    Case("Вокс, покажи в браузере онлайн-игры на двоих без регистрации", Kind.WEB, App.BROWSER, "онлайн-игры на двоих без регистрации"),
    Case("найди тесты на YouTube, например, тесты электрических велосипедов до 100 000 рублей для поездок по городу зимой, пожалуйста", Kind.VIDEO, App.YOUTUBE, "тесты электрических велосипедов до 100 000 рублей для поездок по городу зимой")
)

private fun checkDelivery(case: Case, request: VoxSearch.Request) {
    val attempts = mutableListOf<VoxSearch.Destination>()
    // Inspect every outbound request, including the final fallback when no app handles any of them.
    check(!VoxSearch.dispatch(request) { attempts += it; false })
    val first = attempts.first()
    val packages = mapOf(
        App.YOUTUBE to "com.google.android.youtube",
        App.YOUTUBE_MUSIC to "com.google.android.apps.youtube.music",
        App.YANDEX_MUSIC to "ru.yandex.music",
        App.YANDEX to "ru.yandex.searchplugin",
        App.CHROME to "com.android.chrome",
        App.GOOGLE to "com.google.android.googlequicksearchbox",
        App.RUTUBE to "ru.rutube.app",
        App.WIKIPEDIA to "org.wikipedia",
        App.DUCKDUCKGO to "com.duckduckgo.mobile.android"
    )
    check(first.packageName == packages[case.app])
    if (case.app == App.GOOGLE && case.intent == Kind.WEB) check(first.url == null)
    if (case.app == App.YOUTUBE) check(first.url!!.startsWith("https://www.youtube.com/results?search_query="))
    if (case.app == App.YOUTUBE_MUSIC) check(first.url!!.startsWith("https://music.youtube.com/search?q="))
    if (case.intent == Kind.IMAGE) check("&tbm=isch" in first.url!! || "images/search" in first.url)
    if (case.intent == Kind.VIDEO && case.app == App.GOOGLE) check("&tbm=vid" in first.url!!)

    for (out in attempts) {
        val url = out.url ?: continue // ACTION_WEB_SEARCH uses Request.query directly.
        val encoded = URI(url).rawQuery.split('&').single {
            it.substringBefore('=') in setOf("q", "query", "search", "text", "search_query")
        }.substringAfter('=')
        check(URLDecoder.decode(encoded, "UTF-8") == case.query) { "Incorrect query in $url" }
    }
    val observed = mutableListOf<VoxSearch.Destination>()
    check(VoxSearch.dispatch(request) { observed += it; true })
    check(observed == listOf(first))
    // No target package installed. The first accepted web link must contain the same query.
    check(VoxSearch.dispatch(request) { it.packageName == null && it.url != null })
}

fun main() {
    var failed = 0
    cases.forEachIndexed { index, case ->
        runCatching {
            val result = checkNotNull(VoxSearch.normalize(VoxSearch.joinLaunchAndSearch(case.phrase)))
            check(result.intent == case.intent && result.targetApp == case.app && result.query == case.query) {
                "Got $result"
            }
            check(result.confidence > 0.0 && result.confidence <= 1.0)
            checkDelivery(case, result)
            println("OK ${index + 1} ${result.intent}/${result.targetApp} -> ${result.query}")
        }.onFailure { error ->
            failed++
            println("FAILED $case: $error")
        }
    }
    check(failed == 0) { "$failed search cases failed" }
    val nonSearch = listOf("Открой YouTube", "VOX, открой настройки", "поставь будильник на 07:10",
        "Покажи мои планы", "Покажи буфер обмена", "найди заметку про фильм", "проверь сеть",
        "поставь музыку на паузу", "пауза", "Включи фонарик", "найди фото", "найди видео", "напиши маме в Telegram найди кота")
    nonSearch.forEach { check(VoxSearch.normalize(it) == null) { "Unexpected search: $it" } }
    check(VoxSearch.openYouTubeOnly("Вокс, открой YouTube"))
    val blank = checkNotNull(VoxSearch.normalize("VOX, найди на YouTube"))
    check(!VoxSearch.dispatch(blank) { error("Must not launch empty search") })
    println("Passed ${cases.size} search and ${nonSearch.size} non-search cases. Targets simulated, no external apps started.")
}
