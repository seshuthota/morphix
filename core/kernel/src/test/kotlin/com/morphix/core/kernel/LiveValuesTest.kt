package com.morphix.core.kernel

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.ChannelSet
import com.morphix.core.api.ChannelSpec
import com.morphix.core.api.LiveParams
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.model.HistoryEntry
import com.morphix.data.local.ImportedBatch
import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.imports.ImportedWatch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveValuesTest {

    private val now = System.currentTimeMillis()

    private fun watched(id: String, channel: String?, completedAt: Long? = now, watchedAt: Long = now) = HistoryEntry(
        videoId = id,
        title = id,
        channelName = channel,
        durationMs = 600_000,
        positionMs = 600_000,
        lastWatchedAt = watchedAt,
        completedAt = completedAt
    )

    private fun QueryState.ids() = (this as QueryState.Data).rows.map { (it as Row.Video).id }

    private fun set(set: ChannelSet, source: String, params: Map<String, String> = emptyMap()) =
        Query(source, params = params, filters = VideoFilters(channelSet = set))

    @Test
    fun `never watched leaves out watched, imported and unknown channels`() = runTest {
        val history = FakeHistoryRepository().apply { historyFlow.value = listOf(watched("x", "Channel a")) }
        val imported = FakeImportedHistoryRepository(
            ImportedHistory(
                batches = listOf(ImportedBatch("b", now, 2, 2, 1, 0)),
                watches = listOf(
                    ImportedWatch("i1", "t", "UCb", "Old name", now, 1, 1, 1, false),
                    // Only saved to a playlist: its channel is still new.
                    ImportedWatch("i2", "t", "UCc", "Channel c", now, 0, 1, 1, true)
                ),
                searches = emptyList()
            )
        )
        val source = FakeVideoSource().apply {
            trendingVideos = listOf("a", "b", "c", "d").map { testVideo(it).item } +
                testVideo("e").item.copy(channelId = null, channelName = null)
        }
        val kernel = testKernel(videoSource = source, history = history, imported = imported)
        val state = kernel.observe(set(ChannelSet.NeverWatched, Sources.TRENDING)).first { it is QueryState.Data }
        assertEquals(listOf("c", "d"), state.ids())
    }

    @Test
    fun `most watched is the ten channels with the most recent watching`() = runTest {
        val day = 24 * 60 * 60 * 1000L
        val history = FakeHistoryRepository().apply {
            historyFlow.value = (1..12).map { watched("w$it", "Channel c$it", watchedAt = now - it * day) }
        }
        val source = FakeVideoSource().apply { trendingVideos = (1..12).map { testVideo("c$it").item } }
        val kernel = testKernel(videoSource = source, history = history)
        val state = kernel.observe(set(ChannelSet.MostWatched, Sources.TRENDING)).first { it is QueryState.Data }
        assertEquals((1..10).map { "c$it" }, state.ids())
    }

    @Test
    fun `a local list with a channel set follows new watching`() = runTest {
        val history = FakeHistoryRepository()
        val local = FakeLocalQueryExecutor().apply {
            data = QueryState.Data(listOf("a", "b").map { Row.Video(id = it, url = it, title = it, channelName = "Channel $it") })
        }
        val kernel = testKernel(history = history, local = local)
        val lists = kernel.observe(set(ChannelSet.NeverWatched, Sources.FEED))
            .filterIsInstance<QueryState.Data>()
            .onEach { history.historyFlow.value = listOf(watched("x", "Channel a")) }
            .take(2)
            .toList()
        assertEquals(listOf(listOf("a", "b"), listOf("b")), lists.map { it.ids() })
    }

    @Test
    fun `related to the last finished video follows the next one finished`() = runTest {
        val history = FakeHistoryRepository()
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val kernel = testKernel(videoSource = source, history = history)
        val query = Query(Sources.RELATED, params = mapOf("videoId" to LiveParams.LAST_FINISHED_VIDEO))
        val finished = watched("done", "A", completedAt = now - 1000)
        val unfinished = watched("half", "A", completedAt = null)
        val lists = kernel.observe(query)
            .filterIsInstance<QueryState.Data>()
            .onEach {
                if (history.historyFlow.value.isEmpty()) {
                    history.historyFlow.value = listOf(unfinished, finished)
                } else {
                    source.relatedVideos = listOf(testVideo("r2").item)
                    history.historyFlow.value = listOf(watched("newer", "A"), unfinished, finished)
                }
            }
            .take(3)
            .toList()
        assertEquals("nothing finished yet is an empty list", listOf(emptyList(), listOf("r1"), listOf("r2")), lists.map { it.ids() })
    }

    @Test
    fun `a folder filter follows the channels put in it`() = runTest {
        val collections = FakeCollectionRepository().apply { create("Tech", null, null, "tech", null) }
        val source = FakeVideoSource().apply { trendingVideos = listOf("a", "b").map { testVideo(it).item } }
        val kernel = testKernel(videoSource = source, collections = collections)
        val query = Query(Sources.TRENDING, filters = VideoFilters(channelInCollection = "tech"))
        assertEquals(emptyList<String>(), kernel.observe(query).first { it is QueryState.Data }.ids())

        val b = ChannelSpec(source.trendingVideos[1].channelId!!, "https://b", "Channel b")
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddChannels("tech", listOf(b))))
        assertEquals(
            listOf("b"),
            testKernel(videoSource = source, collections = collections).observe(query).first {
                it is QueryState.Data
            }.ids()
        )
    }
}
