package com.morphix.core.kernel

import com.morphix.core.api.AppEvent
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.coveredMs
import com.morphix.core.model.mergeSpan
import com.morphix.core.model.partIsDone
import com.morphix.core.model.playedRange
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SavedPart

/** How much continuous play is kept in memory before it is written. */
private const val SPAN_FLUSH_MS = 2_000L

/**
 * Turns playback samples into watched stretches and, from those, into part progress.
 * A sample may skip seconds. A jump farther than the wall clock allows is a seek and fills nothing.
 * Sponsor skips are passed in and count as watched, because the player jumped them.
 */
internal class PartProgress(
    private val history: HistoryRepository,
    private val collections: CollectionRepository,
    private val pauseHistory: suspend () -> Boolean,
    private val emit: suspend (AppEvent) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var videoId: String? = null
    private var position = 0L
    private var at = 0L
    private var pendingStart: Long? = null
    private var pendingEnd = 0L
    private var anchorSet = false
    private val fired = mutableSetOf<String>()
    private var nextEnd = Long.MAX_VALUE
    private var cachedSpans = emptyList<Pair<Long, Long>>()
    private var cachedParts = emptyList<SavedPart>()

    /** A sample of the video playing now. The first sample of a video only sets the anchor. */
    suspend fun onSample(info: PlaybackInfo, skips: List<Pair<Long, Long>> = emptyList()) {
        val id = info.videoId?.takeIf { it.isNotBlank() } ?: return
        if (pauseHistory()) return
        if (videoId != id) {
            videoId?.let { close(it) }
            videoId = id
            position = info.positionMs
            at = now()
            anchorSet = true
            pendingStart = null
            fired.clear()
            load(id, info.positionMs)
            if (skips.isNotEmpty()) merge(id, skips, info.positionMs, leaving = false)
            return
        }
        if (!anchorSet) {
            position = info.positionMs
            at = now()
            anchorSet = true
            return
        }
        val clock = now()
        val elapsed = clock - at
        val from = position
        val range = if (info.isBuffering) null else playedRange(from, info.positionMs, elapsed, info.speed)
        // A seek is not play. Write the stretch before it and leave the gap empty, and a
        // playhead back inside a part starts that part's finished pass again.
        if (range == null) {
            position = info.positionMs
            at = clock
            if (info.positionMs != from || skips.isNotEmpty()) flush(id, skips, info.positionMs, leaving = false)
            return
        }
        if (pendingStart == null) pendingStart = range.first
        pendingEnd = range.second
        position = info.positionMs
        at = clock
        val due = pendingEnd - pendingStart!! >= SPAN_FLUSH_MS ||
            skips.isNotEmpty() ||
            info.positionMs >= nextEnd ||
            pendingCompletesPart()
        if (due) flush(id, skips, info.positionMs, leaving = false)
    }

    /** The video was left. Done parts that have not fired yet fire now. */
    suspend fun onLeft(leftVideoId: String) {
        if (pauseHistory()) return
        if (videoId == leftVideoId) close(leftVideoId)
    }

    private suspend fun close(id: String) {
        flush(id, emptyList(), position, leaving = true)
        videoId = null
        anchorSet = false
        pendingStart = null
        fired.clear()
        nextEnd = Long.MAX_VALUE
        cachedSpans = emptyList()
        cachedParts = emptyList()
    }

    private suspend fun load(id: String, positionMs: Long) {
        cachedSpans = history.spans(id)
        cachedParts = collections.partsOf(id)
        nextEnd = cachedParts.mapNotNull { it.endMs }.filter { it > positionMs }.minOrNull() ?: Long.MAX_VALUE
    }

    /** The stretch not yet written can finish a part; the rows alone would still say no. */
    private fun pendingCompletesPart(): Boolean {
        val start = pendingStart ?: return false
        val preview = mergeSpan(cachedSpans, start, pendingEnd)
        return cachedParts.any { part ->
            val end = part.endMs ?: return@any false
            val partStart = part.startMs ?: return@any false
            part.doneAt == null && partIsDone(coveredMs(preview, partStart, end), partStart, end)
        }
    }

    private suspend fun flush(id: String, skips: List<Pair<Long, Long>>, positionMs: Long, leaving: Boolean) {
        val ranges = skips.toMutableList()
        pendingStart?.let { ranges += it to pendingEnd }
        pendingStart = null
        if (ranges.isNotEmpty()) merge(id, ranges, positionMs, leaving) else refresh(id, positionMs, leaving)
    }

    private suspend fun merge(id: String, ranges: List<Pair<Long, Long>>, positionMs: Long, leaving: Boolean) {
        var spans = history.spans(id)
        for ((start, end) in ranges) spans = mergeSpan(spans, start, end)
        history.replaceSpans(id, spans)
        refresh(id, positionMs, leaving, spans)
    }

    private suspend fun refresh(
        id: String,
        positionMs: Long,
        leaving: Boolean,
        known: List<Pair<Long, Long>>? = null,
    ) {
        val spans = known ?: history.spans(id)
        cachedSpans = spans
        val parts = collections.partsOf(id)
        for (part in parts) {
            val end = part.endMs ?: continue
            val start = part.startMs ?: continue
            val covered = coveredMs(spans, start, end)
            val playedDone = partIsDone(covered, start, end)
            val done = playedDone || part.doneAt != null
            if (covered > 0L || playedDone) {
                collections.setPartProgress(part.collectionId, part.itemId, covered, done)
            }
            val key = "${part.collectionId}/${part.itemId}"
            if (positionMs < end && !leaving) fired.remove(key)
            if (done && (positionMs >= end || leaving) && fired.add(key)) {
                emit(AppEvent.PartFinished(part.videoId, part.itemId, part.collectionId, part.collectionType))
            }
        }
        cachedParts = collections.partsOf(id)
        nextEnd = cachedParts.mapNotNull { it.endMs }.filter { it > positionMs }.minOrNull() ?: Long.MAX_VALUE
    }

    /** A part saved after its stretch was already played is done immediately. */
    suspend fun catchUp(part: SavedPart) {
        val end = part.endMs ?: return
        val start = part.startMs ?: return
        val covered = coveredMs(history.spans(part.videoId), start, end)
        if (partIsDone(covered, start, end)) {
            collections.setPartProgress(part.collectionId, part.itemId, covered, done = true)
        }
    }
}
