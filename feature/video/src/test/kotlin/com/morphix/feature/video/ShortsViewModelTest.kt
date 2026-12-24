package com.morphix.feature.video

import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.CommentItem
import com.morphix.core.model.FeedEntry
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaylistContents
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.SimplePagedResult
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.data.youtube.VideoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShortsViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val channel = "https://www.youtube.com/channel/UC1"

    private fun video(id: String) = VideoItem(id, "https://www.youtube.com/watch?v=$id", id)

    private fun pages(vararg ids: List<String>): PagedResult<VideoItem> = SimplePagedResult(
        ids.first().map(::video),
        if (ids.size > 1) suspend { pages(*ids.drop(1).toTypedArray()) } else null,
    )

    @Test
    fun `near the end the channel's other Shorts follow, each once`() {
        val source = FakeSource { pages(listOf("b", "d"), listOf("d", "e")) }
        val feed = ShortsViewModel(source)
        feed.open(listOf("a", "b", "c", "x"))
        feed.showing(0, channel)
        assertEquals(0, source.asked)
        feed.showing(2, channel)
        assertEquals(listOf("a", "b", "c", "x", "d"), feed.ids.value)
        feed.showing(4, channel)
        assertEquals(listOf("a", "b", "c", "x", "d", "e"), feed.ids.value)
        // The channel has no more: it is not asked again.
        feed.showing(5, channel)
        assertEquals(1, source.asked)
    }

    @Test
    fun `a page of Shorts already listed is read past`() {
        val feed = ShortsViewModel(FakeSource { pages(listOf("a"), listOf("a", "b")) })
        feed.open(listOf("a"))
        feed.showing(0, channel)
        assertEquals(listOf("a", "b"), feed.ids.value)
    }

    @Test
    fun `a failure keeps the list and the next swipe asks again`() {
        var fail = true
        val feed = ShortsViewModel(FakeSource { if (fail) throw SourceException(SourceError.Network) else pages(listOf("b")) })
        feed.open(listOf("a"))
        feed.showing(0, channel)
        assertEquals(listOf("a"), feed.ids.value)
        fail = false
        feed.showing(0, channel)
        assertEquals(listOf("a", "b"), feed.ids.value)
    }

    @Test
    fun `coming back to the page keeps what was added`() {
        val feed = ShortsViewModel(FakeSource { pages(listOf("b")) })
        feed.open(listOf("a"))
        feed.showing(0, channel)
        feed.open(listOf("a"))
        assertEquals(listOf("a", "b"), feed.ids.value)
    }

    private class FakeSource(private val shorts: () -> PagedResult<VideoItem>) : VideoSource {
        var asked = 0

        override suspend fun channelTab(url: String, tab: ChannelTab): PagedResult<VideoItem> {
            check(tab == ChannelTab.Shorts)
            asked++
            return shorts()
        }

        override suspend fun playlistContents(id: String): PlaylistContents = error("unused")
        override suspend fun search(query: String, filter: SearchFilter): PagedResult<SearchResultItem> = error("unused")
        override suspend fun suggestions(query: String): List<String> = error("unused")
        override suspend fun streamDetails(videoId: String, startPositionMs: Long): StreamDetails = error("unused")
        override suspend fun channel(url: String): ChannelSummary = error("unused")
        override suspend fun channelVideos(url: String): PagedResult<VideoItem> = error("unused")
        override suspend fun comments(videoId: String): PagedResult<CommentItem> = error("unused")
        override suspend fun replies(videoId: String, commentId: String): PagedResult<CommentItem> = error("unused")
        override suspend fun channelFeed(channelId: String, channelName: String): List<FeedEntry> = error("unused")
        override fun parseLink(url: String): ParsedLink? = null
    }
}
