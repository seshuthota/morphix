package com.morphix.data.youtube

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShortFormTest {
    @Test
    fun `an upright or square video of up to three minutes is a Short`() {
        assertTrue(isShortForm(59, listOf(1080 to 1920)))
        assertTrue(isShortForm(180, listOf(0 to 0, 720 to 720)))
        assertFalse(isShortForm(181, listOf(1080 to 1920)))
        assertFalse(isShortForm(30, listOf(1920 to 1080)))
        // A live stream has no length, and some streams come without a size.
        assertFalse(isShortForm(0, listOf(1080 to 1920)))
        assertFalse(isShortForm(30, listOf(0 to 0)))
    }
}
