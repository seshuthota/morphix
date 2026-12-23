package com.morphix.core.model

/** The collection a video belongs to, as far as a workflow event needs it. */
data class CollectionRef(
    val id: String,
    val type: String? = null,
)

/** The collections Morphix makes itself. */
object BuiltInCollections {
    /** The videos the user liked. It is about the video, not a playlist: autoplay does not follow it. */
    const val LIKED = "liked"
    const val LIKED_NAME = "Liked"

    /** Moments saved without a collection named. A part here does not put its video in a playlist. */
    const val MOMENTS = "moments"
    const val MOMENTS_NAME = "Moments"

    /** These hold videos and moments, never channels. */
    val VIDEOS_ONLY = setOf(LIKED, MOMENTS)

    /** The core refuses to delete these, so nothing should offer it. */
    fun isBuiltIn(id: String): Boolean = id == LIKED || id == MOMENTS
}

/** A video the user liked, with when. */
data class LikedVideo(val video: VideoItem, val likedAt: Long)

/** A channel the user follows. Persisted by data/local. */
data class Subscription(
    val channelId: String,
    val url: String,
    val name: String,
    val avatarUrl: String? = null,
    val subscribedAt: Long = System.currentTimeMillis(),
)

/** A watch-history row. */
data class HistoryEntry(
    val videoId: String,
    val title: String,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val lastWatchedAt: Long = System.currentTimeMillis(),
    /** Set when playback reached 90 % or ended (plan §3.4). */
    val completedAt: Long? = null,
    /** Liked by the user; set only where For you weighs what it says about taste. */
    val liked: Boolean = false,
) {
    /** A video is resumable when it was started, not completed, and not effectively finished. */
    val isUnfinished: Boolean
        get() = completedAt == null && positionMs > 5_000 &&
            (durationMs <= 0 || positionMs < durationMs - 30_000)
}

data class ImportResult(
    val imported: Int,
    val skipped: Int,
    val failed: Int,
    val errors: List<String> = emptyList(),
)

data class FeedRefreshResult(
    val fetchedChannels: Int,
    val failedChannels: Int,
    val itemCount: Int,
    val durationMs: Long,
)
