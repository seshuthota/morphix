package com.morphix.core.kernel

import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.VideoItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffTest {

    private fun video(id: String, title: String, channel: String) = VideoItem(
        id = id,
        url = "https://www.youtube.com/watch?v=$id",
        title = title,
        channelName = channel,
    )

    @Test
    fun `an exact title on the same channel opens at the position`() {
        val result = HandoffMatcher.match(
            HandoffRequest("Rust ownership explained", "RustHub", 754_000),
            listOf(
                video("r1", "Rust ownership explained", "RustHub"),
                video("r2", "Rust ownership explained (reaction)", "Someone"),
            )
        )

        assertEquals(HandoffMatcher.Result.Open("r1", 754_000), result)
    }

    @Test
    fun `an exact title that is still uploading under another channel asks`() {
        val result = HandoffMatcher.match(
            HandoffRequest("Rust ownership explained", "RustHub", 10_000),
            listOf(video("r1", "Rust ownership explained", "Reupload Channel"))
        )

        assertTrue(result is HandoffMatcher.Result.Choose)
    }

    @Test
    fun `a near match offers the results instead of guessing`() {
        val results = listOf(
            video("r1", "Rust ownership explained part 1", "RustHub"),
            video("r2", "Rust ownership", "Other"),
        )

        val result = HandoffMatcher.match(HandoffRequest("Rust ownership explained", "RustHub", 5_000), results)

        assertEquals(HandoffMatcher.Result.Choose(results), result)
    }

    @Test
    fun `nothing playing or nothing found is not a choice`() {
        assertEquals(
            HandoffMatcher.Result.Nothing,
            HandoffMatcher.match(HandoffRequest("", null, 0), listOf(video("r1", "A video", "C")))
        )
        assertEquals(
            HandoffMatcher.Result.Nothing,
            HandoffMatcher.match(HandoffRequest("A video", "C", 0), emptyList())
        )
    }

    @Test
    fun `brackets and the words every upload adds say nothing`() {
        assertEquals(
            HandoffMatcher.normalize("Blender 3D: The Donut Tutorial (Official Video) [4K]"),
            HandoffMatcher.normalize("Blender 3D The Donut Tutorial")
        )
        assertEquals(
            HandoffMatcher.Result.Open("r1", 0),
            HandoffMatcher.match(
                HandoffRequest("Blender 3D: The Donut Tutorial (Official Video) [4K]", "BlenderHub", -5),
                listOf(video("r1", "Blender 3D The Donut Tutorial", "BlenderHub"))
            )
        )
    }

    @Test
    fun `the resolver retries with the title alone and then opens it`() = runTest {
        val source = FakeVideoSource().apply {
            pagesForQuery = { query ->
                if (query == "Home lab tour") listOf(listOf(SearchResultItem.Video(video("r1", "Home lab tour", "LabHub")))) else null
            }
        }
        val resolver = HandoffResolver(source)

        val result = resolver.resolve(HandoffRequest("Home lab tour", "LabHub", 120_000))

        assertEquals(HandoffMatcher.Result.Open("r1", 120_000), result)
        assertEquals(2, source.searchCalls)
    }

    @Test
    fun `a session is the same video by id or by the title YouTube shares`() {
        assertTrue(
            HandoffMatcher.sameVideo(
                "abc12345678",
                null,
                sessionVideoId = "abc12345678",
                sessionTitle = "Something else",
            )
        )
        assertTrue(
            HandoffMatcher.sameVideo(
                "abc12345678",
                sharedTitle = "3 Body Problem Season 2 Teaser Breakdown",
                sessionVideoId = null,
                sessionTitle = "3 Body Problem Season 2 Teaser Breakdown (Official)",
            )
        )
        assertTrue(
            !HandoffMatcher.sameVideo(
                "abc12345678",
                sharedTitle = "A different video",
                sessionVideoId = null,
                sessionTitle = "3 Body Problem Season 2 Teaser Breakdown",
            )
        )
        assertTrue(
            !HandoffMatcher.sameVideo("abc12345678", null, sessionVideoId = null, sessionTitle = "A video")
        )
    }
}
