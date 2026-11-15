package com.morphix.data.local

import android.net.Uri
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.FeedRefreshResult
import com.morphix.core.model.CollectionRef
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

/** A compact history projection used to enrich remote rows. */
data class WatchSnapshot(
    val positionMs: Long,
    val durationMs: Long,
    val completedAt: Long?,
)

interface HistoryRepository {
    val history: Flow<List<HistoryEntry>>

    /** Unfinished, most recently watched first. */
    val continueWatching: Flow<List<HistoryEntry>>

    suspend fun getPosition(videoId: String): Long?

    /**
     * Saves progress. [completed] forces completion (playback ended); a position at or beyond 90 %
     * of a known duration completes it too. Completion is never cleared by a later progress save.
     */
    suspend fun record(
        video: VideoItem,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean = false,
    )

    /** Marks an existing history row completed. Returns false when the video was never watched. */
    suspend fun markCompleted(videoId: String): Boolean

    suspend fun watchStates(videoIds: List<String>): Map<String, WatchSnapshot>

    suspend fun delete(videoId: String)

    suspend fun clear()
}

/** One metadata row per video referenced by history or a collection. */
interface VideoRepository {
    suspend fun upsert(video: VideoItem)

    suspend fun find(videoId: String): VideoItem?

    /**
     * Stores the authoritative duration from loaded stream details: updates the row's duration, or
     * inserts the row when the video is not cached yet. Other cached fields are left alone.
     */
    suspend fun recordDuration(video: VideoItem)
}

/**
 * User collections and their typed item fields. Deleting a collection deletes its items and
 * fields, never the `videos` metadata or watch history (plan D6).
 */
interface CollectionRepository {
    suspend fun create(
        name: String,
        type: String? = null,
        parentId: String? = null,
        id: String? = null,
        position: Int? = null,
    ): String

    suspend fun exists(collectionId: String): Boolean

    /** The first collection (by position) that contains [videoId], or null. */
    suspend fun firstForVideo(videoId: String): CollectionRef?

    suspend fun containsItem(collectionId: String, videoId: String): Boolean

    suspend fun rename(collectionId: String, name: String): Boolean

    suspend fun delete(collectionId: String): Boolean

    suspend fun addItem(collectionId: String, videoId: String, position: Int? = null): Boolean

    suspend fun removeItem(collectionId: String, videoId: String): Boolean

    suspend fun moveItem(collectionId: String, videoId: String, position: Int): Boolean

    suspend fun setField(collectionId: String, videoId: String, key: String, value: String)

    suspend fun fields(collectionId: String, videoId: String): Map<String, String>

    /** Ids from [videoIds] that are in the collection. Used to post-filter remote rows. */
    suspend fun containedVideoIds(collectionId: String, videoIds: List<String>): Set<String>

    /**
     * The item after [afterVideoId], or the first item when it is null or not in the collection.
     * Null after the last item: a collection never wraps around.
     */
    suspend fun nextVideoId(collectionId: String, afterVideoId: String?): String?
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
