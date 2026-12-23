package com.morphix.data.local.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A followed channel. [subscribedAt] survives re-subscribing. */
@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val channelId: String,
    val url: String,
    val name: String,
    val avatarUrl: String?,
    val subscribedAt: Long,
)

/**
 * One video in the cached subscription feed.
 *
 * [channelName], [channelUrl] and [url] are denormalized so the feed renders without a join.
 */
@Entity(
    tableName = "feed_items",
    indices = [
        Index(value = ["channelId"]),
        Index(value = ["uploadedAt"]),
        Index(value = ["fetchedAt"]),
    ],
)
data class FeedItemEntity(
    @PrimaryKey val videoId: String,
    val channelId: String,
    val channelName: String?,
    val channelUrl: String?,
    val channelAvatarUrl: String? = null,
    val title: String,
    val url: String,
    val thumbnailUrl: String?,
    val durationSec: Long?,
    val uploadedAt: Long?,
    val viewCount: Long?,
    val isShort: Boolean,
    /** v3: live streams are remembered so the `isLive` filter can be answered honestly. */
    @ColumnInfo(defaultValue = "0")
    val isLive: Boolean = false,
    val fetchedAt: Long,
)

/**
 * One metadata row per video that history or a collection references (plan §3.4).
 *
 * It is a cache, not an authority: deleting a video row never deletes history or collection items.
 */
@Entity(
    tableName = "videos",
    indices = [Index(value = ["channelId"]), Index(value = ["updatedAt"])],
)
data class VideoEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val channelId: String?,
    val channelName: String?,
    val channelUrl: String?,
    val channelAvatarUrl: String?,
    val thumbnailUrl: String?,
    val durationSec: Long?,
    val uploadedAt: Long?,
    val viewCount: Long?,
    val isShort: Boolean,
    val isLive: Boolean,
    val updatedAt: Long,
)

/** Playback progress for a video the user has opened at least once. */
@Entity(
    tableName = "watch_history",
    indices = [Index(value = ["lastWatchedAt"])],
)
data class WatchHistoryEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channelName: String?,
    val channelUrl: String?,
    val thumbnailUrl: String?,
    val durationMs: Long,
    val positionMs: Long,
    val lastWatchedAt: Long,
    /** v3: set at >= 90 % or when playback ends; null means not completed. */
    val completedAt: Long? = null,
)

/** A user collection. [type] points at a definition collection type; it is not a foreign key. */
@Entity(
    tableName = "collections",
    indices = [Index(value = ["parentId"]), Index(value = ["type"]), Index(value = ["position"])],
)
data class CollectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String?,
    val parentId: String?,
    val position: Int,
    val createdAt: Long,
)

/**
 * One thing in a collection. A whole video uses [itemId] equal to [videoId]. A part uses
 * `<videoId>@<startMs>`, which the code builds and the user never types.
 */
@Entity(
    tableName = "collection_items",
    primaryKeys = ["collectionId", "itemId"],
    indices = [Index(value = ["videoId"]), Index(value = ["collectionId", "position"])],
)
data class CollectionItemEntity(
    val collectionId: String,
    val itemId: String,
    val videoId: String,
    val position: Int,
    val addedAt: Long,
    /** Null for a whole video. Zero is a real start, the first chapter. */
    val startMs: Long? = null,
    val endMs: Long? = null,
    /** The part's title. Null for a whole video, whose title comes from `videos`. */
    val title: String? = null,
    val doneAt: Long? = null,
    @ColumnInfo(defaultValue = "0")
    val watchedMs: Long = 0,
)

/** A channel in a collection, which makes the collection a folder of channels. */
@Entity(
    tableName = "collection_channels",
    primaryKeys = ["collectionId", "channelId"],
    indices = [Index(value = ["channelId"])],
)
data class CollectionChannelEntity(
    val collectionId: String,
    val channelId: String,
    val url: String,
    val name: String,
    val avatarUrl: String?,
    val position: Int,
    val addedAt: Long,
)

/** A typed value attached to one collection item, whole video or part. */
@Entity(
    tableName = "item_fields",
    primaryKeys = ["collectionId", "itemId", "key"],
    indices = [Index(value = ["videoId"])],
)
data class ItemFieldEntity(
    val collectionId: String,
    val itemId: String,
    val videoId: String,
    val key: String,
    val value: String,
)

/** A stretch of a video that was really played. Overlaps are merged when a span is saved. */
@Entity(
    tableName = "watched_spans",
    primaryKeys = ["videoId", "startMs", "endMs"],
    indices = [Index(value = ["videoId"])],
)
data class WatchedSpanEntity(
    val videoId: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * How long a video was played on one day (see `WatchDay`). The channel is kept here because rows in
 * `videos` are cleaned up over time.
 */
@Entity(
    tableName = "watch_time",
    primaryKeys = ["day", "videoId"],
    indices = [Index(value = ["videoId"])],
)
data class WatchTimeEntity(
    val day: Long,
    val videoId: String,
    val channelId: String?,
    val channelName: String?,
    val channelUrl: String?,
    val playedMs: Long,
)

/** A previously typed search query. */
@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAt: Long,
)

/** Key/value settings row. AppSettings is stored as JSON under [SettingsKeys.APP_SETTINGS]. */
@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val key: String,
    val value: String,
)

/** Per-channel fetch bookkeeping, used for the refresh throttle and error reporting. */
@Entity(tableName = "feed_meta")
data class FeedMetaEntity(
    @PrimaryKey val channelId: String,
    /** Epoch millis of the last successful fetch, 0 when the channel never succeeded. */
    val lastFetchedAt: Long,
    val lastError: String?,
)

/** Projection used to prune the feed. */
data class FeedRetentionRow(
    val videoId: String,
    val uploadedAt: Long?,
    val fetchedAt: Long,
)

/** Projection used to enrich remote rows with watch state. */
data class WatchStateRow(
    val videoId: String,
    val positionMs: Long,
    val durationMs: Long,
    val completedAt: Long?,
)

object SettingsKeys {
    const val APP_SETTINGS = "app_settings"
}

/**
 * One full snapshot of the Experience Definition (schema v4). The JSON is opaque here: storage
 * never decodes it, so a schema bump in `runtime/definition` needs no Room migration.
 */
@Entity(
    tableName = "definition_versions",
    indices = [Index(value = ["createdAt"]), Index(value = ["parentId"])],
)
data class DefinitionVersionEntity(
    @PrimaryKey val id: String,
    val parentId: String?,
    val json: String,
    /** `default | manual | agent`. */
    val source: String,
    val summary: String,
    val request: String?,
    val createdAt: Long,
)

/** The single-row head pointer. [slot] is always 0; the table never has a second row. */
@Entity(tableName = "definition_head")
data class DefinitionHeadEntity(
    @PrimaryKey val slot: Int = 0,
    val versionId: String,
)

/** One workflow attempt (P5). Pruned to the newest 200 by the runtime's store. */
@Entity(
    tableName = "workflow_runs",
    indices = [Index(value = ["at"]), Index(value = ["workflowId"])],
)
data class WorkflowRunEntity(
    @PrimaryKey val id: String,
    val workflowId: String,
    val workflowName: String,
    val trigger: String,
    val outcome: String,
    val detail: String,
    val depth: Int,
    val at: Long,
)

/**
 * v6: what the recommender learned about one watched video: its related-videos list (JSON) and
 * YouTube's category and tags (JSON). It is read instead of extracting the stream again and is
 * refetched when older than the recommender's limit.
 */
@Entity(tableName = "related_cache", indices = [Index(value = ["fetchedAt"])])
data class RelatedCacheEntity(
    @PrimaryKey val videoId: String,
    val fetchedAt: Long,
    val itemsJson: String,
    val category: String? = null,
    val tagsJson: String = "[]",
    /** A short topic name from the language model ("Rust web development"), when labelled. */
    val topic: String? = null,
)

/**
 * v7: one Google Takeout import. Its videos are a starting profile for "For you", never history;
 * forgetting the import deletes the batch and everything that points at it.
 */
@Entity(tableName = "imported_batch")
data class ImportedBatchEntity(
    @PrimaryKey val id: String,
    val importedAt: Long,
    /** Non-music watch entries found in the file. */
    val watches: Int,
    val channels: Int,
    /** Distinct videos found in playlists. */
    val saved: Int,
    val searches: Int,
)

/**
 * v7: one video from an import, aggregated over every time it was watched. Its [batchId] lets a
 * whole import be forgotten (and restored) at once; it never appears in the History tab.
 */
@Entity(
    tableName = "imported_watch",
    primaryKeys = ["batchId", "videoId"],
    indices = [Index(value = ["videoId"]), Index(value = ["channelId"])],
)
data class ImportedWatchEntity(
    val batchId: String,
    val videoId: String,
    /** Empty for removed videos and for videos only found in a playlist. */
    val title: String,
    val channelId: String?,
    val channelName: String?,
    val watchedAt: Long,
    val watchCount: Int,
    /** Different months the video was watched in. */
    val monthSpread: Int,
    /** Different months its channel was watched in, from the same import. */
    val channelMonths: Int,
    val saved: Boolean,
)

/** v7: a query from the import's search history; it only contributes interest words. */
@Entity(tableName = "imported_search", primaryKeys = ["batchId", "query"])
data class ImportedSearchEntity(
    val batchId: String,
    val query: String,
    val searchedAt: Long,
)

/**
 * v6: what the user told "For you". [kind] is `video` (Not interested; [channelKey] is its channel),
 * `channel` (Don't recommend channel; [key] is the channel id) or `topic` (a removed interest).
 */
@Entity(tableName = "recommendation_feedback", primaryKeys = ["kind", "key"])
data class RecommendationFeedbackEntity(
    val kind: String,
    val key: String,
    val channelKey: String?,
    val label: String?,
    val createdAt: Long,
)
