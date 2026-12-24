package com.morphix.feature.channel

import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CommentItem
import com.morphix.core.model.FeedEntry
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaylistContents
import com.morphix.core.model.PlaylistSummary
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun video(id: String) = VideoItem(id, "https://www.youtube.com/watch?v=$id", id)

    private fun pages(vararg ids: List<String>): PagedResult<VideoItem> = SimplePagedResult(
        ids.first().map(::video),
        if (ids.size > 1) suspend { pages(*ids.drop(1).toTypedArray()) } else null,
    )

    @Test
    fun `play all reads the whole list, once per video, in order`() {
        val viewModel = PlaylistViewModel(FakeSource { pages(listOf("a", "b"), listOf("b", "c"), listOf("d")) })
        viewModel.load("PL1")
        assertEquals(listOf("a", "b"), viewModel.uiState.value.videos.map { it.id })
        var collected = emptyList<String>()
        viewModel.collect { _, videos -> collected = videos.map { it.id } }
        assertEquals(listOf("a", "b", "c", "d"), collected)
        assertFalse(viewModel.uiState.value.hasMore)
        assertFalse(viewModel.uiState.value.isCollecting)
    }

    @Test
    fun `a page that fails still plays what was read`() {
        val viewModel = PlaylistViewModel(
            FakeSource { SimplePagedResult(listOf(video("a")), suspend { throw SourceException(SourceError.Network) }) },
        )
        viewModel.load("PL1")
        var collected = emptyList<String>()
        viewModel.collect { _, videos -> collected = videos.map { it.id } }
        assertEquals(listOf("a"), collected)
    }

    @Test
    fun `a private playlist says why, and retry loads it again`() {
        var fail = true
        val error = SourceError.ContentUnavailable("This playlist is private.")
        val viewModel = PlaylistViewModel(FakeSource { if (fail) throw SourceException(error) else pages(listOf("a")) })
        viewModel.load("PL1")
        assertEquals(error, viewModel.uiState.value.error)
        fail = false
        viewModel.retry()
        assertNull(viewModel.uiState.value.error)
        assertEquals(listOf("a"), viewModel.uiState.value.videos.map { it.id })
    }

    private class FakeSource(private val videos: () -> PagedResult<VideoItem>) : VideoSource {
        override suspend fun playlistContents(id: String) =
            PlaylistContents(PlaylistSummary(id, "https://www.youtube.com/playlist?list=$id", "A playlist"), videos())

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
