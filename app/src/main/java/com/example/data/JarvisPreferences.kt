package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SpeedPreset(val label: String, val speechRate: Float, val focusRingMs: Long) {
    CALM("Calm 0.8x", 0.85f, 380L),
    BALANCED("Balanced 1.0x", 1.0f, 250L),
    TURBO("Turbo 1.5x", 1.35f, 120L)
}

data class JarvisSettings(
    val darkTheme: Boolean = true,
    val speedPreset: SpeedPreset = SpeedPreset.BALANCED,
    val earconsEnabled: Boolean = true,
    val hapticsEnabled: Boolean = false,
    val whisperMode: Boolean = false,
    val safeModeEnabled: Boolean = true,
    val autoSleepEnabled: Boolean = true,
    val overlayHudEnabled: Boolean = false,
    val dailyTokenCap: Int = 50_000,
    val tokensUsedToday: Int = 0,
    val lastUsageDayKey: String = ""
)

class JarvisPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<JarvisSettings> = _settings.asStateFlow()

    private fun load(): JarvisSettings {
        val today = currentDayKey()
        val storedDay = prefs.getString("usage_day", today).orEmpty()
        val tokensToday = if (storedDay == today) prefs.getInt("tokens_today", 0) else 0
        val presetName = prefs.getString("speed_preset", SpeedPreset.BALANCED.name).orEmpty()
        val preset = runCatching { SpeedPreset.valueOf(presetName) }.getOrDefault(SpeedPreset.BALANCED)
        return JarvisSettings(
            darkTheme = prefs.getBoolean("dark_theme", true),
            speedPreset = preset,
            earconsEnabled = prefs.getBoolean("earcons", true),
            hapticsEnabled = prefs.getBoolean("haptics", false),
            whisperMode = prefs.getBoolean("whisper_mode", false),
            safeModeEnabled = prefs.getBoolean("safe_mode", true),
            autoSleepEnabled = prefs.getBoolean("auto_sleep", true),
            overlayHudEnabled = prefs.getBoolean("overlay_hud_enabled", false),
            dailyTokenCap = prefs.getInt("daily_token_cap", 50_000),
            tokensUsedToday = tokensToday,
            lastUsageDayKey = today
        )
    }

    fun update(transform: (JarvisSettings) -> JarvisSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putBoolean("dark_theme", next.darkTheme)
            .putString("speed_preset", next.speedPreset.name)
            .putBoolean("earcons", next.earconsEnabled)
            .putBoolean("haptics", next.hapticsEnabled)
            .putBoolean("whisper_mode", next.whisperMode)
            .putBoolean("safe_mode", next.safeModeEnabled)
            .putBoolean("auto_sleep", next.autoSleepEnabled)
            .putBoolean("overlay_hud_enabled", next.overlayHudEnabled)
            .putInt("daily_token_cap", next.dailyTokenCap)
            .putInt("tokens_today", next.tokensUsedToday)
            .putString("usage_day", next.lastUsageDayKey)
            .apply()
    }

    fun recordTokenUsage(tokens: Int) {
        if (tokens <= 0) return
        val today = currentDayKey()
        update { current ->
            val base = if (current.lastUsageDayKey == today) current.tokensUsedToday else 0
            current.copy(tokensUsedToday = base + tokens, lastUsageDayKey = today)
        }
    }

    private fun currentDayKey(): String {
        val dayIndex = System.currentTimeMillis() / 86_400_000L
        return dayIndex.toString()
    }
}
