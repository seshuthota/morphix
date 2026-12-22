package com.morphix.core.kernel

import com.morphix.core.api.FeedRule
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleMatch
import com.morphix.core.api.RuleSource
import com.morphix.core.api.Sources
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedRulesTest {

    private val now = System.currentTimeMillis()

    private val history = FakeHistoryRepository().apply {
        historyFlow.value =
            listOf(HistoryEntry("seed", "Seed", durationMs = 1000, positionMs = 1000, lastWatchedAt = now, completedAt = now))
    }

    private fun video(id: String, title: String, durationSec: Long? = 600): VideoItem =
        testVideo(id, durationSec = durationSec, uploadedAt = now - 60_000).item.copy(title = title)

    private suspend fun list(source: FakeVideoSource, vararg rules: FeedRule): QueryState.Data =
        testKernel(videoSource = source, history = history)
            .observe(Query(Sources.RECOMMENDED, limit = 50, rules = rules.toList()))
            .first { it is QueryState.Data } as QueryState.Data

    private fun QueryState.Data.titles() = rows.map { (it as Row.Video).title }

    private fun FakeVideoSource.offer(videos: List<VideoItem>) = apply { relatedVideos = videos }

    /** Every run of [size] titles. */
    private fun List<String>.stretches(size: Int) = windowed(size)

    @Test
    fun `less keeps a subject to one in ten without hiding it`() = runTest {
        val source = FakeVideoSource().offer(
            (1..20).map {
                video("n$it", "Seed news $it")
            } + (1..30).map { video("o$it", "Seed cooking $it") }
        )
        val rule = FeedRule("less_news", RuleMatch(about = listOf("news", "politics")), amount = RuleAmount.Less)
        val state = list(source, rule)
        assertTrue("still there: ${state.titles()}", state.titles().any { "news" in it })
        assertTrue(state.titles().stretches(10).all { part -> part.count { "news" in it } <= 1 })
        val report = state.rules.single()
        assertTrue("$report", report.after < report.before && report.after <= 2)
    }

    /** The list first shown and after each of four pulls, by one running app. */
    private suspend fun pulls(source: FakeVideoSource, rule: FeedRule): List<List<String>> {
        val kernel = testKernel(videoSource = source, history = history)
        return (0..4).map {
            val states = kernel.observe(Query(Sources.RECOMMENDED, limit = 50, rules = listOf(rule)))
            (states.first { it is QueryState.Data && !it.saved } as QueryState.Data).titles()
        }
    }

    @Test
    fun `less holds across what was just shown on every pull`() = runTest {
        // Few videos, so what was just shown starts within the first ten.
        val videos = (1..9).map { video("n$it", "Seed news $it") } + (1..14).map { video("o$it", "Seed cooking $it") }
        val lists = pulls(FakeVideoSource().offer(videos), FeedRule("n", RuleMatch(about = listOf("news")), amount = RuleAmount.Less))
        lists.forEachIndexed { pull, titles ->
            assertTrue("pull $pull: $titles", titles.stretches(10).all { part -> part.count { "news" in it } <= 1 })
            assertEquals("pull $pull loses nothing else", 14, titles.count { "cooking" in it })
        }
        assertTrue("a pull brings other videos up", lists[0].take(5) != lists[1].take(5))
    }

    @Test
    fun `one in six keeps its places on every pull`() = runTest {
        val source = FakeVideoSource().offer((1..20).map { video("o$it", "Seed talk $it") })
        source.trendingVideos = (1..10).map { video("m$it", "Hit single $it") }
        val rule = FeedRule("music", every = 6, from = RuleSource(Sources.TRENDING, mapOf("category" to "music")))
        pulls(source, rule).forEachIndexed { pull, titles ->
            val places = titles.indices.filter { "Hit" in titles[it] }
            assertTrue("pull $pull: $places", places.isNotEmpty() && places.all { (it + 1) % 6 == 0 })
        }
    }

    @Test
    fun `with little watched yet the rules also hold in the trending videos that fill the list`() = runTest {
        val source = FakeVideoSource().offer((1..5).map { video("o$it", "Seed talk $it") })
        source.trendingVideos = (1..20).map { video("t$it", "Trending news $it") } + (1..40).map { video("g$it", "Trending game $it") }
        val songs = (1..10).map { com.morphix.core.model.SearchResultItem.Video(video("m$it", "Hit single $it")) }
        source.pagesForQuery = { if (it == "songs") listOf(songs) else null }
        val less = FeedRule("news", RuleMatch(about = listOf("news")), amount = RuleAmount.Less)
        val music = FeedRule("music", every = 6, from = RuleSource(Sources.SEARCH, mapOf("text" to "songs")))
        val state = list(source, less, music)
        val titles = state.titles()
        assertEquals(40, titles.size)
        assertEquals("$titles", listOf(5, 11, 17, 23, 29, 35), titles.indices.filter { "Hit" in titles[it] })
        assertTrue("$titles", titles.any { "news" in it } && titles.stretches(10).all { part -> part.count { "news" in it } <= 1 })
        assertEquals("news is counted before and after", 15 to 2, state.rules.first().let { it.before to it.after })
    }

    @Test
    fun `more gives a length at least four in ten and an unknown length does not count`() = runTest {
        val source = FakeVideoSource().offer(
            (1..30).map { video("s$it", "Seed short $it", 300) } +
                (1..12).map { video("l$it", "Seed long $it", 1_800) } +
                video("u1", "Seed unknown", null)
        )
        val state = list(source, FeedRule("long", RuleMatch(durationMinSec = 1_200), amount = RuleAmount.More))
        assertTrue(state.titles().take(30).stretches(10).all { part -> part.count { "long" in it } >= 4 })
        assertEquals(12, state.rules.single().available)
    }

    @Test
    fun `one in six comes from the rule's own source at every sixth place`() = runTest {
        val source = FakeVideoSource().offer((1..40).map { video("o$it", "Seed talk $it") })
        source.trendingVideos = (1..10).map { video("m$it", "Hit single $it") }
        val rule = FeedRule("music", every = 6, from = RuleSource(Sources.TRENDING, mapOf("category" to "music")))
        val titles = list(source, rule).titles()
        assertEquals(listOf(5, 11, 17, 23, 29), titles.take(30).indices.filter { "Hit" in titles[it] })
    }

    @Test
    fun `more from a named channel fetches its uploads and keeps the channel gap`() = runTest {
        val uploads = (1..10).map {
            com.morphix.core.model.SearchResultItem.Video(
                video("v$it", "Physics $it").copy(channelId = "UCver", channelName = "Veritasium")
            )
        }
        val channel = com.morphix.core.model.SearchResultItem.Channel(
            com.morphix.core.model.ChannelSummary("UCver", "https://youtube.com/@veritasium", "Veritasium")
        )
        val source = FakeVideoSource(listOf(uploads)).offer((1..40).map { video("o$it", "Seed talk $it") })
        source.pagesForQuery = { if (it == "Veritasium") listOf(listOf(channel)) else null }
        val state = list(source, FeedRule("ver", RuleMatch(channels = listOf("Veritasium")), amount = RuleAmount.More))
        val places = state.titles().indices.filter { "Physics" in state.titles()[it] }
        assertEquals("$places", 10, places.size)
        assertTrue("$places", places.zipWithNext().all { (a, b) -> b - a >= 4 })
        assertEquals("You asked for this", (state.rows[places.first()] as Row.Video).reason)
    }

    @Test
    fun `a rule with nothing to show says so`() = runTest {
        val source = FakeVideoSource().offer((1..10).map { video("o$it", "Seed talk $it") })
        val report = list(source, FeedRule("x", RuleMatch(about = listOf("zebra")), amount = RuleAmount.More)).rules.single()
        assertEquals(0, report.available)
    }

    @Test
    fun `a channel may be named by the start of its name`() {
        assertTrue(FeedRules.isNamed("kurzgesagt", "Kurzgesagt – In a Nutshell"))
        assertTrue(FeedRules.isNamed("Veritasium", "Veritasium"))
        assertFalse(FeedRules.isNamed("Vox", "Voxel Art"))
        assertFalse(FeedRules.isNamed("Nutshell", "Kurzgesagt – In a Nutshell"))
    }

    @Test
    fun `words match whole, in any case, with a plural`() {
        assertTrue(FeedRules.mentions("WAR in space", "war"))
        assertTrue(FeedRules.mentions("Two elections", "election"))
        assertTrue(FeedRules.mentions("Intro to machine learning", "machine learning"))
        assertTrue(FeedRules.mentions("C++ in an hour", "c++"))
        assertFalse(FeedRules.mentions("New software", "war"))
    }

    @Test
    fun `without rules a list saved by For you still opens at once, a new tuned one waits for its build`() = runTest {
        val cache = FakeRelatedCacheRepository().apply { lastFeed = listOf(video("old", "Old")) }
        val source = FakeVideoSource().offer(listOf(video("r1", "Seed new")))
        val kernel = testKernel(videoSource = source, history = history, relatedCache = cache)
        val rule = FeedRule("less", RuleMatch(about = listOf("zebra")), amount = RuleAmount.Less)
        val tuned = kernel.observe(Query(Sources.RECOMMENDED, rules = listOf(rule))).first { it is QueryState.Data } as QueryState.Data
        assertFalse(tuned.saved)
        val plain = kernel.observe(Query(Sources.RECOMMENDED)).first { it is QueryState.Data } as QueryState.Data
        assertTrue(plain.saved)
    }
}
