package com.morphix.media

import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CommentItem
import com.morphix.core.model.Delivery
import com.morphix.core.model.DownloadMetadata
import com.morphix.core.model.FeedEntry
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoStreamOption
import com.morphix.data.youtube.VideoSource
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DownloadStreamResolverTest {

    private class FakeVideoSource(var details: StreamDetails) : VideoSource {
        var detailCalls = 0

        override suspend fun streamDetails(videoId: String, startPositionMs: Long): StreamDetails {
            detailCalls++
            return details
        }

        override suspend fun search(query: String, filter: SearchFilter): PagedResult<SearchResultItem> = error("unused")

        override suspend fun suggestions(query: String): List<String> = emptyList()
        override suspend fun channel(url: String): ChannelSummary = error("unused")
        override suspend fun channelVideos(url: String): PagedResult<VideoItem> = error("unused")
        override suspend fun comments(videoId: String): PagedResult<CommentItem> = error("unused")
        override suspend fun replies(videoId: String, commentId: String): PagedResult<CommentItem> = error("unused")
        override suspend fun channelFeed(channelId: String, channelName: String): List<FeedEntry> = emptyList()
        override fun parseLink(url: String): ParsedLink? = null
    }

    private fun details(url: String, itag: Int = 137, videoOnly: Boolean = true) = StreamDetails(
        video = VideoItem("v1", "https://youtube.com/watch?v=v1", "A video"),
        videoOnlyStreams = if (videoOnly) {
            listOf(
                VideoStreamOption(
                    id = "v$itag",
                    url = url,
                    delivery = Delivery.Progressive,
                    mimeType = "video/mp4",
                    width = 1_920,
                    height = 1_080,
                    isVideoOnly = true,
                    itag = itag
                )
            )
        } else {
            emptyList()
        },
        videoStreams = if (videoOnly) {
            emptyList()
        } else {
            listOf(
                VideoStreamOption(
                    id = "v$itag",
                    url = url,
                    delivery = Delivery.Progressive,
                    mimeType = "video/mp4",
                    width = 640,
                    height = 360,
                    itag = itag
                )
            )
        },
        audioStreams = listOf(
            AudioStreamOption(
                id = "a140",
                url = "https://example.com/audio-old",
                delivery = Delivery.Progressive,
                mimeType = "audio/mp4",
                averageBitrate = 128_000,
                itag = 140
            )
        )
    )

    private fun metadata(role: String = "video", itag: Int = 137) = DownloadMetadata(
        videoId = "v1",
        title = "A video",
        url = "https://example.com/expired",
        itag = itag,
        role = role
    )

    @Test
    fun `a track resolves to the current url for its itag`() = runTest {
        val source = FakeVideoSource(details("https://example.com/fresh"))
        val resolver = DownloadStreamResolver(source, StreamLinks({ null }, { false }, { 0L }))

        val track = resolver.track(metadata())
        assertEquals("https://example.com/fresh", track?.url)
        assertEquals(137, track?.itag)
        assertNull(resolver.track(metadata(itag = 999)), "a track that is gone cannot be resumed")
    }

    @Test
    fun `a second attempt starts from a new extraction`() = runTest {
        val source = FakeVideoSource(details("https://example.com/old"))
        val first = DownloadStreamResolver(source, StreamLinks({ null }, { false }, { 0L }))
        assertEquals("https://example.com/old", first.track(metadata())?.url)
        assertEquals(1, source.detailCalls)

        source.details = details("https://example.com/new")
        val second = DownloadStreamResolver(source, StreamLinks({ null }, { false }, { 0L }))
        assertEquals("https://example.com/new", second.track(metadata())?.url)
        assertEquals(2, source.detailCalls)
    }

    @Test
    fun `the two halves of a split download share one extraction`() = runTest {
        val source = FakeVideoSource(details("https://example.com/fresh"))
        val resolver = DownloadStreamResolver(source, StreamLinks({ null }, { false }, { 0L }))

        resolver.track(metadata())
        resolver.track(metadata(role = "audio", itag = 140))
        assertEquals(1, source.detailCalls)
    }

    @Test
    fun `a muxed track is found in the progressive video list`() = runTest {
        val source = FakeVideoSource(details("https://example.com/muxed", videoOnly = false))
        val resolver = DownloadStreamResolver(source, StreamLinks({ null }, { false }, { 0L }))
        assertEquals("https://example.com/muxed", resolver.track(metadata(itag = 137))?.url)
    }
}
