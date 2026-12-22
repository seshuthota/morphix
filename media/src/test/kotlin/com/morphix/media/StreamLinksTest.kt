package com.morphix.media

import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.Delivery
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoStreamOption
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StreamLinksTest {
    private var extractions = 0
    private var now = 0L

    /** Extraction [n] of a video: the same tracks, other links. */
    private fun details(n: Int, length: Int = 1000) = StreamDetails(
        video = VideoItem("v", "https://youtube.com/watch?v=v", "A video"),
        videoOnlyStreams = listOf(
            VideoStreamOption("v137", video(n, length), Delivery.Progressive, "video/mp4", isVideoOnly = true, itag = 137)
        ),
        audioStreams = listOf(AudioStreamOption("a140", audio(n), Delivery.Progressive, "audio/mp4", itag = 140))
    )

    private fun video(n: Int, length: Int = 1000) = "https://x.googlevideo.com/videoplayback?s=$n&itag=137&clen=$length"
    private fun audio(n: Int) = "https://x.googlevideo.com/videoplayback?s=$n&itag=140&clen=50"

    private fun links(length: Int = 1000, refused: (String) -> Boolean = { false }) =
        StreamLinks({ details(++extractions, length) }, { refused(it) }, { now }).apply { remember(details(0)) }

    @Test
    fun `a refused link gives way to the same track of a new extraction`() = runTest {
        val links = links()
        assertEquals(video(1), links.replace(video(0)))
        assertEquals(video(1), links.current(video(0)))
        assertEquals(audio(1), links.current(audio(0)))
    }

    @Test
    fun `video and audio refused together cost one extraction`() = runTest {
        val links = links()
        val found = listOf(async { links.replace(video(0)) }, async { links.replace(audio(0)) }).awaitAll()
        assertEquals(listOf(video(1), audio(1)), found)
        assertEquals(1, extractions)
    }

    @Test
    fun `another encoding of the track is not used`() = runTest {
        assertNull(links(length = 2000).replace(video(0)))
    }

    @Test
    fun `an unknown link is left alone`() = runTest {
        assertNull(links().replace("https://example.com/video"))
        assertEquals(0, extractions)
    }

    @Test
    fun `replaying remembered details does not bring a refused link back`() = runTest {
        val links = links()
        links.replace(video(0))
        links.remember(details(0))
        assertEquals(video(1), links.current(video(0)))
    }

    @Test
    fun `tries for one video are limited for a while`() = runTest {
        val links = links()
        var link: String? = video(0)
        repeat(StreamLinks.MAX_REFRESHES) { link = links.replace(link!!) }
        assertNull(links.replace(link!!))
        assertEquals(StreamLinks.MAX_REFRESHES, extractions)
        now += 11 * 60 * 1000L
        assertEquals(video(9), links.replace(link!!))
    }

    @Test
    fun `the check goes on until a link works`() = runTest {
        val links = links(refused = { it == video(0) || it == video(1) })
        links.verify(video(0))
        assertEquals(video(2), links.current(video(0)))
        links.verify(video(0))
        assertEquals(2, extractions)
    }
}
