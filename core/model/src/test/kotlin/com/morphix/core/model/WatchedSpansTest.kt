package com.morphix.core.model

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class WatchedSpansTest {

    @Test
    fun `overlapping stretches join and a gap stays a gap`() {
        val joined = mergeSpan(mergeSpan(emptyList(), 0, 5_000), 4_000, 9_000)
        assertEquals(listOf(0L to 9_000L), joined)
        val gapped = mergeSpan(joined, 20_000, 22_000)
        assertEquals(listOf(0L to 9_000L, 20_000L to 22_000L), gapped)
        assertEquals(9_000L, coveredMs(gapped, 0, 10_000))
        assertEquals(2_000L, coveredMs(gapped, 19_000, 25_000))
    }

    @Test
    fun `a seek is not watched and a played stretch is`() {
        assertNull(playedRange(0, 60_000, playingMs = 100, speed = 1f))
        assertNull(playedRange(0, 60_000, playingMs = 600_000, speed = 1f))
        assertEquals(0L to 62_000L, playedRange(0, 62_000, playingMs = 2_000, speed = 1f, skippedMs = 60_000))
        assertEquals(0L to 2_000L, playedRange(0, 2_000, playingMs = 2_000, speed = 1f))
        assertEquals(0L to 4_000L, playedRange(0, 4_000, playingMs = 2_000, speed = 2f))
    }

    @Test
    fun `cutting a stretch keeps what is around it`() {
        val spans = listOf(0L to 5_000L, 8_000L to 20_000L, 30_000L to 31_000L)
        assertEquals(listOf(0L to 5_000L, 8_000L to 10_000L, 15_000L to 20_000L, 30_000L to 31_000L), cutSpan(spans, 10_000, 15_000))
        assertEquals(listOf(30_000L to 31_000L), cutSpan(spans, 0, 20_000))
        assertEquals(spans, cutSpan(spans, 5_000, 8_000))
    }

    @Test
    fun `ninety percent of that part is done and a moment is not`() {
        assertFalse(partIsDone(8_999, 0, 10_000))
        assertTrue(partIsDone(9_000, 0, 10_000))
        assertFalse(partIsDone(9_000, 0, null))
    }
}
