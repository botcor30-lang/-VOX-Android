package com.botcore.vox

import android.content.Context
import android.content.SharedPreferences

enum class IslandStyle(val id: String) {
    APPLE_GLASS("glass"),
    FROSTED_GLASS("frosted"),
    MATTE_GLASS("matte"),
    TRANSPARENT_GLASS("transparent"),
    DISTORTED_GLASS("distorted"),
    LIQUID_GLASS("liquid"),
    TINTED_GLASS("tinted"),
    CLASSIC_GLASS("classic"),
    CLASSIC_BLACK("black"),
    NEON("neon"),
    GRAPHITE("graphite"),
    LIGHT_MINIMAL("light");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: APPLE_GLASS
    }
}

enum class IdleAnim(val id: String) {
    BREATHING("breathing"),
    FLOAT("float"),
    PULSE("pulse"),
    OFF("off");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: BREATHING
    }
}

enum class PressAnim(val id: String) {
    SPRING("spring"),
    RIPPLE("ripple"),
    DIM("dim"),
    OFF("off");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: SPRING
    }
}

data class IslandConfig(
    val style: IslandStyle = IslandStyle.APPLE_GLASS,
    val idleAnim: IdleAnim = IdleAnim.BREATHING,
    val pressAnim: PressAnim = PressAnim.SPRING,
    val thinkingBorderEnabled: Boolean = true,
    val rainbowEdgeEnabled: Boolean = true,
    val conversationColorEnabled: Boolean = true,
    val glowIntensity: Int = 38,
    val animationSpeed: Int = 100,
    val glassOpacity: Int = 170,
    val pixelOrbitEnabled: Boolean = true,
    val holidaySnowEnabled: Boolean = false,
    val holidayGarlandEnabled: Boolean = false,
    val holidaySparklesEnabled: Boolean = false,
    val holidayPalette: Int = 0,
    val holidaySnowIntensity: Int = 55,
    val holidaySnowSpeed: Int = 100,
    val holidaySnowAccumulation: Int = 45,
    val holidayGarlandBlinkSpeed: Int = 3,
    val holidayGarlandBulbSize: Int = 3,
    val holidayGarlandBlinkIntervalMs: Int = 1000,
    val holidaySnowClearToken: Int = 0
)

class IslandPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vox_island_prefs", Context.MODE_PRIVATE)

    fun load(): IslandConfig = IslandConfig(
        style = IslandStyle.fromId(prefs.getString(KEY_STYLE, IslandStyle.APPLE_GLASS.id)),
        idleAnim = IdleAnim.fromId(prefs.getString(KEY_IDLE_ANIM, IdleAnim.BREATHING.id)),
        pressAnim = PressAnim.fromId(prefs.getString(KEY_PRESS_ANIM, PressAnim.SPRING.id)),
        thinkingBorderEnabled = prefs.getBoolean(KEY_THINKING_BORDER, true),
        rainbowEdgeEnabled = prefs.getBoolean(KEY_RAINBOW_EDGE, true),
        conversationColorEnabled = prefs.getBoolean(KEY_CONVERSATION_COLOR, true),
        glowIntensity = prefs.getInt(KEY_GLOW_INTENSITY, 38).coerceIn(0, 100),
        animationSpeed = prefs.getInt(KEY_ANIMATION_SPEED, 100).coerceIn(30, 250),
        glassOpacity = prefs.getInt(KEY_GLASS_OPACITY, 170).coerceIn(45, 230),
        pixelOrbitEnabled = prefs.getBoolean(KEY_PIXEL_ORBIT, true),
        holidaySnowEnabled = prefs.getBoolean(KEY_HOLIDAY_SNOW, false),
        holidayGarlandEnabled = prefs.getBoolean(KEY_HOLIDAY_GARLAND, false),
        holidaySparklesEnabled = prefs.getBoolean(KEY_HOLIDAY_SPARKLES, false),
        holidayPalette = prefs.getInt(KEY_HOLIDAY_PALETTE, 0).coerceIn(0, 5),
        holidaySnowIntensity = prefs.getInt(KEY_HOLIDAY_SNOW_INTENSITY, 55).coerceIn(5, 100),
        holidaySnowSpeed = prefs.getInt(KEY_HOLIDAY_SNOW_SPEED, 100).coerceIn(30, 250),
        holidaySnowAccumulation = prefs.getInt(KEY_HOLIDAY_SNOW_ACCUMULATION, 45).coerceIn(0, 100),
        holidayGarlandBlinkSpeed = prefs.getInt(KEY_HOLIDAY_GARLAND_BLINK, 3).coerceIn(1, 5),
        holidayGarlandBulbSize = prefs.getInt(KEY_HOLIDAY_GARLAND_SIZE, 3).coerceIn(1, 5),
        holidayGarlandBlinkIntervalMs = prefs.getInt(KEY_HOLIDAY_GARLAND_INTERVAL, 1000).coerceIn(250, 3000),
        holidaySnowClearToken = prefs.getInt(KEY_HOLIDAY_SNOW_CLEAR, 0)
    )

    fun save(config: IslandConfig) {
        prefs.edit()
            .putString(KEY_STYLE, config.style.id)
            .putString(KEY_IDLE_ANIM, config.idleAnim.id)
            .putString(KEY_PRESS_ANIM, config.pressAnim.id)
            .putBoolean(KEY_THINKING_BORDER, config.thinkingBorderEnabled)
            .putBoolean(KEY_RAINBOW_EDGE, config.rainbowEdgeEnabled)
            .putBoolean(KEY_CONVERSATION_COLOR, config.conversationColorEnabled)
            .putInt(KEY_GLOW_INTENSITY, config.glowIntensity.coerceIn(0, 100))
            .putInt(KEY_ANIMATION_SPEED, config.animationSpeed.coerceIn(30, 250))
            .putInt(KEY_GLASS_OPACITY, config.glassOpacity.coerceIn(45, 230))
            .putBoolean(KEY_PIXEL_ORBIT, config.pixelOrbitEnabled)
            .putBoolean(KEY_HOLIDAY_SNOW, config.holidaySnowEnabled)
            .putBoolean(KEY_HOLIDAY_GARLAND, config.holidayGarlandEnabled)
            .putBoolean(KEY_HOLIDAY_SPARKLES, config.holidaySparklesEnabled)
            .putInt(KEY_HOLIDAY_PALETTE, config.holidayPalette.coerceIn(0, 5))
            .putInt(KEY_HOLIDAY_SNOW_INTENSITY, config.holidaySnowIntensity.coerceIn(5, 100))
            .putInt(KEY_HOLIDAY_SNOW_SPEED, config.holidaySnowSpeed.coerceIn(30, 250))
            .putInt(KEY_HOLIDAY_SNOW_ACCUMULATION, config.holidaySnowAccumulation.coerceIn(0, 100))
            .putInt(KEY_HOLIDAY_GARLAND_BLINK, config.holidayGarlandBlinkSpeed.coerceIn(1, 5))
            .putInt(KEY_HOLIDAY_GARLAND_SIZE, config.holidayGarlandBulbSize.coerceIn(1, 5))
            .putInt(KEY_HOLIDAY_GARLAND_INTERVAL, config.holidayGarlandBlinkIntervalMs.coerceIn(250, 3000))
            .putInt(KEY_HOLIDAY_SNOW_CLEAR, config.holidaySnowClearToken)
            .apply()
    }

    companion object {
        const val ACTION_CONFIG_CHANGED = "com.botcore.vox.ACTION_CONFIG_CHANGED"
        private const val KEY_STYLE = "island_style"
        private const val KEY_IDLE_ANIM = "island_idle_anim"
        private const val KEY_PRESS_ANIM = "island_press_anim"
        private const val KEY_THINKING_BORDER = "island_thinking_border"
        private const val KEY_RAINBOW_EDGE = "island_rainbow_edge"
        private const val KEY_CONVERSATION_COLOR = "island_conversation_color"
        private const val KEY_GLOW_INTENSITY = "island_glow_intensity"
        private const val KEY_ANIMATION_SPEED = "island_animation_speed"
        private const val KEY_GLASS_OPACITY = "island_glass_opacity"
        private const val KEY_PIXEL_ORBIT = "island_pixel_orbit"
        private const val KEY_HOLIDAY_SNOW = "island_holiday_snow"
        private const val KEY_HOLIDAY_GARLAND = "island_holiday_garland"
        private const val KEY_HOLIDAY_SPARKLES = "island_holiday_sparkles"
        private const val KEY_HOLIDAY_PALETTE = "island_holiday_palette"
        private const val KEY_HOLIDAY_SNOW_INTENSITY = "island_holiday_snow_intensity"
        private const val KEY_HOLIDAY_SNOW_SPEED = "island_holiday_snow_speed"
        private const val KEY_HOLIDAY_SNOW_ACCUMULATION = "island_holiday_snow_accumulation"
        private const val KEY_HOLIDAY_GARLAND_BLINK = "island_holiday_garland_blink"
        private const val KEY_HOLIDAY_GARLAND_SIZE = "island_holiday_garland_size"
        private const val KEY_HOLIDAY_GARLAND_INTERVAL = "island_holiday_garland_interval"
        private const val KEY_HOLIDAY_SNOW_CLEAR = "island_holiday_snow_clear"
    }
}