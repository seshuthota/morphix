package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry

/** What counts as skipping a video: leaving it early, whether by the next button, another video or closing it. */
internal object Skips {
    private const val EARLY_MS = 60_000L
    private const val WINDOW_MS = 30L * 24 * 60 * 60 * 1000

    /** Left within the first minute, or the first quarter of a video shorter than four minutes. */
    fun isSkip(positionMs: Long, durationMs: Long): Boolean = durationMs > 0 && positionMs < minOf(EARLY_MS, durationMs / 4)

    /** Other videos of [channelName] left early in the last 30 days. */
    fun others(history: List<HistoryEntry>, videoId: String, channelName: String?, now: Long): Int = history.count { entry ->
        entry.videoId != videoId && channelName != null && entry.channelName == channelName && entry.completedAt == null &&
            now - entry.lastWatchedAt < WINDOW_MS && isSkip(entry.positionMs, entry.durationMs)
    }
}
