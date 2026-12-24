package com.morphix.media

import androidx.media3.exoplayer.dash.DashWrappingSegmentIndex
import androidx.media3.extractor.ChunkIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreamPrefetcherTest {
    /** Ten segments of five seconds. */
    private val index = DashWrappingSegmentIndex(
        ChunkIndex(
            IntArray(10) { 100 },
            LongArray(10) { it * 100L },
            LongArray(10) { 5_000_000L },
            LongArray(10) { it * 5_000_000L },
        ),
        0L,
    )

    private fun segments(fromMs: Long, lengthMs: Long) =
        StreamPrefetcher.segmentsFor(index, 50_000_000L, fromMs * 1_000, lengthMs * 1_000).toList()

    @Test
    fun `the segments that hold the landing spot and the seconds after it`() {
        assertEquals(listOf(0L, 1L), segments(0, 6_000))
        assertEquals(listOf(2L, 3L), segments(12_000, 6_000))
        assertEquals(listOf(4L), segments(20_000, 4_000))
    }

    @Test
    fun `the end of the video is the last segment`() {
        assertEquals(listOf(9L), segments(48_000, 6_000))
        assertTrue(StreamPrefetcher.segmentsFor(index, 50_000_000L, 90_000_000, 1).toList() == listOf(9L))
    }
}
