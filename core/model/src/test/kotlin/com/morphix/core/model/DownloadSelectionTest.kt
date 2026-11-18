package com.morphix.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DownloadSelectionTest {

    private fun video(itag: Int, height: Int, codec: String = "avc1.640028", only: Boolean = false) = VideoStreamOption(
        id = "v$itag",
        url = "https://example.com/v$itag",
        delivery = Delivery.Progressive,
        mimeType = "video/mp4",
        codec = codec,
        width = height * 16 / 9,
        height = height,
        bitrate = height * 1_000,
        isVideoOnly = only,
        itag = itag,
    )

    private fun audio(itag: Int = 140) = AudioStreamOption(
        id = "a$itag",
        url = "https://example.com/a$itag",
        delivery = Delivery.Progressive,
        mimeType = "audio/mp4",
        codec = "mp4a.40.2",
        averageBitrate = 128_000,
        itag = itag,
    )

    @Test
    fun `a split 1080p pair beats a 360p muxed file`() {
        val details = StreamDetails(
            video = VideoItem("v1", "u", "t"),
            videoStreams = listOf(video(18, 360)),
            videoOnlyStreams = listOf(video(137, 1_080, only = true)),
            audioStreams = listOf(audio()),
        )

        val choice = assertNotNull(DownloadSelection.pick(details))
        assertEquals(1_080, choice.video.height)
        assertEquals(140, choice.audio?.itag)
        assertEquals("video", choice.role)
    }

    @Test
    fun `an equal-height muxed stream uses one request`() {
        val details = StreamDetails(
            video = VideoItem("v1", "u", "t"),
            videoStreams = listOf(video(22, 720)),
            videoOnlyStreams = listOf(video(136, 720, only = true)),
            audioStreams = listOf(audio()),
        )

        val choice = assertNotNull(DownloadSelection.pick(details))
        assertEquals(22, choice.video.itag)
        assertNull(choice.audio)
        assertEquals("muxed", choice.role)
    }

    @Test
    fun `a track above the height cap is never saved`() {
        val details = StreamDetails(
            video = VideoItem("v1", "u", "t"),
            videoStreams = listOf(video(18, 360)),
            videoOnlyStreams = listOf(video(313, 2_160, codec = "vp9", only = true)),
            audioStreams = listOf(audio()),
        )

        val choice = assertNotNull(DownloadSelection.pick(details))
        assertEquals(360, choice.video.height)
        assertEquals("muxed", choice.role)
    }

    @Test
    fun `a codec the device cannot decode is skipped`() {
        val details = StreamDetails(
            video = VideoItem("v1", "u", "t"),
            videoStreams = emptyList(),
            videoOnlyStreams = listOf(
                video(313, 2_160, codec = "vp9", only = true),
                video(137, 1_080, only = true),
            ),
            audioStreams = listOf(audio()),
        )
        val canPlay = { codec: String?, _: String, _: Int, _: Int, _: Boolean ->
            codec?.startsWith("vp9") != true
        }

        val choice = assertNotNull(DownloadSelection.pick(details, canPlay = canPlay))
        assertEquals(137, choice.video.itag)
    }

    @Test
    fun `nothing playable means no download`() {
        val details = StreamDetails(
            video = VideoItem("v1", "u", "t"),
            videoStreams = emptyList(),
            videoOnlyStreams = listOf(video(313, 2_160, codec = "vp9", only = true)),
            audioStreams = emptyList(),
        )
        assertNull(DownloadSelection.pick(details))
    }

    @Test
    fun `a split download needs an audio track`() {
        val details = StreamDetails(
            video = VideoItem("v1", "u", "t"),
            videoOnlyStreams = listOf(video(137, 1_080, only = true)),
        )
        assertNull(DownloadSelection.pick(details))
    }
}
