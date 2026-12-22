package com.morphix.data.youtube

import com.morphix.core.model.Chapter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.schabi.newpipe.extractor.stream.StreamSegment

class ChaptersMappingTest {

    @Test
    fun `stream segments become chapters and beat the description`() {
        val intro = StreamSegment("https://youtu.be/abc?t=0", 0).apply { title = "Intro" }
        val later = StreamSegment("https://youtu.be/abc?t=90", 90).apply { title = "Later" }
        assertEquals(
            listOf(Chapter("Intro", 0), Chapter("Later", 90_000)),
            chaptersOf(listOf(later, intro), "0:00 From the description\n1:00 Also from it"),
        )
    }

    @Test
    fun `fewer than two segments falls back to description timestamps`() {
        val only = StreamSegment("https://youtu.be/abc", 12).apply { title = "Only" }
        assertEquals(
            listOf(Chapter("Intro", 0), Chapter("Setup", 83_000)),
            chaptersOf(listOf(only), "0:00 Intro\n1:23 Setup"),
        )
        assertEquals(emptyList<Chapter>(), chaptersOf(emptyList(), "no chapters here"))
    }
}
