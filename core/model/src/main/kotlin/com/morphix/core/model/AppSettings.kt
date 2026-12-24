package com.morphix.core.model

import kotlinx.serialization.Serializable

enum class ThemeMode { System, Light, Dark }

enum class VideoQuality(val maxHeight: Int?) {
    Auto(null),
    P1080(1080),
    P720(720),
    P480(480),
    P360(360)
}

/** How sharp wide video thumbnails are: [Auto] follows the connection. */
enum class ThumbnailQuality { Auto, High, DataSaver }

/** User preferences. Persisted in Room by data/local. */
@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val wifiQuality: VideoQuality = VideoQuality.Auto,
    val mobileQuality: VideoQuality = VideoQuality.P720,
    val backgroundPlayback: Boolean = true,
    val autoplayNext: Boolean = false,
    /** Stop writing new watch history rows and resume points. */
    val pauseHistory: Boolean = false,
    /** Stop learning new interests / AI interest names; For you keeps what it already has. */
    val pauseLearning: Boolean = false,
    /** Since when [pauseLearning] is on: what the user did later does not shape For you. */
    val learningPausedAt: Long? = null,
    val defaultSpeed: Float = 1f,
    /**
     * Audio language to pick when a video has several tracks (ISO 639-1, e.g. "en"); null plays
     * each video's original track. A video without this language plays its original.
     */
    val audioLanguage: String? = "en",
    val captionsEnabled: Boolean = false,
    /**
     * Name "For you" interests with the Assistant's language model. Sends the titles, channels,
     * categories and tags of the most-watched recent videos to that model's provider.
     */
    val aiInterestLabels: Boolean = true,
    /** Skip community-marked sponsor segments (read-only SponsorBlock lookup). */
    val sponsorBlock: Boolean = false,
    /**
     * Where SponsorBlock has nothing, find sponsor reads, self-promotion and interaction
     * reminders in the English captions with the downloaded on-device model.
     */
    val detectSegments: Boolean = false,
    /** Jump over marked segments; when off, a Skip button appears while one plays. */
    val autoSkipSegments: Boolean = true,
    /** Show DeArrow community titles and thumbnails on the video screen. */
    val deArrow: Boolean = false,
    /** Shrink a playing video into picture-in-picture when the app goes to the background. */
    val pictureInPicture: Boolean = true,
    /** Slide the title and tabs at the top away while scrolling down; scrolling up brings them back. */
    val hideBarsOnScroll: Boolean = true,
    /** Auto: sharp on Wi-Fi and fast mobile data, medium on slow mobile data. */
    val thumbnailQuality: ThumbnailQuality = ThumbnailQuality.Auto,
    /**
     * Keep an on-device log of which sections are opened and what is searched, to suggest layout
     * changes. Off by default; nothing is recorded or kept while it is off.
     */
    val usageSuggestions: Boolean = false
) {
    /** Pausing remembers when, so For you can leave out what came after; pausing again keeps the first time. */
    fun pauseLearning(paused: Boolean, now: Long): AppSettings =
        copy(pauseLearning = paused, learningPausedAt = if (paused) learningPausedAt ?: now else null)
}
