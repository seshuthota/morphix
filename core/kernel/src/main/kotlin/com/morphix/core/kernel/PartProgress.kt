package com.morphix.core.kernel

import com.morphix.core.api.AppEvent
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.WatchDay
import com.morphix.core.model.coveredMs
import com.morphix.core.model.cutSpan
import com.morphix.core.model.mergeSpan
import com.morphix.core.model.partIsDone
import com.morphix.core.model.playedRange
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SavedPart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How much continuous play is kept in memory before it is written. */
private const val SPAN_FLUSH_MS = 2_000L

/** How much watch time is kept in memory before it is written: every write refreshes open statistics. */
private const val TIME_FLUSH_MS = 10_000L

/**
 * Turns playback samples into watched stretches and watch time and, from the stretches, into part
 * progress. Watch time is the user's own time: an hour played at 2x is 30 minutes of it.
 *
 * Everything follows from what was played just now. A part changes only when playback went through
 * it, so opening lesson 5 says nothing about lessons 1 to 4, whatever was stored about them before.
 * A part finishes when playback crosses its end and it is done. One that got done in this viewing
 * without its end being crossed (the last seconds were skipped) finishes when the video is left.
 */
internal class PartProgress(
    private val history: HistoryRepository,
    private val collections: CollectionRepository,
    private val pauseHistory: suspend () -> Boolean,
    private val emit: suspend (AppEvent) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The previous sample of the video playing now. Play is always measured between two samples. */
    private class Sample(val videoId: String, val info: PlaybackInfo, val at: Long)

    private val lock = Mutex()
    private var last: Sample? = null
    private var pending: Pair<Long, Long>? = null
    private var pendingTimeMs = 0L
    private var spans = emptyList<Pair<Long, Long>>()
    private var parts = emptyList<SavedPart>()

    /** Parts that got done in this viewing and have not finished yet. */
    private val unfinished = linkedMapOf<Pair<String, String>, SavedPart>()

    /** Parts whose end was crossed since the last seek, so one pass finishes a part once. */
    private val crossed = mutableSetOf<Pair<String, String>>()

    /** A sample of the video playing now. [skips] are stretches the player itself jumped over. */
    suspend fun onSample(info: PlaybackInfo, skips: List<Pair<Long, Long>> = emptyList()) = lock.withLock {
        val id = info.videoId?.takeIf { it.isNotBlank() } ?: return@withLock
        if (pauseHistory()) return@withLock forget()
        val previous = last?.takeIf { it.videoId == id }
        if (previous == null) {
            close()
            spans = history.spans(id)
            parts = collections.partsOf(id)
        }
        last = Sample(id, info, now())
        if (previous == null) return@withLock write(id, skips)

        val played = played(previous, info, skips)
        if (played == null) {
            // A seek, or nothing moved. What was played before it stays one stretch of its own.
            if (info.positionMs != previous.info.positionMs || skips.isNotEmpty()) {
                write(id, skips)
                crossed.clear()
            }
        } else {
            pending = (pending?.first ?: played.first) to played.second
            pendingTimeMs += timeSpent(played, info.speed, skips)
        }
        if (pendingTimeMs >= TIME_FLUSH_MS || !info.isPlaying) writeTime(id)
        val ended = info.isEnded && !previous.info.isEnded
        // The end can be reported after the last position was already written.
        if (ended && pending == null && previous.info.isPlaying) pending = info.positionMs - 1 to info.positionMs
        if (ended || isDue()) write(id, emptyList(), ended)
    }

    /** The video was left. */
    suspend fun onLeft(leftVideoId: String) = lock.withLock {
        if (last?.videoId != leftVideoId) return@withLock
        if (pauseHistory()) forget() else close()
    }

    /** A part saved after its stretch was already played has that progress at once. */
    suspend fun catchUp(part: SavedPart) = lock.withLock {
        val (start, end) = part.bounds() ?: return@withLock
        val covered = coveredMs(history.spans(part.videoId), start, end)
        if (covered > 0L) {
            collections.setPartProgress(part.collectionId, part.itemId, covered, partIsDone(covered, start, end))
        }
    }

    /**
     * The user ticked a part. Unticking also forgets that its stretch was played: otherwise the next
     * second of it would tick it again.
     */
    suspend fun mark(part: SavedPart, done: Boolean) = lock.withLock {
        val bounds = part.bounds()
        if (done || bounds == null) {
            collections.setPartDone(part.collectionId, part.itemId, done)
            return@withLock
        }
        if (last?.videoId == part.videoId) write(part.videoId, emptyList())
        spans = cutSpan(history.spans(part.videoId), bounds.first, bounds.second)
            .also { history.replaceSpans(part.videoId, it) }
        collections.setPartProgress(part.collectionId, part.itemId, 0L, done = false)
        unfinished.remove(part.collectionId to part.itemId)
        last?.let { parts = collections.partsOf(it.videoId) }
    }

    private fun played(previous: Sample, info: PlaybackInfo, skips: List<Pair<Long, Long>>): Pair<Long, Long>? {
        if (!previous.info.isPlaying && !info.isPlaying) return null
        return playedRange(
            previous.info.positionMs,
            info.positionMs,
            playingMs = if (previous.info.isPlaying) now() - previous.at else 0L,
            speed = info.speed,
            skippedMs = skips.sumOf { it.second - it.first },
        )
    }

    /** How long [played] took to watch. What the player skipped by itself took no time. */
    private fun timeSpent(played: Pair<Long, Long>, speed: Float, skips: List<Pair<Long, Long>>): Long {
        val watched = played.second - played.first - skips.sumOf { it.second - it.first }
        return (watched.coerceAtLeast(0L) / (if (speed.isFinite() && speed > 0f) speed else 1f)).toLong()
    }

    private suspend fun writeTime(id: String) {
        val spent = pendingTimeMs
        pendingTimeMs = 0L
        if (spent > 0L) history.addWatchTime(id, WatchDay.of(now()), spent)
    }

    /** Enough to write, an end was crossed, or a part just got done. */
    private fun isDue(): Boolean {
        val (from, to) = pending ?: return false
        if (to - from >= SPAN_FLUSH_MS) return true
        val preview = mergeSpan(spans, from, to)
        return parts.any { part ->
            val (start, end) = part.bounds() ?: return@any false
            end in from + 1..to ||
                (part.doneAt == null && from < end && to > start && partIsDone(coveredMs(preview, start, end), start, end))
        }
    }

    private fun forget() {
        last = null
        pending = null
        pendingTimeMs = 0L
        unfinished.clear()
        crossed.clear()
        spans = emptyList()
        parts = emptyList()
    }

    private suspend fun close() {
        last?.let {
            write(it.videoId, emptyList())
            writeTime(it.videoId)
        }
        val left = unfinished.values.toList()
        forget()
        left.forEach { finish(it) }
    }

    /** Stores what was played and [skips], and updates the parts they went through. */
    private suspend fun write(id: String, skips: List<Pair<Long, Long>>, ended: Boolean = false) {
        val ranges = skips.filter { it.second > it.first } + listOfNotNull(pending)
        pending = null
        if (ranges.isEmpty()) return
        val stored = history.spans(id)
        spans = ranges.fold(stored) { all, (from, to) -> mergeSpan(all, from, to) }
        if (spans != stored) history.replaceSpans(id, spans)

        val finished = mutableListOf<SavedPart>()
        for (part in collections.partsOf(id)) {
            val (start, end) = part.bounds() ?: continue
            val touched = ranges.filter { (from, to) -> from < end && to > start }
            if (touched.isEmpty()) continue
            val covered = coveredMs(spans, start, end)
            val playedDone = partIsDone(covered, start, end)
            val done = playedDone || part.doneAt != null
            collections.setPartProgress(part.collectionId, part.itemId, covered, done)
            val key = part.collectionId to part.itemId
            if (playedDone && part.doneAt == null) unfinished[key] = part
            // The player can end a little before the length YouTube gave for the last chapter.
            if (done && touched.any { (_, to) -> to >= end || ended }) {
                unfinished.remove(key)
                if (crossed.add(key)) finished += part
            }
        }
        parts = collections.partsOf(id)
        finished.forEach { finish(it) }
    }

    private suspend fun finish(part: SavedPart) =
        emit(AppEvent.PartFinished(part.videoId, part.itemId, part.collectionId, part.collectionType))

    /** Start and end, or null for a whole video or a moment: neither is ever done as a part. */
    private fun SavedPart.bounds(): Pair<Long, Long>? {
        val start = startMs ?: return null
        val end = endMs ?: return null
        return if (end > start) start to end else null
    }
}
