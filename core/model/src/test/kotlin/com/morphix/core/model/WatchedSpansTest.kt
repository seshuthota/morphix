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
        assertNull(playedRange(0, 60_000, elapsedMs = 100, speed = 1f))
        assertEquals(0L to 2_000L, playedRange(0, 2_000, elapsedMs = 2_000, speed = 1f))
        assertEquals(0L to 4_000L, playedRange(0, 4_000, elapsedMs = 2_000, speed = 2f))
    }

    @Test
    fun `ninety percent of that part is done and a moment is not`() {
        assertFalse(partIsDone(8_999, 0, 10_000))
        assertTrue(partIsDone(9_000, 0, 10_000))
        assertFalse(partIsDone(9_000, 0, null))
    }
}
