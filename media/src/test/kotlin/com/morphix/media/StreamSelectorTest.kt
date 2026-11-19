package com.morphix.media

import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.Delivery
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.StreamKind
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoQuality
import com.morphix.core.model.VideoStreamOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StreamSelectorTest {

    private fun video(height: Int, only: Boolean = true, codec: String = "avc1.4d401f", bitrate: Int = 1000) =
        VideoStreamOption(
            id = "v$height$codec",
            url = "https://example.test/v$height",
            delivery = Delivery.Progressive,
            mimeType = "video/mp4",
            codec = codec,
            width = height * 16 / 9,
            height = height,
            bitrate = bitrate,
            isVideoOnly = only,
        )

    private fun audio(bitrate: Int, mime: String = "audio/mp4", drc: Boolean = false) =
        AudioStreamOption(
            id = "a$bitrate-$mime",
            url = "https://example.test/a$bitrate",
            delivery = Delivery.Progressive,
            mimeType = mime,
            averageBitrate = bitrate,
            isDrc = drc,
        )

    private fun details(
        videoOnly: List<VideoStreamOption> = emptyList(),
        muxed: List<VideoStreamOption> = emptyList(),
        audio: List<AudioStreamOption> = emptyList(),
        kind: StreamKind = StreamKind.Video,
        hls: String? = null,
        dash: String? = null,
    ) = StreamDetails(
        video = VideoItem(id = "abc", url = "https://youtube.com/watch?v=abc", title = "t"),
        streamKind = kind,
        videoOnlyStreams = videoOnly,
        videoStreams = muxed,
        audioStreams = audio,
        hlsUrl = hls,
        dashMpdUrl = dash,
    )

    @Test
    fun `auto caps at display height and picks the highest`() {
        val selection = StreamSelector.select(
            details(
                videoOnly = listOf(video(2160), video(1080), video(720), video(480)),
                audio = listOf(audio(128_000)),
            ),
            quality = VideoQuality.Auto,
            displayHeightPx = 1080,
        )
        assertEquals(1080, selection.video?.height)
        assertTrue(selection.video!!.isVideoOnly)
        assertTrue(selection.needsAudioMerge)
    }

    @Test
    fun `explicit quality selects that height and merges best audio`() {
        val selection = StreamSelector.select(
            details(
                videoOnly = listOf(video(1080), video(720), video(480)),
                audio = listOf(audio(64_000), audio(160_000), audio(96_000, mime = "audio/webm")),
            ),
            quality = VideoQuality.P720,
            displayHeightPx = 1440,
        )
        assertEquals(720, selection.video?.height)
        assertEquals(160_000, selection.audio?.averageBitrate)
        assertTrue(selection.needsAudioMerge)
    }

    @Test
    fun `when nothing fits the cap the lowest available is used`() {
        val selection = StreamSelector.select(
            details(videoOnly = listOf(video(1080), video(1440)), audio = listOf(audio(128_000))),
            quality = VideoQuality.P360,
            displayHeightPx = 1080,
        )
        assertEquals(1080, selection.video?.height)
    }

    @Test
    fun `muxed stream is used without merging audio`() {
        val selection = StreamSelector.select(
            details(muxed = listOf(video(720, only = false)), audio = listOf(audio(128_000))),
            quality = VideoQuality.P720,
            displayHeightPx = 1080,
        )
        assertEquals(720, selection.video?.height)
        assertFalse(selection.needsAudioMerge)
        assertNull(selection.audio)
    }

    @Test
    fun `audio only ignores video tracks`() {
        val selection = StreamSelector.select(
            details(videoOnly = listOf(video(1080)), audio = listOf(audio(128_000), audio(256_000))),
            quality = VideoQuality.Auto,
            displayHeightPx = 1080,
            audioOnly = true,
        )
        assertNull(selection.video)
        assertTrue(selection.audioOnly)
        assertEquals(256_000, selection.audio?.averageBitrate)
    }

    @Test
    fun `live uses hls or dash manifest`() {
        val selection = StreamSelector.select(
            details(kind = StreamKind.Live, hls = "https://example.test/live.m3u8"),
            quality = VideoQuality.Auto,
            displayHeightPx = 1080,
        )
        assertTrue(selection.isLive)
        assertEquals("https://example.test/live.m3u8", selection.hlsUrl)
    }

    @Test
    fun `h264 is preferred at the same height`() {
        val selection = StreamSelector.select(
            details(
                videoOnly = listOf(
                    video(720, codec = "vp9", bitrate = 4000),
                    video(720, codec = "avc1.4d401f", bitrate = 2000),
                ),
                audio = listOf(audio(128_000)),
            ),
            quality = VideoQuality.P720,
            displayHeightPx = 1080,
        )
        assertEquals("avc1.4d401f", selection.video?.codec)
    }

    @Test
    fun `drc audio is avoided when a normal track exists`() {
        val selection = StreamSelector.select(
            details(
                videoOnly = listOf(video(720)),
                audio = listOf(audio(192_000, drc = true), audio(128_000)),
            ),
            quality = VideoQuality.P720,
            displayHeightPx = 1080,
        )
        assertEquals(128_000, selection.audio?.averageBitrate)
    }

    @Test
    fun `no streams yields an empty selection`() {
        val selection = StreamSelector.select(
            details(),
            quality = VideoQuality.Auto,
            displayHeightPx = 1080,
        )
        assertTrue(selection.isEmpty)
        assertNull(selection.video)
        assertNull(selection.audio)
    }

    private fun track(id: String, lang: String, kind: com.morphix.core.model.AudioTrackKind, bitrate: Int) = AudioStreamOption(
        id = "$id-$bitrate",
        url = "https://a/$id",
        delivery = Delivery.Progressive,
        mimeType = "audio/mp4",
        averageBitrate = bitrate,
        languageCode = lang,
        audioTrackId = id,
        audioTrackKind = kind
    )

    @Test
    fun `a dub with a better bitrate does not beat the preferred language`() {
        val original = track("en.4", "en", com.morphix.core.model.AudioTrackKind.Original, 128)
        val dub = track("de.3", "de", com.morphix.core.model.AudioTrackKind.Dubbed, 160)
        val streams = listOf(dub, original)
        assertEquals(listOf(original), StreamSelector.audioTrackStreams(streams, null, "en"))
        // Original preferred: the original track; a picked track wins over both.
        assertEquals(listOf(original), StreamSelector.audioTrackStreams(streams, null, null))
        assertEquals(listOf(dub), StreamSelector.audioTrackStreams(streams, "de.3", "en"))
    }

    @Test
    fun `without the preferred language the original plays, never audio description`() {
        val original = track("hi.4", "hi", com.morphix.core.model.AudioTrackKind.Original, 128)
        val described = track("hi.5", "hi", com.morphix.core.model.AudioTrackKind.Descriptive, 200)
        val englishDub = track("en.3", "en", com.morphix.core.model.AudioTrackKind.Dubbed, 96)
        assertEquals(listOf(original), StreamSelector.audioTrackStreams(listOf(described, original), null, "en"))
        assertEquals(listOf(englishDub), StreamSelector.audioTrackStreams(listOf(described, original, englishDub), null, "en"))
        val menu = StreamSelector.audioTracks(listOf(described, original, englishDub))
        assertEquals("hi.4", menu.first().id, "the original is listed first")
        assertEquals(3, menu.size)
    }
}
