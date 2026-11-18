package com.morphix.media

import com.morphix.core.model.PlaybackFailure
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import javax.inject.Singleton

/**
 * The last few playback failures, for the player's "Copy log" button. It stays on the device:
 * no titles, no watch history, just the failure kind, the video id and the technical detail. It
 * survives a video switch but not the process.
 */
@Singleton
class PlaybackDiagnostics(private val maxEntries: Int = 40) {
    data class Entry(val atMs: Long, val videoId: String?, val failure: PlaybackFailure)

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun record(videoId: String?, failure: PlaybackFailure, atMs: Long = System.currentTimeMillis()) {
        entries.addLast(Entry(atMs, videoId, failure))
        while (entries.size > maxEntries) entries.removeFirst()
    }

    /** Newest first. */
    @Synchronized
    fun recent(limit: Int = 20): List<Entry> = entries.toList().takeLast(limit).asReversed()

    @Synchronized
    fun clear() = entries.clear()

    fun asText(): String {
        if (recent().isEmpty()) return "No playback failures recorded."
        val format = SimpleDateFormat("MMM d HH:mm:ss", Locale.US)
        return recent().joinToString("\n") { entry ->
            val time = format.format(Date(entry.atMs))
            val detail = entry.failure.technicalMessage?.take(200)
            "$time  ${entry.failure.kind}  video=${entry.videoId ?: "-"}" + (detail?.let { "  $it" } ?: "")
        }
    }
}
