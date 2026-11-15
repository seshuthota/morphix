package com.morphix.data.local.feed

import com.morphix.core.model.VideoItem

/** A feed row paired with the moment it was fetched, used for ordering and retention. */
data class FeedRecord(val video: VideoItem, val fetchedAt: Long)

/** Minimal projection needed by the retention policy. */
data class FeedItemKey(val videoId: String, val uploadedAt: Long?, val fetchedAt: Long)

/** Pure feed ordering, de-duplication and retention rules. */
object FeedPolicy {
    const val MAX_ITEMS = 1500
    const val MAX_AGE_MS = 45L * 24 * 60 * 60 * 1000
    const val DELETE_CHUNK_SIZE = 500

    private val RECORD_ORDER = compareByDescending<FeedRecord> {
        it.video.uploadedAt ?: Long.MIN_VALUE
    }.thenByDescending { it.fetchedAt }

    private val KEY_ORDER = compareByDescending<FeedItemKey> {
        it.uploadedAt ?: Long.MIN_VALUE
    }.thenByDescending { it.fetchedAt }

    /** Newest first (undated items last), one entry per video id. */
    fun order(records: List<FeedRecord>): List<FeedRecord> =
        records.sortedWith(RECORD_ORDER).distinctBy { it.video.id }

    fun toVideos(records: List<FeedRecord>): List<VideoItem> = order(records).map { it.video }

    /** Ids worth keeping: at most [maxItems], all fetched within [maxAgeMs]. */
    fun retainedIds(
        rows: List<FeedItemKey>,
        now: Long,
        maxItems: Int = MAX_ITEMS,
        maxAgeMs: Long = MAX_AGE_MS,
    ): Set<String> {
        val cutoff = now - maxAgeMs
        return rows.sortedWith(KEY_ORDER)
            .filter { (it.uploadedAt ?: it.fetchedAt) >= cutoff }
            .take(maxItems)
            .mapTo(HashSet()) { it.videoId }
    }

    /** Ids that fall outside the retention window and should be deleted. */
    fun staleIds(
        rows: List<FeedItemKey>,
        now: Long,
        maxItems: Int = MAX_ITEMS,
        maxAgeMs: Long = MAX_AGE_MS,
    ): List<String> {
        val retained = retainedIds(rows, now, maxItems, maxAgeMs)
        return rows.asSequence().map { it.videoId }.filterNot { it in retained }.toList()
    }
}
