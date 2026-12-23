package com.morphix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayRateTest {
    private val sixty = RateMode(1, 1080, 2376, 60.000004f)

    @Test
    fun `the fastest mode up to 120 at the same resolution is asked for`() {
        val modes = listOf(
            sixty,
            RateMode(2, 1080, 2376, 144.00002f),
            RateMode(3, 1080, 2376, 120.00001f),
            RateMode(4, 1080, 2376, 90f),
            RateMode(5, 1440, 3168, 120f),
        )
        assertEquals(3, fastMode(sixty, modes)?.id)
        assertEquals(4, fastMode(sixty, modes.filter { it.id in listOf(1, 4, 5) })?.id)
    }

    @Test
    fun `a 60 Hz phone is left alone`() {
        assertNull(fastMode(sixty, listOf(sixty, RateMode(6, 1080, 2376, 30f))))
    }
}
