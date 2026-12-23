package com.morphix.core.model

import kotlin.math.abs

/** How far a position may be off the wall clock and still count as playing, not a seek. */
const val PLAYED_SLOP_MS = 2_500L

/** A following part this close to the playhead needs no seek. */
const val PART_FOLLOW_MS = 2_000L

/** A part is done when this much of its own stretch was really played. */
const val PART_DONE_PERCENT = 90

/**
 * Adds [start, end) to [spans], joining any stretches that touch or overlap.
 * A seek that lands on an existing stretch does not fill the gap before it.
 */
fun mergeSpan(spans: List<Pair<Long, Long>>, start: Long, end: Long): List<Pair<Long, Long>> {
    if (end <= start) return spans
    val merged = mutableListOf<Pair<Long, Long>>()
    for ((from, to) in (spans + (start to end)).sortedBy { it.first }) {
        if (to <= from) continue
        val last = merged.lastOrNull()
        if (last == null || from > last.second) {
            merged += from to to
        } else {
            merged[merged.lastIndex] = last.first to maxOf(last.second, to)
        }
    }
    return merged
}

/** How many milliseconds of [start, end) the spans cover. */
fun coveredMs(spans: List<Pair<Long, Long>>, start: Long, end: Long): Long {
    if (end <= start) return 0L
    var total = 0L
    for ((from, to) in spans) {
        val lo = maxOf(from, start)
        val hi = minOf(to, end)
        if (hi > lo) total += hi - lo
    }
    return total
}

/** True when [covered] is at least 90% of [start, end). A moment (no end) is never done. */
fun partIsDone(covered: Long, start: Long, end: Long?): Boolean {
    if (end == null || end <= start) return false
    return covered * 100 >= (end - start) * PART_DONE_PERCENT
}

/** [spans] without [start, end). */
fun cutSpan(spans: List<Pair<Long, Long>>, start: Long, end: Long): List<Pair<Long, Long>> {
    if (end <= start) return spans
    return spans.flatMap { (from, to) ->
        listOf(from to minOf(to, start), maxOf(from, end) to to).filter { it.second > it.first }
    }
}

/**
 * The stretch really played from [fromMs] to [toMs], or null for a seek. While a video plays, the
 * position moves as far as the clock does. A jump farther than that is a seek, and so is one that is
 * much shorter: the video stood still or was moved back in between.
 * [playingMs] is how long it was playing, [speed] the playback rate, and [skippedMs] what the player
 * itself jumped over in that time.
 */
fun playedRange(fromMs: Long, toMs: Long, playingMs: Long, speed: Float, skippedMs: Long = 0L): Pair<Long, Long>? {
    if (toMs <= fromMs) return null
    val rate = if (speed.isFinite() && speed > 0f) speed else 1f
    val expected = (playingMs.coerceAtLeast(0) * rate).toLong() + skippedMs
    return if (abs(toMs - fromMs - expected) <= PLAYED_SLOP_MS) fromMs to toMs else null
}
