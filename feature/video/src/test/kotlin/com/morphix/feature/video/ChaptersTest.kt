package com.morphix.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
                Chapter(0, "Intro"),
                Chapter(83, "Setup"),
                Chapter(3723, "Deep dive"),
            ),
            parseChapters(description),
        )
    }

    @Test
    fun `drops duplicate starts and caps the list`() {
        val lines = (0..20).joinToString("\n") { "$it:00 Chapter $it" }
        val chapters = parseChapters("0:00 First\n$lines", max = 5)
        assertEquals(5, chapters.size)
        assertEquals(Chapter(0, "First"), chapters.first())
    }

    @Test
    fun `formats timestamps`() {
        assertEquals("0:00", formatTimestamp(0))
        assertEquals("1:23", formatTimestamp(83))
        assertEquals("1:02:03", formatTimestamp(3723))
    }

    @Test
    fun `finds the chapter a position is in`() {
        val chapters = listOf(Chapter(0, "Intro"), Chapter(60, "Setup"), Chapter(300, "Demo"))
        assertNull(chapterAt(chapters, -1))
        assertEquals("Intro", chapterAt(chapters, 0)?.label)
        assertEquals("Intro", chapterAt(chapters, 59_999)?.label)
        assertEquals("Setup", chapterAt(chapters, 60_000)?.label)
        assertEquals("Demo", chapterAt(chapters, 900_000)?.label)
        assertNull(chapterAt(listOf(Chapter(30, "Late start")), 29_999))
        assertNull(chapterAt(emptyList(), 10_000))
    }
}
