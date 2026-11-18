package com.morphix.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VideoCacheKeyTest {

    private fun googleUrl(id: String = "dQw4w9WgXcQ", itag: String = "137", signature: String = "abc") =
        "https://rr1---sn-abc.googlevideo.com/videoplayback?id=$id&itag=$itag&expire=1700000000&sig=$signature"

    @Test
    fun `the key is the video id and itag, not the signature`() {
        assertEquals("dQw4w9WgXcQ:137", videoCacheKey(googleUrl()))
        assertEquals(
            videoCacheKey(googleUrl(signature = "first")),
            videoCacheKey(googleUrl(signature = "second"))
        )
    }

    @Test
    fun `another itag or video is another key`() {
        assertEquals("dQw4w9WgXcQ:140", videoCacheKey(googleUrl(itag = "140")))
        assertEquals("other:137", videoCacheKey(googleUrl(id = "other")))
    }

    @Test
    fun `an explicit data spec key wins`() {
        assertEquals("custom", videoCacheKey(googleUrl(), explicitKey = "custom"))
        assertEquals("dQw4w9WgXcQ:137", videoCacheKey(googleUrl(), explicitKey = "  "))
    }

    @Test
    fun `a url without an id falls back to itself`() {
        val manifest = "https://example.test/manifest.mpd?foo=bar"
        assertEquals(manifest, videoCacheKey(manifest))
        assertEquals("https://example.test/x?id=&itag=137", videoCacheKey("https://example.test/x?id=&itag=137"))
    }
}
