package com.morphix.core.kernel

import com.morphix.core.api.FeedRule
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleSource
import com.morphix.core.api.Sources
import com.morphix.core.model.PagedResult
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.SourceError
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoSearchOptions
import com.morphix.data.youtube.VideoSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoListsTest {
    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun video(id: String, days: Int, views: Long? = 10_000, channel: String = "c-$id") = VideoItem(
        id,
        "https://youtube.com/watch?v=$id",
        "Title $id",
        channelId = channel,
        channelName = channel,
        uploadedAt = now - days * day - 1,
        viewCount = views,
    )

    /** Answers by phrase and age, and remembers what was asked. */
    private class Source(
        private val base: FakeVideoSource = FakeVideoSource(),
        private val channel: List<VideoItem> = emptyList(),
        private val answer: (String, VideoSearchOptions.Uploaded) -> List<VideoItem>,
    ) : VideoSource by base {
        val asked = mutableListOf<String>()

        private fun <T> page(all: List<T>) = object : PagedResult<T> {
            override val items = all
            override val hasMore = false
            override suspend fun nextPage() = this
        }

        override suspend fun search(query: String, filter: SearchFilter): PagedResult<SearchResultItem> = error("not used")
        override suspend fun searchVideos(query: String, options: VideoSearchOptions): PagedResult<SearchResultItem> {
            asked += "$query/${options.uploaded.id}"
            return page(answer(query, options.uploaded).map { SearchResultItem.Video(it) })
        }

        override suspend fun channelTab(url: String, tab: com.morphix.core.model.ChannelTab): PagedResult<VideoItem> = page(channel)
    }

    private suspend fun topic(source: Source, vararg params: Pair<String, String>, withinDays: Int? = null) =
        VideoLists(source).topic(params.toMap(), withinDays, now)?.map { it.id }

    @Test
    fun `searches become one list, newest day first, best match first within a day, none twice`() = runTest {
        val source = Source { text, _ ->
            if (text == "a") {
                listOf(video("both", 2), video("old", 9)) + (1..25).map { video("a$it", 12) }
            } else {
                listOf(video("big", 2, views = 90_000), video("less", 2, views = null), video("both", 2), video("new", 0))
            }
        }
        val ids = topic(source, "searches" to "a|b")!!
        assertEquals(listOf("new", "big", "both", "less", "old"), ids.take(5))
        assertEquals(ids.distinct(), ids)
        assertTrue("the end of a search is hardly about the subject", "a25" !in ids)
        assertEquals("enough found, so no longer period is asked", listOf("a/month", "b/month"), source.asked.sorted())
    }

    @Test
    fun `videos hardly anyone watched are dropped, and a longer period fills in instead`() = runTest {
        val source = Source { _, uploaded ->
            when (uploaded) {
                VideoSearchOptions.Uploaded.Week -> listOf(video("good", 3)) + (1..9).map { video("spam$it", 2, views = 11) }
                else -> (1..25).map { video("m$it", 20) }
            }
        }
        val ids = topic(source, "searches" to "home espresso", "uploaded" to "week")!!
        assertEquals("good", ids.first())
        assertTrue(ids.none { it.startsWith("spam") })
        assertEquals(listOf("home espresso/week", "home espresso/month"), source.asked)
    }

    @Test
    fun `the user's own age limit is never passed, and little watched videos are better than none`() = runTest {
        val source = Source { _, _ -> listOf(video("a", 3, views = 5), video("b", 2, views = 900), video("late", 8)) }
        assertEquals(listOf("b", "a"), topic(source, "searches" to "niche", withinDays = 7))
        assertEquals("a week is asked, nothing longer", listOf("niche/week"), source.asked)
    }

    @Test
    fun `one busy channel does not take the top, and a chosen channel needs no views`() = runTest {
        val busy = (1..5).map { video("busy$it", 0, channel = "busy") }
        val source = Source(channel = listOf(video("own", 1, views = 3))) { _, _ -> busy + (1..5).map { video("x$it", 1) } }
        val ids = topic(source, "searches" to "f1", "channels" to "UC0123456789012345678901")!!
        assertEquals(listOf("busy4", "busy5"), ids.takeLast(2))
        assertTrue("own" in ids)
        assertEquals("nothing is lost", 11, ids.size)
    }

    @Test
    fun `as a query source it leaves out what the user hid, and offline it fails`() = runTest {
        val feedback = FakeFeedbackRepository()
        feedback.notInterested("dull", null, null)
        feedback.hideChannel("hidden", null)
        fun runner(source: Source) =
            RemoteQueryRunner(source, FakeHistoryRepository(), FakeCollectionRepository(), feedbackRepository = feedback)
        val query = Query(Sources.TOPIC, mapOf("searches" to "a"))
        val source = Source { _, _ -> listOf(video("dull", 1), video("gone", 1, channel = "hidden")) + (1..12).map { video("x$it", 2) } }
        val shown = runner(source).firstPage(query) as QueryState.Data
        assertEquals((1..12).map { "x$it" }, shown.rows.map { (it as Row.Video).id })
        assertEquals(QueryState.Failed(SourceError.Network), runner(Source { _, _ -> error("offline") }).firstPage(query))
    }

    @Test
    fun `a rule for more of a subject looks further back than a feed about it`() = runTest {
        val source = Source { _, _ -> (1..15).map { video("x$it", 90) } }
        val rule = FeedRule("more", amount = RuleAmount.More, from = RuleSource(Sources.TOPIC, mapOf("searches" to "chess endgames")))
        assertEquals(15, RuleSupply(VideoLists(source)).forRules(listOf(rule), now, Long.MAX_VALUE).getValue("more").size)
        assertEquals(listOf("chess endgames/year"), source.asked)
    }

    @Test
    fun `nothing fetched is a failure, not an empty feed`() = runTest {
        assertNull(topic(Source { _, _ -> error("offline") }, "searches" to "a|b"))
        assertEquals(emptyList<String>(), topic(Source { _, _ -> emptyList() }, "searches" to "a"))
    }
}
