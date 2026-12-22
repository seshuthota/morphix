package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.LikedVideo
import com.morphix.data.local.ImportedBatch
import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.InterestSource
import com.morphix.data.local.RecommendationFeedback
import com.morphix.data.local.imports.ImportedWatch
import com.morphix.data.local.repo.InterestProfileStoreImpl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForYouFeedTest {

    private val now = 1_000_000_000L

    private fun watched(id: String, minutesAgo: Long) = HistoryEntry(
        videoId = id,
        title = "Title $id",
        channelName = "Channel $id",
        durationMs = 600_000,
        positionMs = 600_000,
        lastWatchedAt = now - minutesAgo * 60_000,
        completedAt = 1
    )

    @Test
    fun `seeds are labelled once, interests are published and a removed topic stops feeding`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val cache = FakeRelatedCacheRepository()
        val profile = InterestProfileStoreImpl()
        val asked = mutableListOf<List<String>>()
        val labeler = InterestLabeler { videos, _ ->
            asked += videos.map { it.videoId }
            videos.associate { it.videoId to if (it.videoId.startsWith("rust")) "Rust" else "Cooking" }
        }
        val feed = ForYouFeed(
            source,
            cache,
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            labeler = labeler,
            interestProfile = profile,
            clock = { now }
        )
        val history = listOf(watched("rust1", 1), watched("cook1", 2), watched("rust2", 3))

        feed.build(history)
        assertEquals(listOf("rust1", "cook1", "rust2"), asked.single())
        assertEquals("Cooking", cache.stored.getValue("cook1").topic)
        assertEquals(listOf("Rust", "Cooking"), profile.interests.value.map { it.label })
        assertEquals(2.0 / 3, profile.interests.value.first().share, 0.01)

        feed.build(history, RecommendationFeedback(mutedTopics = setOf("Cooking")))
        assertEquals("labels are stored, not asked for again", 1, asked.size)
        assertEquals(listOf("Rust"), profile.interests.value.map { it.label })
    }

    @Test
    fun `with nothing watched the feed starts from trending`() = runTest {
        val source = FakeVideoSource().apply {
            trendingVideos = listOf(
                testVideo("t1").item,
                testVideo("t2").item.copy(channelId = "UCt1", channelName = "Channel t1"),
                testVideo("t3").item.copy(isShort = true),
                testVideo("t4").item
            )
        }
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            clock = { now },
            fetchContext = Dispatchers.Unconfined
        )
        val result = feed.build(emptyList())
        // One video per channel, no Shorts, each marked as trending.
        assertEquals(listOf("t1", "t4"), result.map { it.item.id })
        assertTrue(result.all { it.reason == "Trending" })
    }

    @Test
    fun `a dismissed trending video does not come back in the starter feed`() = runTest {
        val source = FakeVideoSource().apply { trendingVideos = listOf(testVideo("t1").item, testVideo("t2").item) }
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            clock = { now },
            fetchContext = Dispatchers.Unconfined
        )
        val result = feed.build(emptyList(), RecommendationFeedback(notInterested = setOf("t1")))
        assertEquals(listOf("t2"), result.map { it.item.id })
    }

    @Test
    fun `a related card carries the seed title as its reason`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            clock = { now }
        )
        val result = feed.build(listOf(watched("rust1", 1)))
        assertEquals(
            "Because you watched Title rust1",
            result.first { it.item.id == "r1" }.reason
        )
    }

    private fun tasteFeed(source: FakeVideoSource, likes: List<LikedVideo> = emptyList(), until: Long? = null) = ForYouFeed(
        source,
        FakeRelatedCacheRepository(),
        FakeFeedRepository(),
        FakeSubscriptionRepository(),
        learnUntil = { until },
        likes = { likes },
        clock = { now },
        fetchContext = Dispatchers.Unconfined
    )

    @Test
    fun `while learning is paused a later watch does not shape the feed and is still not offered again`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item, testVideo("a").item) }
        val watch = watched("a", 1)

        val before = tasteFeed(source, until = watch.lastWatchedAt).build(listOf(watch))
        assertTrue(before.any { it.item.id == "r1" })

        val after = tasteFeed(source, until = watch.lastWatchedAt - 1).build(listOf(watch))
        assertTrue(after.none { it.item.id == "r1" || it.item.id == "a" })
    }

    @Test
    fun `a liked video shapes the feed without a watch and may still be offered`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val like = LikedVideo(testVideo("liked1").item, likedAt = now - 1_000)
        assertTrue(tasteFeed(source).build(emptyList()).none { it.item.id == "r1" })
        assertTrue(tasteFeed(source, likes = listOf(like)).build(emptyList()).any { it.item.id == "r1" })
        assertTrue(tasteFeed(source, likes = listOf(like), until = now - 2_000).build(emptyList()).none { it.item.id == "r1" })
    }

    @Test
    fun `a like weighs more than a finished watch`() {
        val finished = watched("a", 1).copy(completedAt = now)
        assertTrue(ForYouRanker.engagement(finished.copy(liked = true)) > ForYouRanker.engagement(finished))
    }

    @Test
    fun `paused AI names skip the labeller`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        var asked = 0
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            labeler = { _, _ ->
                asked++
                emptyMap()
            },
            labelsEnabled = { false },
            clock = { now }
        )
        feed.build(listOf(watched("a", 1)))
        assertEquals(0, asked)
    }

    @Test
    fun `a failing labeller leaves the feed working`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            labeler = { _, _ -> error("offline") },
            clock = { now }
        )
        assertTrue(feed.build(listOf(watched("a", 1))).any { it.item.id == "r1" })
    }

    @Test
    fun `what led the feed yesterday unwatched gives way today, and a watch clears it`() = runTest {
        val source = FakeVideoSource().apply {
            relatedVideos = (1..60).map { testVideo("r$it", uploadedAt = now - it * 60_000L).item.copy(title = "Seed part $it") }
        }
        val cache = FakeRelatedCacheRepository()
        var clock = now
        val feed = ForYouFeed(source, cache, FakeFeedRepository(), FakeSubscriptionRepository(), clock = { clock })
        val history = listOf(watched("seed", 1))

        val first = feed.build(history).map { it.item.id }
        val today = Math.floorDiv(now, DAY)
        assertEquals(first.take(ForYouFeed.SHOWN_TOP).toSet(), cache.shown.keys)
        assertTrue(cache.shown.values.all { it == listOf(today) })

        // A rebuild a moment later (pull-to-refresh) brings up the next videos, and so does one
        // hours later the same day (what was shown today stays down). The next day the top changes, and within a few days of
        // opening the app the first screenful is new.
        val refreshed = feed.build(history).map { it.item.id }
        assertTrue("refresh: $refreshed", refreshed.take(6).none { it in first.take(ForYouFeed.SHOWN_TOP) })
        clock = now + ForYouFeed.REFRESH_WINDOW_MS + 60_000
        val hoursLater = feed.build(history).map { it.item.id }
        assertTrue("hours later: $hoursLater", hoursLater.take(6).none { it in first.take(ForYouFeed.SHOWN_TOP) })
        clock = now + DAY
        val next = feed.build(history).map { it.item.id }
        assertTrue("the top changed: $next", next.first() != first.first())
        clock = now + 2 * DAY
        feed.build(history)
        clock = now + 3 * DAY
        val later = feed.build(history).map { it.item.id }
        assertTrue("day one's top left the top: $later", later.take(4).none { it in first.take(4) })

        // A watched video is not tracked any more.
        clock = now + 4 * DAY
        feed.build(history + watched(first.first(), 0))
        assertTrue(first.first() !in cache.shown)
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }

    @Test
    fun `interests are searched for recent uploads, old and muted ones left out`() = runTest {
        val day = 24 * 60 * 60 * 1000L
        val source = FakeVideoSource(
            listOf(
                listOf(
                    testVideo("rust1-new", uploadedAt = now - day),
                    testVideo("rust1-old", uploadedAt = now - 90 * day),
                    testVideo("popular-cats", uploadedAt = now - day)
                )
            )
        ).apply { relatedVideos = listOf(testVideo("r1").item) }
        val labeler = InterestLabeler { videos, _ ->
            videos.associate {
                it.videoId to
                    if (it.videoId.startsWith("rust")) "Rust" else "Cooking"
            }
        }
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            labeler = labeler,
            interestProfile = InterestProfileStoreImpl(),
            clock = { now }
        )
        val result = feed.build(
            listOf(watched("rust1", 1), watched("cook1", 2)),
            RecommendationFeedback(mutedTopics = setOf("Cooking"))
        )
        // The label alone would find anything called Rust; the watch's own words narrow it.
        assertEquals(listOf("Rust title rust1"), source.searchQueries)
        assertEquals("New in Rust", result.first { it.item.id == "rust1-new" }.reason)
        assertTrue("a three-month-old upload is not new", result.none { it.item.id == "rust1-old" })
        assertTrue("a result with nothing in common with the watch is dropped", result.none { it.item.id == "popular-cats" })

        feed.build(listOf(watched("rust1", 1), watched("cook1", 2)), RecommendationFeedback(mutedTopics = setOf("Cooking")))
        assertEquals("searched once an hour", 1, source.searchQueries.size)
    }

    @Test
    fun `a refresh moves the last top videos down so new ones come up`() = runTest {
        val source = FakeVideoSource().apply {
            relatedVideos = (1..40).map { testVideo("r$it-rust1", uploadedAt = now - it * 60_000L).item }
        }
        var clock = now
        val feed = ForYouFeed(source, FakeRelatedCacheRepository(), FakeFeedRepository(), FakeSubscriptionRepository(), clock = { clock })
        val history = listOf(watched("rust1", 1))
        val first = feed.build(history).take(6).map { it.item.id }
        clock += 60_000
        val second = feed.build(history).take(6).map { it.item.id }
        assertTrue("$first then $second", second.count { it in first } <= 2)
    }

    @Test
    fun `two lists share one gathering and do not move each other's videos`() = runTest {
        val source = FakeVideoSource().apply {
            relatedVideos = (1..40).map { testVideo("r$it-rust1", uploadedAt = now - it * 60_000L).item }
        }
        val history = listOf(watched("rust1", 1))
        fun feed(cache: FakeRelatedCacheRepository) =
            ForYouFeed(source, cache, FakeFeedRepository(), FakeSubscriptionRepository(), clock = { now })
        val alone = feed(FakeRelatedCacheRepository()).build(history).map { it.item.id }

        var offered = 0
        val even = ForYouList("even") { items ->
            offered = items.size
            items.map { it.id }.filter { id -> id.removePrefix("r").substringBefore('-').toInt() % 2 == 0 }.toSet()
        }
        val cache = FakeRelatedCacheRepository()
        val feed = feed(cache)
        val filtered = feed.build(history, list = even).map { it.item.id }
        val calls = source.detailCalls
        val main = feed.build(history).map { it.item.id }

        assertEquals("the other list left For you as it is", alone, main)
        assertEquals("nothing is fetched again for the second list", calls, source.detailCalls)
        assertEquals("the filter sees every candidate", 40, offered)
        assertEquals(20, filtered.size)
        assertEquals("each list is saved apart", filtered, cache.lastFeed("even").map { it.id })
        assertEquals(main, cache.lastFeed().map { it.id })

        val again = feed.build(history, list = even).take(6).map { it.item.id }
        assertTrue("its own refresh still brings new ones: $again", again.none { it in filtered.take(ForYouFeed.SHOWN_TOP) })
    }

    @Test
    fun `after a restart the top shown earlier today still goes down`() = runTest {
        val source = FakeVideoSource().apply {
            relatedVideos = (1..40).map { testVideo("r$it-rust1", uploadedAt = now - it * 60_000L).item }
        }
        val cache = FakeRelatedCacheRepository()
        val history = listOf(watched("rust1", 1))
        fun feed() = ForYouFeed(source, cache, FakeFeedRepository(), FakeSubscriptionRepository(), clock = { now })
        val first = feed().build(history).take(6).map { it.item.id }
        val afterRestart = feed().build(history).take(6).map { it.item.id }
        assertTrue("$first then $afterRestart", afterRestart.none { it in first })
    }

    @Test
    fun `an imported profile feeds For you but never returns its own videos`() = runTest {
        val imported = importedHistory(importedAt = now - 60_000)
        val source = FakeVideoSource().apply {
            relatedVideos = listOf(testVideo("r1").item, testVideo("rust0").item)
        }
        val profile = InterestProfileStoreImpl()
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            interestProfile = profile,
            importedHistory = FakeImportedHistoryRepository(imported),
            clock = { now }
        )

        val result = feed.build(emptyList())

        assertEquals(listOf("r1"), result.map { it.item.id })
        assertTrue("imported seeds are read from YouTube", source.detailCalls > 0)
        assertEquals("From your YouTube history", result.first().reason)
        assertEquals(
            setOf("Rust ownership", "Blender nodes", "Camera reviews"),
            profile.interests.value.filter { it.source == InterestSource.Imported }.map { it.label }.toSet()
        )
    }

    @Test
    fun `an import fades with watching, not with time`() = runTest {
        val day = 24 * 60 * 60 * 1000L
        fun feedWith(source: FakeVideoSource, importedAt: Long?) = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            importedHistory = importedAt?.let { FakeImportedHistoryRepository(importedHistory(importedAt = it)) },
            clock = { now }
        )

        // Three months away from the app: the jump start is still there.
        val idle = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        feedWith(idle, now - 90 * day).build(emptyList())
        assertTrue("an old import with no watching still seeds", idle.detailCalls > 0)

        // About 120 full watches since the import: it no longer adds seeds of its own.
        val history = (0 until 120).map { watched("real$it", it.toLong() + 1) }
        val plain = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        feedWith(plain, null).build(history)
        val faded = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        feedWith(faded, now - 1000 * 60_000L).build(history)
        assertEquals("no related lists are fetched for a faded import", plain.detailCalls, faded.detailCalls)
    }

    @Test
    fun `real watches keep the seed slots and the import fills the rest`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            importedHistory = FakeImportedHistoryRepository(importedHistory(importedAt = now - 60_000)),
            clock = { now }
        )
        val history = (0 until 15).map { watched("real$it", it.toLong() + 1) }

        val result = feed.build(history)

        assertTrue(result.isNotEmpty())
        assertTrue(
            "both the real seeds and the import are read",
            source.detailCalls >= ForYouRanker.SEED_COUNT + 1
        )
    }

    private fun importedHistory(importedAt: Long): ImportedHistory {
        val rows = buildList {
            repeat(3) { i ->
                add(ImportedWatch("rust$i", "Rust ownership $i", "UCRust", "RustHub", importedAt, 1, 1, 4, false))
                add(ImportedWatch("blender$i", "Blender nodes $i", "UCBlender", "BlenderHub", importedAt, 1, 1, 4, false))
                add(ImportedWatch("camera$i", "Camera reviews $i", "UCCamera", "CameraHub", importedAt, 1, 1, 4, false))
            }
        }
        return ImportedHistory(
            batches = listOf(ImportedBatch("batch", importedAt, rows.size, 3, 0, 0)),
            watches = rows,
            searches = emptyList()
        )
    }
}
