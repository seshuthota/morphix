package com.morphix.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A start of 0 is the beginning. A missing start resumes. */
class OpenAtTest {

    @Test
    fun `zero is a start and a missing start resumes`() {
        assertNull(openAt("v1", null, null, null))
        assertEquals(OpenAt(0, 60_000), openAt("v1", 0, 60_000, null))
        assertNull(openAt("v1", 0, 60_000, "v1" to 0))
        assertEquals(OpenAt(0, null), openAt("v2", 0, null, "v1" to 0))
    }

    @Test
    fun `a position already inside the part is left alone`() {
        val part = OpenAt(0, 60_000)
        assertNull(seekTarget(15_000, part))
        assertEquals(0L, seekTarget(60_000, part))
        assertEquals(0L, seekTarget(90_000, part))
        assertEquals(12_000L, seekTarget(90_000, OpenAt(12_000, null)))
    }
}
