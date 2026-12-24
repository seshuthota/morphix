package com.morphix.core.api

import com.morphix.core.model.VideoItem
import com.morphix.core.model.WatchDay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/**
 * One stretch of a video saved on its own. [startMs] of zero is the first moment, not "missing".
 * [videoTitle] is the video's own title; the row's title is the part's.
 */
@Serializable
data class Part(
    val startMs: Long,
    val endMs: Long? = null,
    val videoTitle: String,
)

/**
 * One result row. Sealed so a renderer can match exhaustively; serializable so the agent and the
 * debug screen can see exactly what the core returned.
 *
 * A [Video] from a `collection` source carries the item's typed [Video.fields]. Video rows from other
 * sources carry an empty map. [Video.id] stays the video id. [Video.itemIdentity] is the collection
 * item: the video id for a whole video, or `<videoId>@<startMs>` for a part.
 */
@Serializable
@JsonClassDiscriminator("type")
sealed interface Row {
    @Serializable
    @SerialName("video")
    data class Video(
        val id: String,
        val url: String,
        val title: String,
        val channelId: String? = null,
        val channelName: String? = null,
        val channelUrl: String? = null,
        val channelAvatarUrl: String? = null,
        val thumbnailUrl: String? = null,
        val durationSec: Long? = null,
        val uploadedAt: Long? = null,
        val viewCount: Long? = null,
        val isShort: Boolean = false,
        val isLive: Boolean = false,
        val watchState: WatchState = WatchState.Unwatched,
        /** Furthest watched position in millis. Zero when there is no history row. */
        val positionMs: Long = 0L,
        /** Collection item fields, empty outside the `collection` source. */
        val fields: Map<String, String> = emptyMap(),
        /** Optional "Why this" line, set by the For you source. */
        val reason: String? = null,
        /** When the user last watched it, in epoch millis; set by the history source only. */
        val watchedAt: Long? = null,
        /** How long the user watched it in the query's `period`; set by the history source only. */
        val playedMs: Long? = null,
        /**
         * Collection-item identity. Blank means this row is the whole video, so [itemIdentity] is [id].
         * A part uses `<videoId>@<startMs>`. Like, queue, download and share keep using [id].
         */
        val itemId: String = "",
        /** Set when this row is a part. Whole videos leave it null. */
        val part: Part? = null,
    ) : Row {
        /** The collection item this row is. A blank [itemId] is the whole video. */
        val itemIdentity: String get() = itemId.ifEmpty { id }

        /** A moment has no end, so it stays out of "n of m watched". */
        fun countsInProgress(): Boolean = part == null || part.endMs != null
    }

    @Serializable
    @SerialName("channel")
    data class Channel(
        val id: String,
        val url: String,
        val name: String,
        val avatarUrl: String? = null,
        val subscriberCount: Long? = null,
        val description: String? = null,
        /** Epoch millis when the user subscribed, null when the channel is not followed. */
        val subscribedAt: Long? = null,
        /** The page banner; set by the `channel` source only. */
        val bannerUrl: String? = null,
        /** How long the user watched it in the query's `period`; set by the `watchedChannels` source only. */
        val playedMs: Long? = null
    ) : Row

    /** A YouTube playlist, from search or a channel page. The user's own lists are [Collection]s. */
    @Serializable
    @SerialName("playlist")
    data class Playlist(
        val id: String,
        val url: String,
        val title: String,
        val thumbnailUrl: String? = null,
        val channelName: String? = null,
        val channelUrl: String? = null,
        val videoCount: Long? = null,
    ) : Row

    @Serializable
    @SerialName("collection")
    data class Collection(
        val id: String,
        val name: String,
        /** The collection type id. Serialized as `collectionType` to leave `type` to the discriminator. */
        @SerialName("collectionType")
        val type: String? = null,
        val parentId: String? = null,
        val position: Int = 0,
        val itemCount: Int = 0,
        val completedCount: Int = 0,
        val createdAt: Long = 0L,
        /** The items that can be finished: all of [itemCount] except saved moments, which have no end. */
        val finishableCount: Int = itemCount,
        /** The channels in it, which makes it a folder. They are not in [itemCount]. */
        val channelCount: Int = 0
    ) : Row {
        /** Completed share in `[0, 1]`; zero when nothing in it can be finished. */
        val progress: Double
            get() = if (finishableCount <= 0) 0.0 else completedCount.toDouble() / finishableCount

        /** False for moments or channels only: "0 watched" would say nothing about them. */
        val hasProgress: Boolean
            get() = finishableCount > 0 || (itemCount == 0 && channelCount == 0)
    }

    /** One day of watching. Days end at 04:00 (`WatchDay`). */
    @Serializable
    @SerialName("day")
    data class Day(
        /** Days since 1970. */
        val day: Long,
        val playedMs: Long = 0L,
        /** Different videos watched on it. */
        val videoCount: Int = 0,
        /**
         * Days in a row up to this one with at least `WatchDay.COUNTS_FROM_MS` watched. Today does
         * not break it while it can still be watched on.
         */
        val streak: Int = 0
    ) : Row {
        val counts: Boolean get() = playedMs >= WatchDay.COUNTS_FROM_MS
    }
}

/** The video itself, without what the history and collections say about it. */
fun Row.Video.toVideoItem() = VideoItem(
    id = id,
    url = url,
    title = title,
    channelId = channelId,
    channelName = channelName,
    channelUrl = channelUrl,
    channelAvatarUrl = channelAvatarUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationSec,
    uploadedAt = uploadedAt,
    viewCount = viewCount,
    isShort = isShort,
    isLive = isLive
)
