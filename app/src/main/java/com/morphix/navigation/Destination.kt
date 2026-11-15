package com.morphix.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Type-safe destination keys for the app-owned Nav3 back stack. */
@Serializable
sealed interface Destination : NavKey

@Serializable
data object HomeDestination : Destination

@Serializable
data object SearchDestination : Destination

@Serializable
data object LibraryDestination : Destination

@Serializable
data object SettingsDestination : Destination

/** Debug-build-only proof screen for Contract 1. */
@Serializable
data object DebugDestination : Destination

@Serializable
data class VideoDestination(
    val videoId: String,
    val startMs: Long = 0L,
) : Destination

@Serializable
data class ChannelDestination(val url: String) : Destination
