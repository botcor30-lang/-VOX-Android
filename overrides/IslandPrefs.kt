package com.botcore.vox

import android.content.Context
import android.content.SharedPreferences

enum class IslandStyle(val id: String) {
    APPLE_GLASS("glass"),
    FROSTED_GLASS("frosted"),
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
    val glassOpacity: Int = 170,
    val pixelOrbitEnabled: Boolean = true
)

class IslandPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vox_island_prefs", Context.MODE_PRIVATE)

    fun load(): IslandConfig = IslandConfig(
        style = IslandStyle.fromId(prefs.getString(KEY_STYLE, IslandStyle.APPLE_GLASS.id)),
        idleAnim = IdleAnim.fromId(prefs.getString(KEY_IDLE_ANIM, IdleAnim.BREATHING.id)),
        pressAnim = PressAnim.fromId(prefs.getString(KEY_PRESS_ANIM, PressAnim.SPRING.id)),
        thinkingBorderEnabled = prefs.getBoolean(KEY_THINKING_BORDER, true),
        glassOpacity = prefs.getInt(KEY_GLASS_OPACITY, 170).coerceIn(90, 230),
        pixelOrbitEnabled = prefs.getBoolean(KEY_PIXEL_ORBIT, true)
    )

    fun save(config: IslandConfig) {
        prefs.edit()
            .putString(KEY_STYLE, config.style.id)
            .putString(KEY_IDLE_ANIM, config.idleAnim.id)
            .putString(KEY_PRESS_ANIM, config.pressAnim.id)
            .putBoolean(KEY_THINKING_BORDER, config.thinkingBorderEnabled)
            .putInt(KEY_GLASS_OPACITY, config.glassOpacity.coerceIn(90, 230))
            .putBoolean(KEY_PIXEL_ORBIT, config.pixelOrbitEnabled)
            .apply()
    }

    companion object {
        const val ACTION_CONFIG_CHANGED = "com.botcore.vox.ACTION_CONFIG_CHANGED"
        private const val KEY_STYLE = "island_style"
        private const val KEY_IDLE_ANIM = "island_idle_anim"
        private const val KEY_PRESS_ANIM = "island_press_anim"
        private const val KEY_THINKING_BORDER = "island_thinking_border"
        private const val KEY_GLASS_OPACITY = "island_glass_opacity"
        private const val KEY_PIXEL_ORBIT = "island_pixel_orbit"
    }
}