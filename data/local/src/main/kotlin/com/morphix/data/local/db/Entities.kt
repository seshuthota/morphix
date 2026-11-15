package com.morphix.data.local.db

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
    val fetchedAt: Long,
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

object SettingsKeys {
    const val APP_SETTINGS = "app_settings"
}
