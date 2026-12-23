package com.morphix.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/** What happened to a collection, carried by [AppEvent.CollectionChanged]. */
@Serializable
enum class CollectionChange {
    @SerialName("created")
    Created,

    @SerialName("renamed")
    Renamed,

    @SerialName("deleted")
    Deleted,

    @SerialName("itemAdded")
    ItemAdded,

    @SerialName("itemRemoved")
    ItemRemoved,

    @SerialName("itemMoved")
    ItemMoved,

    @SerialName("channelAdded")
    ChannelAdded,

    @SerialName("channelRemoved")
    ChannelRemoved,
}

/**
 * Facts the kernel emits at application scope. Workflows (P5) trigger on these names; the debug
 * screen shows a live tail. [at] is epoch millis and is always present so the log can be ordered.
 */
@Serializable
@JsonClassDiscriminator("type")
sealed interface AppEvent {
    val at: Long

    @Serializable
    @SerialName("playback.started")
    data class PlaybackStarted(
        val videoId: String,
        val title: String? = null,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("playback.paused")
    data class PlaybackPaused(
        val videoId: String,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("playback.progress")
    data class PlaybackProgress(
        val videoId: String,
        /** One of 25, 50, 75, 90. Never emitted twice for the same video and threshold. */
        val percent: Int,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("playback.completed")
    data class PlaybackCompleted(
        val videoId: String,
        /** The first collection (by position) containing the video, when it is in one. */
        val collectionId: String? = null,
        val collectionType: String? = null,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    /**
     * The user has watched [videoId]: at least 90 % was reached, and then it ended or they left it.
     * Once per play. Comes after [PlaybackCompleted], so what plays next is settled by then.
     */
    @Serializable
    @SerialName("video.finished")
    data class VideoFinished(
        val videoId: String,
        /** The first collection (by position) containing the video, when it is in one. */
        val collectionId: String? = null,
        val collectionType: String? = null,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    /**
     * A part was watched: 90% of that part, then its end was crossed or the video was left.
     * Once per pass, and once for each collection that holds the part.
     */
    @Serializable
    @SerialName("part.finished")
    data class PartFinished(
        val videoId: String,
        val itemId: String,
        val collectionId: String,
        val collectionType: String? = null,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("video.liked")
    data class VideoLiked(val videoId: String, override val at: Long = System.currentTimeMillis()) : AppEvent

    @Serializable
    @SerialName("video.unliked")
    data class VideoUnliked(val videoId: String, override val at: Long = System.currentTimeMillis()) : AppEvent

    @Serializable
    @SerialName("collection.changed")
    data class CollectionChanged(
        val collectionId: String,
        val change: CollectionChange,
        /** The video that was added, removed or moved; null when the collection itself changed. */
        val videoId: String? = null,
        /** The collection item. A part is `<videoId>@<startMs>`; a whole video's item id is the video id. */
        val itemId: String? = null,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("item.fieldChanged")
    data class ItemFieldChanged(
        val collectionId: String,
        val videoId: String,
        val key: String,
        val value: String,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("subscription.changed")
    data class SubscriptionChanged(
        val channelId: String,
        val subscribed: Boolean,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    /** A followed channel put out a video that was not there at the last check. */
    @Serializable
    @SerialName("channel.uploaded")
    data class ChannelUploaded(
        val videoId: String,
        val title: String,
        val channelId: String,
        val channelName: String,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    /**
     * The user left a video early (see `Skips`). [count] is how many videos of its channel they left
     * early in the last 30 days, this one included.
     */
    @Serializable
    @SerialName("video.skipped")
    data class VideoSkipped(
        val videoId: String,
        val channelId: String?,
        val channelName: String?,
        val count: Int,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    @Serializable
    @SerialName("feed.refreshed")
    data class FeedRefreshed(
        val itemCount: Int,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent

    /** The phone's screen went off while [videoId] was playing. */
    @Serializable
    @SerialName("device.screenOff")
    data class ScreenOff(val videoId: String, override val at: Long = System.currentTimeMillis()) : AppEvent

    /** The phone's screen came on while [videoId] was playing. */
    @Serializable
    @SerialName("device.screenOn")
    data class ScreenOn(val videoId: String, override val at: Long = System.currentTimeMillis()) : AppEvent

    @Serializable
    @SerialName("screen.opened")
    data class ScreenOpened(
        val screenId: String,
        override val at: Long = System.currentTimeMillis(),
    ) : AppEvent
}
