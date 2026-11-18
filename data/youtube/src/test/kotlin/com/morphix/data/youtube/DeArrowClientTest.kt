package com.morphix.data.youtube

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeArrowClientTest {

    private val client = DeArrowClient(okhttp3.OkHttpClient())

    @Test
    fun `the most voted community title and timestamp win`() {
        val body = """
            [
              {
                "videoID": "v1",
                "titles": [
                  {"title": "Original", "original": true, "votes": 9},
                  {"title": "A better title", "original": false, "votes": 4},
                  {"title": "Most voted", "original": false, "votes": 7}
                ],
                "thumbnails": [
                  {"timestamp": 12.5, "original": false, "votes": 3},
                  {"timestamp": 40.0, "original": false, "votes": 8},
                  {"timestamp": 1.0, "original": true, "votes": 99}
                ]
              }
            ]
        """.trimIndent()

        val branding = client.parse(body, "v1")!!
        assertEquals("Most voted", branding.title)
        assertEquals("https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID=v1&time=40.0", branding.thumbnailUrl)
    }

    @Test
    fun `the lookup sends the anonymised id prefix, not the video id`() {
        val url = client.requestUrl("dQw4w9WgXcQ")
        assertTrue(url.contains("videoID=5f6b"))
        assertFalse(url.contains("dQw4w9WgXcQ"))
    }

    @Test
    fun `a video with only original submissions has no branding`() {
        val body = """[{"videoID":"v1","titles":[{"title":"Original","original":true,"votes":9}]}]"""
        assertNull(client.parse(body, "v1"))
        assertNull(client.parse("[]", "v1"))
        assertNull(client.parse("not json", "v1"))
    }
}
