package com.morphix.core.model

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class SeekPreviewsTest {
    private val previews = SeekPreviews(
        sheetUrls = listOf("a", "b"),
        columns = 5,
        rows = 5,
        frameWidth = 160,
        frameHeight = 90,
        frameCount = 30,
        frameDurationMs = 2_000
    )

    @Test
    fun `a position maps to its picture on its sheet`() {
        assertEquals(SeekPreviews.Frame("a", 0, 0), previews.frameAt(0))
        assertEquals(SeekPreviews.Frame("a", 0, 0), previews.frameAt(1_999))
        assertEquals(SeekPreviews.Frame("a", 2, 1), previews.frameAt(14_000))
        assertEquals(SeekPreviews.Frame("b", 0, 0), previews.frameAt(50_000))
    }

    @Test
    fun `positions outside the video use the first and last picture`() {
        assertEquals(SeekPreviews.Frame("a", 0, 0), previews.frameAt(-5))
        assertEquals(SeekPreviews.Frame("b", 4, 0), previews.frameAt(9_000_000))
    }

    @Test
    fun `the sharpest set that is not too large is used, and unusable ones are not`() {
        val large = previews.copy(frameWidth = 640)
        val small = previews.copy(frameWidth = 80)
        assertEquals(previews, SeekPreviews.pick(listOf(small, large, previews)))
        assertEquals(large, SeekPreviews.pick(listOf(large)))
        assertNull(SeekPreviews.pick(listOf(previews.copy(frameDurationMs = 0), previews.copy(sheetUrls = emptyList()))))
    }
}
