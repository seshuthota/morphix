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
}
