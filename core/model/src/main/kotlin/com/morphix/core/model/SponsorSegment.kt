package com.morphix.core.model

import kotlinx.serialization.Serializable

/**
 * One marked part of a video: from SponsorBlock, or [predicted] by the on-device model where
 * SponsorBlock has nothing for that category. Times are absolute milliseconds.
 */
@Serializable
data class SponsorSegment(
    val uuid: String,
    val startMs: Long,
    val endMs: Long,
    val category: String,
    val actionType: String = "skip",
    val predicted: Boolean = false
)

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

    /** The categories the on-device model can find. */
    val PredictedCategories: List<String> = listOf("sponsor", "selfpromo", "interaction")

    /** The skippable segment playing at [positionMs], skipped or not, for a manual Skip button. */
    fun at(segments: List<SponsorSegment>, positionMs: Long): SponsorSegment? = segments
        .filter { it.actionType == "skip" && positionMs >= it.startMs && positionMs < it.endMs - END_SLACK_MS }
        .minByOrNull { it.startMs }

    /**
     * SponsorBlock's segments plus the model's for the categories SponsorBlock has none of. A
     * community entry always wins.
     */
    fun merge(community: List<SponsorSegment>, predicted: List<SponsorSegment>): List<SponsorSegment> {
        val covered = community.map { it.category }.toSet()
        return (community + predicted.filter { it.category !in covered }).sortedBy { it.startMs }
    }

    /** A short label for the Skip button. */
    fun label(category: String): String = when (category) {
        "sponsor" -> "sponsor"
        "selfpromo" -> "self-promotion"
        "interaction" -> "reminder"
        "intro" -> "intro"
        "outro" -> "outro"
        "preview" -> "preview"
        "music_offtopic" -> "non-music"
        "filler" -> "filler"
        else -> "segment"
    }

    private const val END_SLACK_MS = 500L

    /**
     * The stretch a skip of [segment] from [positionMs] jumped over. Playing into a segment is noticed a
     * little late, so its start still counts. Landing in the middle of one counts only the rest.
     */
    fun skippedStretch(segment: SponsorSegment, positionMs: Long): Pair<Long, Long> {
        val playedInto = positionMs - segment.startMs <= NOTICE_SLACK_MS
        return (if (playedInto) segment.startMs else positionMs) to targetFor(segment)
    }

    /** Positions are checked twice a second, at up to 3x speed. */
    private const val NOTICE_SLACK_MS = 2_000L

    /** Where to land after skipping [segment]. */
    fun targetFor(segment: SponsorSegment): Long = segment.endMs
}
