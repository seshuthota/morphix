package com.morphix.data.local.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CommentItem
import com.morphix.core.model.FeedEntry
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.core.model.asSinglePage
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SubscriptionEntity
import com.morphix.data.youtube.VideoSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedRepositoryTest {
    private lateinit var database: MorphixDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, MorphixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `refresh uses rss and falls back to channel videos`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        database.subscriptionDao().insert(subscription("UCb", "https://youtube.com/@b", "Beta"))
        val source = FakeVideoSource().apply {
            feeds["UCa"] = listOf(FeedEntry(video("a1", 100), "UCa", "Alpha", fetchedAt = 1))
            failingFeeds += "UCb"
            videos["https://youtube.com/@b"] = listOf(video("b1", 200), video("b2", 50))
        }
        val repository = FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source)

        val result = repository.refresh(force = false)

        assertEquals(2, result.fetchedChannels)
        assertEquals(0, result.failedChannels)
        assertEquals(3, result.itemCount)
        assertEquals(listOf("b1", "a1", "b2"), repository.feed.first().map { it.id })
    }

    @Test
    fun `an automatic refresh respects the per-channel TTL and force ignores it`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        val source = FakeVideoSource().apply {
            feeds["UCa"] = listOf(FeedEntry(video("a1", 100), "UCa", "Alpha", fetchedAt = 1))
        }
        var now = 1_000_000L
        val repository = FeedRepositoryImpl(
            database,
            database.feedDao(),
            database.subscriptionDao(),
            source,
            clock = { now }
        )

        repository.refresh(force = false)
        assertEquals(1, source.totalCalls)

        // Past the 15-minute global window but inside the 30-minute channel window.
        now += 16 * 60 * 1000L
        repository.refresh(force = false)
        assertEquals(1, source.totalCalls)

        // Past the channel window: the channel is due again.
        now += 15 * 60 * 1000L
        repository.refresh(force = false)
        assertEquals(2, source.totalCalls)

        // An explicit refresh refetches even a fresh channel.
        now += 1_000L
        repository.refresh(force = true)
        assertEquals(3, source.totalCalls)
    }

    @Test
    fun `rss rows get durations from the videos tab`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        val source = FakeVideoSource().apply {
            feeds["UCa"] = listOf(
                FeedEntry(video("a1", 100).copy(durationSec = null), "UCa", "Alpha", fetchedAt = 1),
                FeedEntry(video("a2", 90).copy(durationSec = null), "UCa", "Alpha", fetchedAt = 1)
            )
            durations["UCa"] = mapOf("a1" to 914L)
        }
        val repository = FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source)

        repository.refresh(force = false)

        val byId = repository.feed.first().associateBy { it.id }
        assertEquals(914L, byId.getValue("a1").durationSec)
        assertEquals(null, byId.getValue("a2").durationSec)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `only a video that appears on a channel read before is a new upload`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        fun entry(id: String, at: Long) = FeedEntry(video(id, at), "UCa", "Alpha", fetchedAt = 1)
        val source = FakeVideoSource().apply { feeds["UCa"] = listOf(entry("a1", 100)) }
        val repository = FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source)
        val found = mutableListOf<List<VideoItem>>()
        val job = backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            repository.newUploads.collect { found += it }
        }

        repository.refresh(force = true)
        assertTrue("the back catalogue is not news", found.isEmpty())

        val threeDays = 3 * 24 * 60 * 60 * 1000L
        source.feeds["UCa"] = listOf(entry("a3", 300), entry("a2", 200), entry("a1", 100), entry("old", -threeDays))
        repository.refresh(force = true)
        assertEquals(listOf(listOf("a2", "a3")), found.map { list -> list.map { it.id } })
        assertEquals("UCa" to "Alpha", found.single().first().let { it.channelId to it.channelName })

        repository.refresh(force = true)
        assertEquals("nothing is new twice", 1, found.size)
        job.cancel()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `videos from while a channel was not followed are not new uploads`() = runTest {
        val day = 24 * 60 * 60 * 1000L
        var now = PRUNE_SAFE_NOW - 20 * day
        fun entry(id: String, at: Long) = FeedEntry(video(id, at), "UCa", "Alpha", fetchedAt = 1)
        val other = subscription("UCb", "https://youtube.com/@b", "Beta")
        val alpha = subscription("UCa", "https://youtube.com/@a", "Alpha")
        database.subscriptionDao().insert(other)
        database.subscriptionDao().insert(alpha)
        val source = FakeVideoSource().apply { feeds["UCa"] = listOf(entry("a1", -21 * day)) }
        val repository =
            FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source, clock = { now })
        val found = mutableListOf<List<VideoItem>>()
        val job = backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            repository.newUploads.collect { found += it }
        }
        repository.refresh(force = true)

        database.subscriptionDao().delete("UCa")
        now = PRUNE_SAFE_NOW
        database.subscriptionDao().insert(alpha.copy(subscribedAt = now - 1_000))
        source.feeds["UCa"] = listOf(entry("a3", -2 * day), entry("a2", -10 * day), entry("a1", -21 * day))
        repository.refresh(force = true)
        assertTrue("uploads from before following again are not news", found.isEmpty())

        now += day
        source.feeds["UCa"] = listOf(entry("a4", day / 2)) + source.feeds.getValue("UCa")
        repository.refresh(force = true)
        assertEquals(listOf(listOf("a4")), found.map { list -> list.map { it.id } })
        job.cancel()
    }

    @Test
    fun `a recent refresh returns cached counts without network`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        val source = FakeVideoSource().apply {
            feeds["UCa"] = listOf(FeedEntry(video("a1", 100), "UCa", "Alpha", fetchedAt = 1))
        }
        val repository = FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source)

        repository.refresh(force = false)
        val callsAfterFirstRefresh = source.totalCalls
        val cached = repository.refresh(force = false)

        assertEquals(1, cached.fetchedChannels)
        assertEquals(1, cached.itemCount)
        assertEquals(callsAfterFirstRefresh, source.totalCalls)
    }

    @Test
    fun `one failing channel does not fail the refresh`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        database.subscriptionDao().insert(subscription("UCb", "https://youtube.com/@b", "Beta"))
        val source = FakeVideoSource().apply {
            feeds["UCb"] = listOf(FeedEntry(video("b1", 100), "UCb", "Beta", fetchedAt = 1))
            failingFeeds += "UCa"
            failingVideos += "https://youtube.com/@a"
        }
        val repository = FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source)

        val result = repository.refresh(force = true)

        assertEquals(1, result.fetchedChannels)
        assertEquals(1, result.failedChannels)
        assertEquals(1, result.itemCount)
        assertNotNull(database.feedDao().allMeta().single { it.channelId == "UCa" }.lastError)
        assertNull(database.feedDao().allMeta().single { it.channelId == "UCb" }.lastError)
    }

    @Test
    fun `clear cache keeps subscriptions`() = runTest {
        database.subscriptionDao().insert(subscription("UCa", "https://youtube.com/@a", "Alpha"))
        val source = FakeVideoSource().apply {
            feeds["UCa"] = listOf(FeedEntry(video("a1", 100), "UCa", "Alpha", fetchedAt = 1))
        }
        val repository = FeedRepositoryImpl(database, database.feedDao(), database.subscriptionDao(), source)
        repository.refresh(force = true)

        repository.clearCache()

        assertTrue(repository.feed.first().isEmpty())
        assertEquals(1, database.subscriptionDao().getAll().size)
        assertEquals(0, database.feedDao().allMeta().size)
    }

    private fun subscription(id: String, url: String, name: String) = SubscriptionEntity(
        channelId = id,
        url = url,
        name = name,
        avatarUrl = null,
        subscribedAt = 1L
    )

    private fun video(id: String, uploadedAt: Long) = VideoItem(
        id = id,
        url = "https://youtube.com/watch?v=$id",
        title = id,
        channelId = null,
        channelName = null,
        uploadedAt = PRUNE_SAFE_NOW + uploadedAt
    )

    private companion object {
        /** Pruning drops uploads older than 45 days; test fixtures use times relative to now. */
        val PRUNE_SAFE_NOW = System.currentTimeMillis()
    }

    private class FakeVideoSource : VideoSource {
        val feeds = mutableMapOf<String, List<FeedEntry>>()
        val videos = mutableMapOf<String, List<VideoItem>>()
        val failingFeeds = mutableSetOf<String>()
        val failingVideos = mutableSetOf<String>()
        val durations = mutableMapOf<String, Map<String, Long>>()

        override suspend fun channelVideoDurations(channelId: String): Map<String, Long> = durations[channelId].orEmpty()
        private var feedCalls = 0
        private var videoCalls = 0
        val totalCalls: Int get() = feedCalls + videoCalls

        override suspend fun channelFeed(channelId: String, channelName: String): List<FeedEntry> {
            feedCalls++
            if (channelId in failingFeeds) throw IllegalStateException("feed down")
            return feeds[channelId].orEmpty()
        }

        override suspend fun channelVideos(url: String): PagedResult<VideoItem> {
            videoCalls++
            if (url in failingVideos) throw IllegalStateException("videos down")
            return videos[url].orEmpty().asSinglePage()
        }

        override suspend fun search(query: String, filter: SearchFilter): PagedResult<SearchResultItem> =
            throw UnsupportedOperationException("not used")

        override suspend fun suggestions(query: String): List<String> = emptyList()

        override suspend fun streamDetails(videoId: String, startPositionMs: Long): StreamDetails =
            throw UnsupportedOperationException("not used")

        override suspend fun channel(url: String): ChannelSummary = throw UnsupportedOperationException("not used")

        override suspend fun comments(videoId: String): PagedResult<CommentItem> = throw UnsupportedOperationException("not used")

        override suspend fun replies(videoId: String, commentId: String): PagedResult<CommentItem> =
            throw UnsupportedOperationException("not used")

        override fun parseLink(url: String): ParsedLink? = null
    }
}
