package com.morphix.data.local

import android.net.Uri
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CollectionRef
import com.morphix.core.model.FeedRefreshResult
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.ImportResult
import com.morphix.core.model.Subscription
import com.morphix.core.model.VideoItem
import com.morphix.data.local.imports.ImportedSearch
import com.morphix.data.local.imports.ImportedWatch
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
     * Videos a refresh found on channels it had read before, oldest first: real uploads, never the
     * back catalogue of a channel just followed.
     */
    val newUploads: Flow<List<VideoItem>> get() = kotlinx.coroutines.flow.emptyFlow()

    /**
     * Fetches every subscribed channel's RSS feed with bounded concurrency and replaces the cache.
     * [force] refreshes channel metadata (avatars) even when cached.
     */
    suspend fun refresh(force: Boolean = false): FeedRefreshResult

    suspend fun clearCache()
}

/** A compact history projection used to enrich remote rows. */
data class WatchSnapshot(val positionMs: Long, val durationMs: Long, val completedAt: Long?)

/** What the recommender keeps about one watched video. */
data class VideoSignals(
    val related: List<VideoItem>,
    val category: String? = null,
    val tags: List<String> = emptyList(),
    /** The language model's topic name, when the video was labelled. */
    val topic: String? = null
)

/** The rows a list keeps for [day] (an epoch day). */
@kotlinx.serialization.Serializable
data class HeldList(val day: Long, val rows: List<com.morphix.core.api.Row>)

/** Related lists, categories and tags of watched videos, kept on the device for the recommender. */
interface RelatedCacheRepository {
    /** The entries for [videoIds] that are newer than [maxAgeMs]; missing ids are absent. */
    suspend fun get(videoIds: List<String>, maxAgeMs: Long): Map<String, VideoSignals>

    suspend fun put(videoId: String, signals: VideoSignals)

    /** Stores topic names for videos already in the cache; others are ignored. */
    suspend fun setTopics(topics: Map<String, String>)

    /**
     * Keeps the last "For you" list so the next start shows it at once. [list] tells filtered
     * lists apart; blank is For you itself. [clear] drops them all.
     */
    suspend fun saveLastFeed(items: List<com.morphix.core.model.VideoItem>, list: String = "") {}

    /** The saved [list]; empty when it was never saved. */
    suspend fun lastFeed(list: String = ""): List<com.morphix.core.model.VideoItem> = emptyList()

    /**
     * Video id → the days (epoch days) it was near the top of "For you", so a video offered
     * again and again without being watched can make room. [clear] drops it.
     */
    suspend fun shownDays(): Map<String, List<Long>> = emptyMap()

    suspend fun saveShownDays(days: Map<String, List<Long>>) {}

    /** Lists that stay the same for a day, by query. [clear] drops them. */
    suspend fun heldLists(): Map<String, HeldList> = emptyMap()

    suspend fun saveHeldLists(lists: Map<String, HeldList>) {}

    suspend fun clear()
}

/** One interest in the "For you" profile: a topic name and its share of recent watching (0..1). */
data class Interest(
    val label: String,
    val share: Double,
    /** Where the interest comes from: the user's watching in Morphix, or the Takeout import. */
    val source: InterestSource = InterestSource.Watching
)

enum class InterestSource { Watching, Imported }

/** One Takeout import, as Settings and the profile see it. */
data class ImportedBatch(
    val id: String,
    val importedAt: Long,
    val watches: Int,
    val channels: Int,
    val saved: Int,
    val searches: Int,
)

/**
 * Everything the "For you" starting profile is built from: the rows of every import in this
 * database (de-duplicated by video) and their search queries.
 */
data class ImportedHistory(
    val batches: List<ImportedBatch>,
    val watches: List<ImportedWatch>,
    val searches: List<ImportedSearch>,
) {
    /** When the newest import ran; null when there is none. */
    val importedAt: Long? = batches.maxOfOrNull { it.importedAt }

    /** Videos already watched on YouTube: "For you" never offers them again. */
    val watchedIds: Set<String> = watches.map { it.videoId }.toSet()
}

/** What a Takeout file or zip would bring, shown before anything is written. */
data class TakeoutSummary(
    /** Held by the repository until Apply or Discard. */
    val id: String,
    val watches: Int,
    val videos: Int,
    val channels: Int,
    val rewatches: Int,
    val saved: Int,
    val searches: Int,
    val musicSkipped: Int,
    val removedTitles: Int,
    val failures: Int,
    val errors: List<String> = emptyList(),
)

/** A preview that is ready to apply, or the reason nothing could be read. */
data class TakeoutPreview(val summary: TakeoutSummary? = null, val error: String? = null)

/** A row of an imported history with the import it came from, kept for Undo. */
data class ImportedWatchRow(val batchId: String, val watch: ImportedWatch)

/** A query of an imported history with the import it came from, kept for Undo. */
data class ImportedSearchRow(val batchId: String, val search: ImportedSearch)

/** What "Forget imported history" removed, so the snackbar's Undo can put it back. */
data class ForgottenImport(
    val batches: List<ImportedBatch>,
    val watches: List<ImportedWatchRow>,
    val searches: List<ImportedSearchRow>,
)

/**
 * The Takeout import behind "For you" (P9). Its rows are a base layer for recommendations, kept
 * apart from [HistoryRepository]: they never show in History, and a whole import can be forgotten
 * and restored in one step.
 */
interface ImportedHistoryRepository {
    /** Every import in the database, newest first; empty until a file is applied. */
    val batches: Flow<List<ImportedBatch>>

    /** All imported rows, de-duplicated by video; null when nothing was imported. */
    suspend fun history(): ImportedHistory?

    /** Parses picked files or a Takeout zip without writing anything. */
    suspend fun preview(uris: List<Uri>): TakeoutPreview

    /** Writes a previewed import. Null when the preview expired. */
    suspend fun apply(id: String): ImportedBatch?

    /** Drops a preview the user did not apply. */
    fun discard(id: String)

    /** Deletes one import, or every import when [batchId] is null; null when there was nothing. */
    suspend fun forget(batchId: String? = null): ForgottenImport?

    /** Puts a forgotten import back. */
    suspend fun restore(forgotten: ForgottenImport)
}

/** The latest interest profile the recommender computed, for Settings to show. In memory only. */
interface InterestProfileStore {
    val interests: kotlinx.coroutines.flow.StateFlow<List<Interest>>

    fun publish(interests: List<Interest>)
}

/** What the user told "For you": videos they are not interested in, and channels to leave out. */
data class RecommendationFeedback(
    val notInterested: Set<String> = emptySet(),
    /** Channels of the videos marked not interested; they rank a little lower. */
    val notInterestedChannels: Set<String> = emptySet(),
    val hiddenChannels: Set<String> = emptySet(),
    /** Channel id → name, for listing hidden channels. */
    val hiddenChannelNames: Map<String, String?> = emptyMap(),
    /** Video id → title, for listing videos marked Not interested. */
    val notInterestedTitles: Map<String, String?> = emptyMap(),
    /** Interests the user removed; videos on these topics no longer feed "For you". */
    val mutedTopics: Set<String> = emptySet()
)

interface RecommendationFeedbackRepository {
    val feedback: Flow<RecommendationFeedback>

    suspend fun notInterested(videoId: String, channelId: String?, title: String?)

    suspend fun hideChannel(channelId: String, channelName: String?)

    suspend fun unhideChannel(channelId: String)

    /** Undoes [notInterested] for one video. */
    suspend fun restoreVideo(videoId: String)

    suspend fun muteTopic(label: String)

    suspend fun unmuteTopic(label: String)

    /** Forgets every "Not interested" video. */
    suspend fun clearNotInterested()

    suspend fun clear()
}

interface HistoryRepository {
    val history: Flow<List<HistoryEntry>>

    /** Unfinished, most recently watched first. */
    val continueWatching: Flow<List<HistoryEntry>>

    /**
     * Where the next play of this video starts: exactly where it was last left, or 0 when it was
     * watched to its last few seconds. Null when it is not in history.
     */
    suspend fun getPosition(videoId: String): Long?

    /**
     * Saves progress. [completed] forces completion (playback ended); a position at or beyond 90 %
     * of a known duration completes it too. Completion is never cleared by a later progress save.
     */
    suspend fun record(video: VideoItem, positionMs: Long, durationMs: Long, completed: Boolean = false)

    /** Marks an existing history row completed. Returns false when the video was never watched. */
    suspend fun markCompleted(videoId: String): Boolean

    /** Takes back a completion: the video counts as not watched and starts from the beginning. */
    suspend fun markNotCompleted(videoId: String): Boolean

    suspend fun watchStates(videoIds: List<String>): Map<String, WatchSnapshot>

    suspend fun delete(videoId: String)

    suspend fun clear()

    /**
     * Adds [playedMs] of the user's time to [videoId] on [day] (see `WatchDay`). Deleting a video
     * from history or clearing history removes its time too.
     */
    suspend fun addWatchTime(videoId: String, day: Long, playedMs: Long)

    /** Stretches of [videoId] that were really played, as [start, end). */
    suspend fun spans(videoId: String): List<Pair<Long, Long>>

    /** Live stretches of [videoId]. Empty until a repository stores them. */
    fun observeSpans(videoId: String): Flow<List<Pair<Long, Long>>> = kotlinx.coroutines.flow.flowOf(emptyList())

    /** Replaces the stored stretches of [videoId]. Overlaps are already merged. */
    suspend fun replaceSpans(videoId: String, spans: List<Pair<Long, Long>>)
}

/** One collection item, whole video or part, with the collection's type. */
data class SavedPart(
    val collectionId: String,
    val collectionType: String?,
    val itemId: String,
    val videoId: String,
    val startMs: Long?,
    val endMs: Long?,
    val doneAt: Long?,
)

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
 * An ordered course a video belongs to: a collection whose videos carry the topic they teach, as the
 * Assistant's learning paths do.
 */
data class LessonPath(val collectionId: String, val title: String, val lessons: List<Lesson>) {
    data class Lesson(
        val videoId: String,
        val title: String,
        val topic: String?,
        val durationSec: Long?,
        val done: Boolean,
    )

    fun indexOf(videoId: String): Int = lessons.indexOfFirst { it.videoId == videoId }

    /** The lesson after [videoId]; null after the last, and when it is not a lesson here. */
    fun after(videoId: String): Lesson? = indexOf(videoId).takeIf { it >= 0 }?.let { lessons.getOrNull(it + 1) }

    /** The first lesson after [videoId] still to be done; null when there is none. */
    fun nextToDo(
        videoId: String
    ): Lesson? = indexOf(videoId).takeIf { it >= 0 }?.let { at -> lessons.drop(at + 1).firstOrNull { !it.done } }

    companion object {
        /** The item field that names a lesson's topic. */
        const val TOPIC = "topic"
    }
}

/**
 * User collections and their typed item fields. Deleting a collection deletes its items and
 * fields, never the `videos` metadata or watch history (plan D6).
 */
interface CollectionRepository {
    suspend fun create(name: String, type: String? = null, parentId: String? = null, id: String? = null, position: Int? = null): String

    suspend fun exists(collectionId: String): Boolean

    /**
     * The collection that says what follows [videoId]: a course it is a lesson of, else the first (by
     * position) that contains it. Liked does not count: it is no playlist.
     */
    suspend fun firstForVideo(videoId: String): CollectionRef?

    /** The course [videoId] is a lesson of, the same as [firstForVideo] picks; null when there is none. Live. */
    fun lessonPath(videoId: String): Flow<LessonPath?> = kotlinx.coroutines.flow.flowOf(null)

    suspend fun containsItem(collectionId: String, videoId: String): Boolean

    /** True when this collection item is present. A part's id is `<videoId>@<startMs>`. */
    suspend fun containsEntry(collectionId: String, itemId: String): Boolean

    suspend fun rename(collectionId: String, name: String): Boolean

    suspend fun delete(collectionId: String): Boolean

    suspend fun addItem(collectionId: String, videoId: String, position: Int? = null): Boolean

    /**
     * Saves a part. The item id is `<videoId>@<startMs>`. Returns false when that start is already
     * in the collection, or the collection does not exist.
     */
    suspend fun addPart(
        collectionId: String,
        videoId: String,
        startMs: Long,
        endMs: Long?,
        title: String?,
        position: Int? = null,
    ): Boolean

    /** The channels in this collection, in order; live. */
    fun channels(collectionId: String): Flow<List<ChannelSummary>>

    /** Adds [channel] at the end. False when it is already there, or the collection does not exist. */
    suspend fun addChannel(collectionId: String, channel: ChannelSummary): Boolean

    suspend fun removeChannel(collectionId: String, channelId: String): Boolean

    /** [itemId] absent removes the whole video. */
    suspend fun removeItem(collectionId: String, videoId: String, itemId: String? = null): Boolean

    /** [itemId] absent moves the whole video. */
    suspend fun moveItem(collectionId: String, videoId: String, position: Int, itemId: String? = null): Boolean

    /**
     * Whole videos in this order with these fields, all or nothing: false, and no change, when the
     * collection does not have them all. Items not named follow in the order they had.
     */
    suspend fun arrange(collectionId: String, items: List<Pair<String, Map<String, String>>>): Boolean

    /** [itemId] absent sets the field on the whole video. */
    suspend fun setField(collectionId: String, videoId: String, key: String, value: String, itemId: String? = null)

    suspend fun fields(collectionId: String, videoId: String): Map<String, String>

    /** Ids from [videoIds] that are in the collection. Used to post-filter remote rows. */
    suspend fun containedVideoIds(collectionId: String, videoIds: List<String>): Set<String>

    /**
     * The whole video after [afterVideoId], or the first whole video when it is null or not in the
     * collection. Parts are skipped. Null after the last whole video: a collection never wraps.
     */
    suspend fun nextVideoId(collectionId: String, afterVideoId: String?): String?

    /** The item, or null when this collection does not hold it. */
    suspend fun findEntry(collectionId: String, itemId: String): SavedPart?

    /** The item after [afterItemId] in collection order, including parts. Null at the end or when it is missing. */
    suspend fun itemAfter(collectionId: String, afterItemId: String): SavedPart?

    /** Every part of [videoId], in every collection. Moments have a null end. */
    suspend fun partsOf(videoId: String): List<SavedPart>

    /** Starts of parts the user or playback has marked done. Empty until a repository stores them. */
    fun observeDonePartStarts(videoId: String): Flow<List<Long>> = kotlinx.coroutines.flow.flowOf(emptyList())

    /**
     * Stores how much of a part was played. [done] sets doneAt once and keeps the first time;
     * false clears it. A missing item is ignored.
     */
    suspend fun setPartProgress(collectionId: String, itemId: String, watchedMs: Long, done: Boolean)

    /** Ticks a part done or not, without changing how much of it was played. */
    suspend fun setPartDone(collectionId: String, itemId: String, done: Boolean)

    /** Ids of the liked videos, live. */
    val likedIds: Flow<Set<String>>

    /** The liked videos, newest like first. */
    suspend fun liked(limit: Int): List<com.morphix.core.model.LikedVideo>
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
