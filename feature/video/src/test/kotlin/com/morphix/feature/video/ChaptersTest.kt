package com.morphix.feature.video

import com.morphix.core.model.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChaptersTest {

    @Test
    fun `formats timestamps`() {
        assertEquals("0:00", formatTimestamp(0))
        assertEquals("1:23", formatTimestamp(83))
        assertEquals("1:02:03", formatTimestamp(3723))
    }

    @Test
    fun `finds the chapter a position is in`() {
        val chapters = listOf(Chapter("Intro", 0), Chapter("Setup", 60_000), Chapter("Demo", 300_000))
        assertNull(chapterAt(chapters, -1))
        assertEquals("Intro", chapterAt(chapters, 0)?.title)
        assertEquals("Intro", chapterAt(chapters, 59_999)?.title)
        assertEquals("Setup", chapterAt(chapters, 60_000)?.title)
        assertEquals("Demo", chapterAt(chapters, 900_000)?.title)
        assertNull(chapterAt(listOf(Chapter("Late start", 30_000)), 29_999))
        assertNull(chapterAt(emptyList(), 10_000))
    }

    @Test
    fun `previous chapter restarts late in a chapter and steps back early`() {
        val chapters = listOf(Chapter("Intro", 0), Chapter("Setup", 60_000), Chapter("Demo", 300_000))
        // More than 3 s into the current chapter: restart it.
        assertEquals(60_000L, previousChapterTarget(chapters, 65_000))
        assertEquals(300_000L, previousChapterTarget(chapters, 305_000))
        // Within 3 s: go to the previous chapter.
        assertEquals(0L, previousChapterTarget(chapters, 61_000))
        assertEquals(60_000L, previousChapterTarget(chapters, 301_000))
        // Before the first chapter, or with none, start at the beginning.
        assertEquals(0L, previousChapterTarget(chapters, 10_000))
        assertEquals(0L, previousChapterTarget(emptyList(), 10_000))
    }

    @Test
    fun `a chapter is done only from its own stretch`() {
        val chapters = listOf(Chapter("Intro", 0), Chapter("Setup", 10_000), Chapter("Demo", 20_000))
        assertEquals(setOf(0L), doneChapterStarts(chapters, listOf(0L to 9_000L), durationMs = 30_000))
        assertEquals(emptySet<Long>(), doneChapterStarts(chapters, listOf(18_000L to 19_500L), durationMs = 30_000))
        assertEquals(setOf(20_000L), doneChapterStarts(chapters, emptyList(), durationMs = 30_000, handDone = setOf(20_000L)))
        assertEquals(emptySet<Long>(), doneChapterStarts(listOf(Chapter("Only", 0)), listOf(0L to 9_000L), 10_000))
    }

    fun `the chapters block is the item under the player, and missing when there is only one`() {
        val sections = listOf(
            VideoSectionId.Player,
            VideoSectionId.Chapters,
            VideoSectionId.VideoInfo,
            VideoSectionId.Description,
        )
        assertEquals(0, chaptersListIndex(sections, chapterCount = 4, descriptionInline = true, queueSize = 0, relatedSize = 0))
        assertNull(chaptersListIndex(sections, chapterCount = 1, descriptionInline = true, queueSize = 0, relatedSize = 0))
        val afterInfo = listOf(VideoSectionId.Player, VideoSectionId.VideoInfo, VideoSectionId.Chapters)
        assertEquals(1, chaptersListIndex(afterInfo, chapterCount = 2, descriptionInline = false, queueSize = 3, relatedSize = 5))
    }
}
