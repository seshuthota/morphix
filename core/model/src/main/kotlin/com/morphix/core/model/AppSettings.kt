package com.morphix.core.model

import kotlinx.serialization.Serializable

enum class ThemeMode { System, Light, Dark }

enum class VideoQuality(val maxHeight: Int?) {
    Auto(null),
    P1080(1080),
    P720(720),
    P480(480),
    P360(360),
}

/** User preferences. Persisted in Room by data/local. */
@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val wifiQuality: VideoQuality = VideoQuality.Auto,
    val mobileQuality: VideoQuality = VideoQuality.P720,
    val backgroundPlayback: Boolean = true,
    val autoplayNext: Boolean = false,
    val defaultSpeed: Float = 1f,
    val captionsEnabled: Boolean = false,
)
