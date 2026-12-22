package com.morphix.media

import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Every play without an explicit position resumes where the video was left. */
class StartPositionTest {

    @Test
    fun `no position resumes from the saved one`() = runTest {
        assertEquals(754_000L, startPosition(null) { 754_000L })
    }

    @Test
    fun `an explicit position wins, and 0 starts over`() = runTest {
        assertEquals(30_000L, startPosition(30_000L) { 754_000L })
        assertEquals(0L, startPosition(0L) { 754_000L })
    }

    @Test
    fun `a video never watched, or a failed lookup, starts at 0`() = runTest {
        assertEquals(0L, startPosition(null) { null })
        assertEquals(0L, startPosition(null) { error("database closed") })
    }

    @Test
    fun `a saved position inside a part resumes, and one outside starts at the part`() = runTest {
        assertEquals(40_000L, startPosition(0L, 60_000L) { 40_000L })
        assertEquals(0L, startPosition(0L, 60_000L) { 90_000L })
        assertEquals(15_000L, startPosition(15_000L) { 754_000L })
        // The end is exclusive: a position sitting on it is the next part, so this one starts over.
        assertEquals(0L, startPosition(0L, 60_000L) { 60_000L })
    }
}
