package com.morphix.feature.video

import java.util.Locale

/** One description timestamp: [startSec] into the video and the text that follows it. */
data class Chapter(val startSec: Int, val label: String)

/** A line that starts with a timestamp, optionally separated from its title by a dash or colon. */
private val chapterLine = Regex("""^\s*((?:\d{1,2}:)?\d{1,2}:\d{2})\s*[-–—:.]?\s*(.+?)\s*$""")

/**
 * Reads a chapter list from a video description. Only lines that *start* with a timestamp count, so
 * prose such as "the demo at 5:00" is ignored, and a title is required. Duplicate starts are dropped
 * and the result is capped at [max].
 */
fun parseChapters(description: String, max: Int = 12): List<Chapter> = description.lineSequence()
    .mapNotNull { line ->
        val match = chapterLine.matchEntire(line) ?: return@mapNotNull null
        val seconds = parseTimestamp(match.groupValues[1]) ?: return@mapNotNull null
        val label = match.groupValues[2].trim()
        if (label.isEmpty() || label.startsWith("http", ignoreCase = true)) null else Chapter(seconds, label)
    }
    .distinctBy { it.startSec }
    .take(max)
    .toList()

/** `m:ss` or `h:mm:ss`, matching the timestamp style used in descriptions. */
fun formatTimestamp(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val rest = safe % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, rest)
    }
}

/** The chapter a position falls in, or null before the first chapter starts. */
fun chapterAt(chapters: List<Chapter>, positionMs: Long): Chapter? = chapters.lastOrNull { it.startSec * 1_000L <= positionMs }

/**
 * Where "previous chapter" goes: restart the current chapter when the position is more than
 * [restartWindowMs] into it, otherwise go back to the previous chapter (or the start).
 */
fun previousChapterTarget(chapters: List<Chapter>, positionMs: Long, restartWindowMs: Long = 3_000L): Long {
    if (chapters.isEmpty()) return 0L
    val index = chapters.indexOfLast { it.startSec * 1_000L <= positionMs }
    if (index < 0) return 0L
    val start = chapters[index].startSec * 1_000L
    return if (positionMs - start > restartWindowMs) start else chapters.getOrNull(index - 1)?.startSec?.times(1_000L) ?: 0L
}

/** `h:mm:ss`, `m:ss` or `mm:ss` to seconds; null for anything else. */
internal fun parseTimestamp(value: String): Int? {
    val parts = value.split(':').mapNotNull { it.toIntOrNull() }
    if (parts.size != value.count { it == ':' } + 1) return null
    return when (parts.size) {
        2 -> if (parts[1] < 60) parts[0] * 60 + parts[1] else null
        3 -> if (parts[1] < 60 && parts[2] < 60) parts[0] * 3600 + parts[1] * 60 + parts[2] else null
        else -> null
    }
}
