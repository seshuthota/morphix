package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
import com.morphix.data.local.RecommendationFeedback
import com.morphix.data.local.repo.InterestProfileStoreImpl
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

    @Test
    fun `paused learning builds the feed but publishes no new interests`() = runTest {
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val profile = InterestProfileStoreImpl()
        val feed = ForYouFeed(
            source,
            FakeRelatedCacheRepository(),
            FakeFeedRepository(),
            FakeSubscriptionRepository(),
            interestProfile = profile,
            learningEnabled = { false },
            clock = { now }
        )
        val result = feed.build(listOf(watched("a", 1)))
        assertTrue(result.any { it.item.id == "r1" })
        assertTrue(profile.interests.value.isEmpty())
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
}
