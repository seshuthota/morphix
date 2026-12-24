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

    @Test
    fun `a skip counts the whole segment when played into, and only the rest when jumped into`() {
        assertEquals(10_000L to 20_000L, SponsorSegments.skippedStretch(sponsor, 10_000))
        assertEquals(10_000L to 20_000L, SponsorSegments.skippedStretch(sponsor, 11_500))
        assertEquals(19_600L to 20_000L, SponsorSegments.skippedStretch(sponsor, 19_600))
    }

    @Test
    fun `the model fills only the categories SponsorBlock has nothing for`() {
        val guessSponsor = SponsorSegment("m1", 40_000, 50_000, "sponsor", predicted = true)
        val guessPromo = SponsorSegment("m2", 60_000, 70_000, "selfpromo", predicted = true)
        assertEquals(listOf(intro, sponsor, guessPromo), SponsorSegments.merge(listOf(sponsor, intro), listOf(guessSponsor, guessPromo)))
        assertEquals(listOf(guessSponsor, guessPromo), SponsorSegments.merge(emptyList(), listOf(guessPromo, guessSponsor)))
    }

    @Test
    fun `the Skip button offers the segment playing now, but not in its last moment`() {
        assertEquals(sponsor, SponsorSegments.at(listOf(intro, sponsor), 15_000))
        assertNull(SponsorSegments.at(listOf(sponsor), 19_800))
        assertNull(SponsorSegments.at(listOf(mute), 21_000))
    }

    @Test
    fun `back-to-back segments are one jump`() {
        val next = SponsorSegment("next", 19_500, 30_000, "selfpromo")
        val far = SponsorSegment("far", 40_000, 50_000, "sponsor")
        assertEquals(listOf(sponsor, next), SponsorSegments.skipChain(listOf(far, next, sponsor), 10_100, emptySet()))
        assertEquals(listOf(sponsor), SponsorSegments.skipChain(listOf(next, sponsor), 10_100, setOf("next")))
        assertEquals(emptyList(), SponsorSegments.skipChain(listOf(sponsor), 5_000, emptySet()))
    }

    @Test
    fun `the next skip is the nearest one ahead that is still to be skipped`() {
        val later = SponsorSegment("later", 40_000, 50_000, "sponsor")
        val all = listOf(later, sponsor, mute)
        assertEquals(sponsor, SponsorSegments.nextSkip(all, 1_000, emptySet()))
        assertEquals(later, SponsorSegments.nextSkip(all, 1_000, setOf("a")))
        assertNull(SponsorSegments.nextSkip(all, 45_000, emptySet()))
    }
}
