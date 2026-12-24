package com.morphix.data.youtube

import com.morphix.core.model.ParsedLink
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class YoutubeUrlsTest {
    @Test
    fun `watch urls parse with start time`() {
        val link = YoutubeUrls.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m30s")
        assertTrue(link is ParsedLink.Video)
        link as ParsedLink.Video
        assertEquals("dQw4w9WgXcQ", link.videoId)
        assertEquals(90_000, link.startMs)
    }

    @Test
    fun `short links and shorts parse`() {
        val short = YoutubeUrls.parse("https://youtu.be/dQw4w9WgXcQ?t=42") as ParsedLink.Video
        assertEquals(42_000, short.startMs)
        val shorts = YoutubeUrls.parse("https://youtube.com/shorts/dQw4w9WgXcQ") as ParsedLink.Video
        assertTrue(shorts.isShort)
    }

    @Test
    fun `channels parse`() {
        assertTrue(YoutubeUrls.parse("https://www.youtube.com/@NewPipe") is ParsedLink.Channel)
        assertTrue(
            YoutubeUrls.parse("https://www.youtube.com/channel/UC_sF5qe6M6mHm5u7c4G7u7g")
                is ParsedLink.Channel,
        )
    }

    @Test
    fun `unrelated and malformed urls are rejected`() {
        assertNull(YoutubeUrls.parse("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YoutubeUrls.parse("not a url"))
        assertNull(YoutubeUrls.parse("https://youtu.be/short"))
    }

    @Test
    fun `channel ids come from canonical urls`() {
        assertEquals(
            "UC1234567890",
            YoutubeUrls.channelIdFromUrl("https://www.youtube.com/channel/UC1234567890/videos"),
        )
        assertEquals("@handle", YoutubeUrls.channelIdFromUrl("https://www.youtube.com/@handle"))
    }

    @Test
    fun `playlist links open the playlist and a video in one stays a video`() {
        val id = "PLBCF2DAC6FFB574DE"
        assertEquals(ParsedLink.Playlist(id), YoutubeUrls.parse("https://www.youtube.com/playlist?list=$id"))
        assertEquals(ParsedLink.Playlist(id), YoutubeUrls.parse("https://m.youtube.com/playlist?si=x&list=$id"))
        assertEquals(ParsedLink.Playlist(id), YoutubeUrls.parse("https://www.youtube.com/watch?list=$id"))
        assertTrue(YoutubeUrls.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=$id") is ParsedLink.Video)
        assertNull(YoutubeUrls.parse("https://www.youtube.com/playlist"))
        assertNull(YoutubeUrls.parse("https://example.com/playlist?list=$id"))
    }
}
