package com.morphix.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ChaptersTest {

    @Test
    fun `parses only timestamp-led lines with a title`() {
        val description = """
            Welcome to the video.
            0:00 Intro
            1:23 - Setup
            01:02:03 Deep dive
            The demo at 5:00 is not a chapter.
            https://example.com 2:00
            9:99 not a time
        """.trimIndent()
        assertEquals(
            listOf(
                Chapter("Intro", 0),
                Chapter("Setup", 83_000),
                Chapter("Deep dive", 3_723_000),
            ),
            parseChapters(description),
        )
    }

    @Test
    fun `drops duplicate starts and keeps more than twelve`() {
        val lines = (0..20).joinToString("\n") { "$it:00 Chapter $it" }
        val capped = parseChapters("0:00 First\n$lines", max = 5)
        assertEquals(5, capped.size)
        assertEquals(Chapter("First", 0), capped.first())

        val all = parseChapters("0:00 First\n$lines")
        assertEquals(21, all.size)
        assertEquals(Chapter("Chapter 20", 20 * 60_000L), all.last())
    }

    @Test
    fun `sorts description chapters by start`() {
        val chapters = parseChapters("2:00 Later\n0:30 Earlier")
        assertEquals(listOf(Chapter("Earlier", 30_000), Chapter("Later", 120_000)), chapters)
    }

    @Test
    fun `official chapters win, and one segment falls back to the description`() {
        val official = listOf(Chapter("B", 90_000), Chapter("  ", -1), Chapter("A", 0), Chapter("A again", 0))
        val description = "0:00 Intro\n1:00 Setup"
        assertEquals(
            listOf(Chapter("A", 0), Chapter("B", 90_000)),
            resolveChapters(official, description),
        )
        assertEquals(
            listOf(Chapter("Intro", 0), Chapter("Setup", 60_000)),
            resolveChapters(listOf(Chapter("Only", 0)), description),
        )
        assertEquals(emptyList<Chapter>(), resolveChapters(emptyList(), "no timestamps here"))
        assertEquals(emptyList<Chapter>(), resolveChapters(emptyList(), "0:00 Only one"))
    }
}
