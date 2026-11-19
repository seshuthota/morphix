package com.morphix.ml.segments

import kotlin.math.exp

/** A part of a video the model believes is a sponsor read, self-promotion or an interaction plea. */
data class PredictedSegment(val category: String, val startMs: Long, val endMs: Long, val confidence: Double)

/** Runs the network on a batch of windows; one `[sequence][3][5]` logits array per window. */
fun interface SegmentLogits {
    fun run(windows: List<Window>): List<Array<Array<FloatArray>>>
}

/** One model input: `[CLS] content [SEP]`, with each token's code-point range (empty for specials). */
class Window(val ids: LongArray, val starts: IntArray, val ends: IntArray, val startMs: Long, val endMs: Long) {
    val size: Int get() = ids.size
}

/** Fixed facts about the exported model (decoder_config.json and the README of the bundle). */
object SegmentModelSpec {
    val categories = listOf("sponsor", "selfpromo", "interaction")
    val thresholds = doubleArrayOf(0.700, 0.875, 0.825)

    /** A gap this long between two pieces of the same read is bridged (0 = never). */
    val bridgeMs = longArrayOf(30_000, 15_000, 0)
    const val BRIDGE_ANCHOR_CHARS = 40
    const val MIN_SPAN_CHARS = 12
    const val MERGE_GAP_MS = 1_500L
    const val MAX_LENGTH = 1024
    const val OVERLAP = 128
    const val LABELS = 5
}

/**
 * Transcript → windows → model → per-category BILOU spans → merged, timed segments. Pure apart
 * from [SegmentLogits], so the whole pipeline runs in unit tests against the exported model.
 */
class SegmentDetector(private val tokenizer: SegmentTokenizer, private val maxLength: Int = SegmentModelSpec.MAX_LENGTH) {

    fun windows(transcript: Transcript): List<Window> {
        if (transcript.text.isEmpty()) return emptyList()
        val capacity = maxLength - 2
        val step = capacity - SegmentModelSpec.OVERLAP
        val content = tokenizer.encodeContent(transcript.text).toList()
        val result = mutableListOf<Window>()
        var from = 0
        while (true) {
            val to = minOf(from + capacity, content.size)
            result += window(transcript, content.subList(from, to))
            if (to >= content.size) break
            from += step
        }
        return result
    }

    private fun window(transcript: Transcript, tokens: List<SegmentToken>): Window {
        val size = tokens.size + 2
        val ids = LongArray(size)
        val starts = IntArray(size)
        val ends = IntArray(size)
        ids[0] = SegmentTokenizer.CLS_ID
        tokens.forEachIndexed { i, t ->
            ids[i + 1] = t.id
            starts[i + 1] = t.startCodePoint
            ends[i + 1] = t.endCodePoint
        }
        ids[size - 1] = SegmentTokenizer.SEP_ID
        return Window(
            ids,
            starts,
            ends,
            transcript.timeAt(tokens.first().startCodePoint, endBoundary = false),
            transcript.timeAt(tokens.last().endCodePoint, endBoundary = true)
        )
    }

    /**
     * Segments for [transcript]. [order] decides which windows run first (for example the ones near
     * the playback position); [onProgress] gets everything found so far after each batch.
     */
    fun detect(
        transcript: Transcript,
        model: SegmentLogits,
        batchSize: Int = 2,
        order: (List<Window>) -> List<Window> = { it },
        onProgress: (List<PredictedSegment>) -> Unit = {}
    ): List<PredictedSegment> {
        val pieces = mutableListOf<CharSpan>()
        var found = emptyList<PredictedSegment>()
        for (batch in order(windows(transcript)).chunked(batchSize)) {
            val logits = model.run(batch)
            batch.forEachIndexed { b, window -> pieces += decodeWindow(window, logits[b]) }
            found = stitch(transcript, pieces)
            onProgress(found)
        }
        return found
    }

    internal fun decodeWindow(window: Window, logits: Array<Array<FloatArray>>): List<CharSpan> {
        val content = (0 until window.size).filter { window.ends[it] > window.starts[it] }
        if (content.isEmpty()) return emptyList()
        return SegmentModelSpec.categories.indices.flatMap { category ->
            decodeBilou(content.map { logits[it][category] }, SegmentModelSpec.thresholds[category]).mapNotNull { (from, to, confidence) ->
                val start = window.starts[content[from]]
                val end = window.ends[content[to - 1]]
                if (end - start < SegmentModelSpec.MIN_SPAN_CHARS) null else CharSpan(category, start, end, confidence)
            }
        }
    }

    internal data class CharSpan(val category: Int, val start: Int, val end: Int, val confidence: Double)

    private fun stitch(transcript: Transcript, pieces: List<CharSpan>): List<PredictedSegment> =
        SegmentModelSpec.categories.indices.flatMap { category ->
            // Overlapping or touching pieces (from overlapping windows) are one span.
            val merged = mutableListOf<CharSpan>()
            for (span in pieces.filter { it.category == category }.sortedBy { it.start }) {
                val last = merged.lastOrNull()
                if (last != null && span.start <= last.end) {
                    merged[merged.lastIndex] =
                        last.copy(end = maxOf(last.end, span.end), confidence = maxOf(last.confidence, span.confidence))
                } else {
                    merged += span
                }
            }
            val timed = merged.map { Timed(it, transcript.timeAt(it.start, false), transcript.timeAt(it.end, true)) }
            // Join pieces of one read split by a short dip in confidence.
            val bridge = maxOf(SegmentModelSpec.bridgeMs[category], SegmentModelSpec.MERGE_GAP_MS)
            val joined = mutableListOf<Timed>()
            for (piece in timed) {
                val last = joined.lastOrNull()
                val gap = piece.startMs - (last?.endMs ?: 0)
                val anchored = last != null &&
                    maxOf(last.span.end - last.span.start, piece.span.end - piece.span.start) >= SegmentModelSpec.BRIDGE_ANCHOR_CHARS
                if (last != null && (gap <= SegmentModelSpec.MERGE_GAP_MS || (gap <= bridge && anchored))) {
                    joined[joined.lastIndex] = Timed(
                        last.span.copy(end = piece.span.end, confidence = maxOf(last.span.confidence, piece.span.confidence)),
                        last.startMs,
                        piece.endMs
                    )
                } else {
                    joined += piece
                }
            }
            joined.filter { it.endMs > it.startMs }.map {
                PredictedSegment(SegmentModelSpec.categories[category], it.startMs, it.endMs, it.span.confidence)
            }
        }.sortedBy { it.startMs }

    private class Timed(val span: CharSpan, val startMs: Long, val endMs: Long)
}

/**
 * Greedy BILOU assembly over one category's per-token logits: `(startToken, endTokenExclusive,
 * meanProbability)` for every span whose mean tag probability reaches [threshold].
 */
internal fun decodeBilou(rows: List<FloatArray>, threshold: Double): List<Triple<Int, Int, Double>> {
    val spans = mutableListOf<Triple<Int, Int, Double>>()
    var start = -1
    var sum = 0.0
    var count = 0
    fun close(end: Int) {
        if (start >= 0 && count > 0) {
            val confidence = sum / count
            if (confidence >= threshold) spans += Triple(start, end, confidence)
        }
        start = -1
        sum = 0.0
        count = 0
    }
    rows.forEachIndexed { token, row ->
        var best = 0
        for (l in 1 until row.size) if (row[l] > row[best]) best = l
        var total = 0.0
        for (value in row) total += exp((value - row[best]).toDouble())
        val probability = 1.0 / total
        when (best) {
            O -> close(token)

            B, U -> {
                close(token)
                start = token
                sum = probability
                count = 1
                if (best == U) close(token + 1)
            }

            else -> {
                if (start < 0) start = token
                sum += probability
                count++
                if (best == L) close(token + 1)
            }
        }
    }
    close(rows.size)
    return spans
}

private const val O = 0
private const val B = 1
private const val U = 4
private const val L = 3
