package com.morphix.core.model

/** A line that starts with a timestamp, optionally separated from its title by a dash or colon. */
private val chapterLine = Regex("""^\s*((?:\d{1,2}:)?\d{1,2}:\d{2})\s*[-–—:.]?\s*(.+?)\s*$""")

/**
 * Reads chapter lines from a video description. Only lines that *start* with a timestamp count, so
 * prose such as "the demo at 5:00" is ignored, and a title is required. Duplicate starts are dropped.
 * [max] limits how many are returned; the description's chips pass 12, and a full list does not.
 */
fun parseChapters(description: String, max: Int = Int.MAX_VALUE): List<Chapter> = description.lineSequence()
    .mapNotNull { line ->
        val match = chapterLine.matchEntire(line) ?: return@mapNotNull null
        val seconds = parseTimestamp(match.groupValues[1]) ?: return@mapNotNull null
        val title = match.groupValues[2].trim()
        if (title.isEmpty() || title.startsWith("http", ignoreCase = true)) {
            null
        } else {
            Chapter(title, seconds * 1_000L)
        }
    }
    .distinctBy { it.startMs }
    .sortedBy { it.startMs }
    .take(max)
    .toList()

/**
 * YouTube's own chapters when there are at least two; otherwise the timestamps written in the
 * description. One timestamp, or none, is not a chapter list.
 */
fun resolveChapters(segments: List<Chapter>, description: String): List<Chapter> {
    val official = segments
        .filter { it.title.isNotBlank() && it.startMs >= 0 }
        .sortedBy { it.startMs }
        .distinctBy { it.startMs }
    if (official.size >= 2) return official
    val parsed = parseChapters(description)
    return if (parsed.size >= 2) parsed else emptyList()
}

/** `h:mm:ss`, `m:ss` or `mm:ss` to seconds; null for anything else. */
fun parseTimestamp(value: String): Int? {
    val parts = value.split(':').mapNotNull { it.toIntOrNull() }
    if (parts.size != value.count { it == ':' } + 1) return null
    return when (parts.size) {
        2 -> if (parts[1] < 60) parts[0] * 60 + parts[1] else null
        3 -> if (parts[1] < 60 && parts[2] < 60) parts[0] * 3600 + parts[1] * 60 + parts[2] else null
        else -> null
    }
}
