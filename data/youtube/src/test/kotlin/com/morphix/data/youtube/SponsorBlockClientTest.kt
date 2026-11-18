package com.morphix.data.youtube

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class SponsorBlockClientTest {

    private val client = SponsorBlockClient(okhttp3.OkHttpClient())

    @Test
    fun `the lookup prefix is the first four hex characters of the video id hash`() {
        // Known SHA-256 prefixes, so a refactor cannot silently change the query.
        assertEquals("5f6b", client.prefix("dQw4w9WgXcQ"))
    }

    @Test
    fun `only this video's segments are kept, with times in milliseconds`() {
        val body = """
            [
              {
                "videoID": "dQw4w9WgXcQ",
                "segments": [
                  {"UUID": "u1", "segment": [10.5, 20.0], "category": "sponsor", "actionType": "skip"},
                  {"UUID": "u2", "segment": [30.0, 31.0], "category": "music_offtopic", "actionType": "mute"}
                ]
              },
              {"videoID": "other", "segments": [{"UUID": "u3", "segment": [0, 5], "category": "intro"}]}
            ]
        """.trimIndent()

        val segments = client.parse(body, "dQw4w9WgXcQ")
        assertEquals(listOf("u1", "u2"), segments.map { it.uuid })
        assertEquals(10_500, segments[0].startMs)
        assertEquals(20_000, segments[0].endMs)
        assertEquals("mute", segments[1].actionType)
    }

    @Test
    fun `an empty or unknown response is no segments`() {
        assertEquals(emptyList(), client.parse("[]", "dQw4w9WgXcQ"))
        assertEquals(emptyList(), client.parse("not json", "dQw4w9WgXcQ"))
    }
}
