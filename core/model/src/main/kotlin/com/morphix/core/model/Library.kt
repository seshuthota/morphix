package com.morphix.core.model

/** The collection a video belongs to, as far as a workflow event needs it. */
data class CollectionRef(
    val id: String,
    val type: String? = null,
)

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
