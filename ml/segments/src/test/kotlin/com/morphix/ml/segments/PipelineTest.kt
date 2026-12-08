package com.morphix.ml.segments

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class PipelineTest {
    @Test
    fun `bilou keeps confident spans and drops weak ones`() {
        fun row(label: Int, strength: Float = 5f) = FloatArray(5).also { it[label] = strength }
        val rows = listOf(row(0), row(1), row(2), row(3), row(0), row(4, 0.1f), row(2), row(3))
        val spans = decodeBilou(rows, threshold = 0.7)
        // B I L at 1..3 is confident; the weak U is dropped; a stray I L still forms a span.
        assertEquals(listOf(1 to 4, 6 to 8), spans.map { it.first to it.second })
    }

    @Test
    fun `characters map back to the time inside each cue`() {
        val transcript = Transcript.of(listOf(Cue(0, 1_000, "abcd"), Cue(5_000, 7_000, "efgh")))
        assertEquals("abcd efgh", transcript.text)
        assertEquals(500, transcript.timeAt(2, endBoundary = false))
        assertEquals(6_000, transcript.timeAt(7, endBoundary = false))
        assertEquals(1_000, transcript.timeAt(4, endBoundary = true))
    }

    @Test
    fun `vtt cues drop tags and the line repeated from the cue before`() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:02.500
            <c>hello</c> there

            00:00:02.500 --> 00:00:04.000
            hello there
            this video is sponsored

            01:00.000 --> 01:02.000
            by acme

            01:02.000 --> 01:04.000
            Tom&#39;s &quot;sponsor&quot; &amp; more
        """.trimIndent()
        assertEquals(
            listOf(
                Cue(1_000, 2_500, "hello there"),
                Cue(2_500, 4_000, "this video is sponsored"),
                Cue(60_000, 62_000, "by acme"),
                Cue(62_000, 64_000, "Tom's \"sponsor\" & more"),
            ),
            parseWebVtt(vtt)
        )
    }
}
