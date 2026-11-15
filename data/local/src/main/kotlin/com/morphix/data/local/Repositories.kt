package com.morphix.data.local

import android.net.Uri
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.FeedRefreshResult
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.ImportResult
import com.morphix.core.model.Subscription
import com.morphix.core.model.VideoItem
import kotlinx.coroutines.flow.Flow

interface SubscriptionRepository {
    val subscriptions: Flow<List<Subscription>>

    fun isSubscribed(channelId: String): Flow<Boolean>

    suspend fun subscribe(channel: ChannelSummary)

    suspend fun unsubscribe(channelId: String)

    /** Detects NewPipe JSON or Takeout CSV from the document's name/content. */
    suspend fun importFrom(uri: Uri): ImportResult

    /** Writes NewPipe compatible JSON to the chosen document. */
    suspend fun exportTo(uri: Uri): Int

    /** NewPipe compatible JSON, also used by the share sheet and tests. */
    suspend fun exportJson(): String
}

interface FeedRepository {
    /** Cached feed, newest first. Emits instantly from Room, then updates after a refresh. */
    val feed: Flow<List<VideoItem>>

    val lastUpdated: Flow<Long?>

    /**
     * Fetches every subscribed channel's RSS feed with bounded concurrency and replaces the cache.
     * [force] refreshes channel metadata (avatars) even when cached.
     */
    suspend fun refresh(force: Boolean = false): FeedRefreshResult

    suspend fun clearCache()
}

interface HistoryRepository {
    val history: Flow<List<HistoryEntry>>

    /** Unfinished, most recently watched first. */
    val continueWatching: Flow<List<HistoryEntry>>

    suspend fun getPosition(videoId: String): Long?

    suspend fun record(video: VideoItem, positionMs: Long, durationMs: Long)

    suspend fun delete(videoId: String)

    suspend fun clear()
}

interface SearchHistoryRepository {
    val recent: Flow<List<String>>

    suspend fun add(query: String)

    suspend fun delete(query: String)

    suspend fun clear()
}

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun update(transform: (AppSettings) -> AppSettings)

    suspend fun set(settings: AppSettings)
}
