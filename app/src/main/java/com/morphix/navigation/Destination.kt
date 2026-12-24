package com.morphix.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Type-safe destination keys for the app-owned Nav3 back stack. */
@Serializable
sealed interface Destination : NavKey

/** A screen rendered from the Experience Definition. [params] fill its declared screen params. */
@Serializable
data class DynamicDestination(val screenId: String, val params: Map<String, String> = emptyMap()) : Destination

@Serializable
data object SearchDestination : Destination

@Serializable
data object SettingsDestination : Destination

/** Native workflow run log. */
@Serializable
data object WorkflowRunsDestination : Destination

/** Native list of videos saved for offline playback. */
@Serializable
data object DownloadsDestination : Destination

/** Debug-build-only proof screen for Contract 1. */
@Serializable
data object DebugDestination : Destination

/** Debug-build-only Experience Definition panel (patches, undo, reset, versions). */
@Serializable
data object ExperienceDebugDestination : Destination

/**
 * [startMs] null resumes where the video was left. Zero is the beginning, so a saved page that
 * omitted the start still resumes: the old default of 0 is no longer written for a plain open.
 */
@Serializable
data class VideoDestination(
    val videoId: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
) : Destination

/** The Shorts player, at [startId] among the Shorts of the list it was opened from. */
@Serializable
data class ShortsDestination(val videoIds: List<String>, val startId: String) : Destination

@Serializable
data class ChannelDestination(val url: String) : Destination

@Serializable
data class PlaylistDestination(val id: String) : Destination
