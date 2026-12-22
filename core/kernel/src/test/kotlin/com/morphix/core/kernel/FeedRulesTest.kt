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
