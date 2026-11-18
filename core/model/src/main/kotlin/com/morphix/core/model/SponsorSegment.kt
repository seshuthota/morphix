package com.morphix.core.model

import kotlinx.serialization.Serializable

/** One community-marked part of a video, from SponsorBlock. Times are absolute milliseconds. */
@Serializable
data class SponsorSegment(val uuid: String, val startMs: Long, val endMs: Long, val category: String, val actionType: String = "skip")

/** Pure skip policy, so the player only has to seek. */
object SponsorSegments {
    /** Categories that are safe to skip silently; the user can turn the whole feature off. */
    val DefaultCategories: List<String> = listOf(
        "sponsor",
        "selfpromo",
        "interaction",
        "intro",
        "outro",
        "preview",
        "music_offtopic",
        "filler"
    )

    /**
     * The segment to skip at [positionMs], or null. A segment already in [skipped] is left alone, so
     * seeking back into a sponsor does not bounce the user forward again.
     */
    fun skipAt(segments: List<SponsorSegment>, positionMs: Long, skipped: Set<String>): SponsorSegment? = segments
        .filter {
            it.actionType == "skip" &&
                it.uuid !in skipped &&
                positionMs >= it.startMs &&
                positionMs < it.endMs
        }
        .minByOrNull { it.startMs }

    /** Where to land after skipping [segment]. */
    fun targetFor(segment: SponsorSegment): Long = segment.endMs
}
