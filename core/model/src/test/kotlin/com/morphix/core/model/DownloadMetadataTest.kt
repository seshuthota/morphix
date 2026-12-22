package com.morphix.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class DownloadMetadataTest {

    private val metadata = DownloadMetadata(
        videoId = "v1",
        title = "A talk",
        channelName = "Channel",
        thumbnailUrl = "https://i.ytimg.com/vi/v1/hq.jpg",
        durationMs = 754_000,
        url = "https://rr1.googlevideo.com/videoplayback?id=v1&itag=18&sig=expiring",
        width = 640,
        height = 360,
        itag = 18,
        qualityLabel = "360p"
    )

    @Test
    fun `the cache key is the stable video id and itag, not the signed url`() {
        assertEquals("v1:18", metadata.cacheKey)
    }

    @Test
    fun `a saved video builds one playable muxed track with its metadata`() {
        val details = metadata.toStreamDetails()
        assertEquals("v1", details.video.id)
        assertEquals("A talk", details.video.title)
        assertEquals(754L, details.video.durationSec)
        val stream = details.videoStreams.single()
        assertEquals("v1:18", stream.id)
        assertEquals(metadata.url, stream.url)
        assertEquals(360, stream.height)
        assertEquals("360p", stream.qualityLabel)
        assertEquals(false, stream.isVideoOnly, "a muxed stream needs no audio merge")
    }

    @Test
    fun `chapters saved with a download are on the offline stream`() {
        val chapters = listOf(Chapter("Intro", 0), Chapter("Setup", 60_000))
        val details = metadata.copy(chapters = chapters).toStreamDetails()
        assertEquals(chapters, details.chapters)
    }

    @Test
    fun `a download saved before chapters still opens`() {
        val json = """{"videoId":"v1","title":"A talk","url":"https://example.com/v"}"""
        val decoded = Json.decodeFromString(DownloadMetadata.serializer(), json)
        assertEquals(emptyList(), decoded.chapters)
        assertEquals(emptyList(), decoded.toStreamDetails().chapters)
    }
}
