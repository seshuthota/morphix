package com.morphix.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SponsorSegmentsTest {

    private val sponsor = SponsorSegment("a", 10_000, 20_000, "sponsor")
    private val intro = SponsorSegment("b", 0, 5_000, "intro")
    private val mute = SponsorSegment("c", 20_000, 25_000, "music_offtopic", actionType = "mute")

    @Test
    fun `a segment is skipped only while the position is inside it`() {
        assertEquals(sponsor, SponsorSegments.skipAt(listOf(intro, sponsor), 12_000, emptySet()))
        assertNull(SponsorSegments.skipAt(listOf(intro, sponsor), 20_000, emptySet()), "the end is exclusive")
        assertEquals(intro, SponsorSegments.skipAt(listOf(intro, sponsor), 0, emptySet()))
    }

    @Test
    fun `an already skipped segment does not pull the user forward again`() {
        assertNull(SponsorSegments.skipAt(listOf(sponsor), 15_000, setOf("a")))
    }

    @Test
    fun `mute segments are not turned into seeks`() {
        assertNull(SponsorSegments.skipAt(listOf(mute), 21_000, emptySet()))
    }

    @Test
    fun `overlapping segments pick the one that started first and land at its end`() {
        val long = SponsorSegment("long", 10_000, 30_000, "sponsor")
        val short = SponsorSegment("short", 12_000, 14_000, "selfpromo")
        val chosen = SponsorSegments.skipAt(listOf(short, long), 13_000, emptySet())
        assertEquals(long, chosen)
        assertEquals(30_000, SponsorSegments.targetFor(long))
    }
}
