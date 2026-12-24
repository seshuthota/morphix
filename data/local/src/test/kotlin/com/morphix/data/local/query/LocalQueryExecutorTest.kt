package com.morphix.data.local.query

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import com.morphix.data.local.db.CollectionEntity
import com.morphix.data.local.db.CollectionItemEntity
import com.morphix.data.local.db.FeedItemEntity
import com.morphix.data.local.db.ItemFieldEntity
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.RecommendationFeedbackEntity
import com.morphix.data.local.db.SubscriptionEntity
import com.morphix.data.local.db.VideoEntity
import com.morphix.data.local.db.WatchHistoryEntity
import com.morphix.data.local.db.WatchTimeEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalQueryExecutorTest {
    private lateinit var database: MorphixDatabase
    private lateinit var executor: RoomLocalQueryExecutor

    private val now = 1_800_000_000_000L

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, MorphixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        executor = RoomLocalQueryExecutor(database, database.collectionDao())
        seed()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `feed defaults to newest upload first and respects the requested window`() = runTest {
        val query = Query(source = Sources.FEED, limit = 2, sort = SortSpec("uploadedAt"))
        val first = data(query)
        assertEquals(listOf("v2", "v1"), first.rows.ids())
        assertNull(first.cursor)

        val all = data(query.copy(limit = 50))
        assertEquals(listOf("v2", "v1", "v3"), all.rows.ids())
        assertNull(all.cursor)
    }

    @Test
    fun `feed filters by duration and unknown duration fails`() = runTest {
        val minimum = data(Query(Sources.FEED, filters = VideoFilters(durationMinSec = 500)))
        assertEquals(listOf("v1"), minimum.rows.ids())

        val maximum = data(Query(Sources.FEED, filters = VideoFilters(durationMaxSec = 500)))
        assertEquals(listOf("v2"), maximum.rows.ids())

        // v3 has no duration at all and must fail a duration filter.
        val unknown = data(Query(Sources.FEED, filters = VideoFilters(durationMinSec = 1)))
        assertTrue("v3" !in unknown.rows.ids())
    }

    @Test
    fun `feed filters titles case-insensitively`() = runTest {
        val any = data(
            Query(Sources.FEED, filters = VideoFilters(titleContainsAny = listOf("KOTLIN", "rust")))
        )
        assertEquals(setOf("v1", "v2"), any.rows.ids().toSet())

        val none = data(
            Query(Sources.FEED, filters = VideoFilters(titleContainsNone = listOf("rust")))
        )
        assertEquals(setOf("v1", "v3"), none.rows.ids().toSet())
    }

    @Test
    fun `a word to leave out is a whole word, and the limit counts what is left`() = runTest {
        val all = data(Query(Sources.FEED)).rows.ids()
        val inside = data(Query(Sources.FEED, filters = VideoFilters(titleContainsNone = listOf("rus", "otlin")))).rows.ids()
        assertEquals(all, inside)
        val first = data(Query(Sources.FEED, filters = VideoFilters(titleContainsNone = listOf("rust")), limit = 1)).rows.ids()
        assertEquals((all - "v2").take(1), first)
    }

    @Test
    fun `a video with an unknown channel is not hidden by a blocked channel`() = runTest {
        database.videoDao().upsert(video("v9", "UC1", "No channel").copy(channelId = null))
        database.historyDao().upsert(WatchHistoryEntity("v9", "No channel", null, null, null, 100_000, 50_000, now + 1))
        val rows = data(Query(Sources.HISTORY, filters = VideoFilters(channelNotIn = listOf("UC1")))).rows.ids()
        assertEquals(listOf("v9"), rows)
    }

    @Test
    fun `the limit counts the rows a live channel set keeps`() = runTest {
        val state = executor.observe(Query(Sources.FEED, limit = 1)) { it.channelName == "Two" }.first { it is QueryState.Data }
        assertEquals(listOf("v3"), (state as QueryState.Data).rows.ids())
    }

    @Test
    fun `feed filters channels and shorts and live`() = runTest {
        val channelIn = data(Query(Sources.FEED, filters = VideoFilters(channelIn = listOf("UC1"))))
        assertEquals(setOf("v1", "v2"), channelIn.rows.ids().toSet())

        val channelNotIn = data(
            Query(Sources.FEED, filters = VideoFilters(channelNotIn = listOf("UC1")))
        )
        assertEquals(listOf("v3"), channelNotIn.rows.ids())

        val noShorts = data(Query(Sources.FEED, filters = VideoFilters(isShort = false)))
        assertEquals(setOf("v1", "v2"), noShorts.rows.ids().toSet())

        val liveOnly = data(Query(Sources.FEED, filters = VideoFilters(isLive = true)))
        assertEquals(listOf("v2"), liveOnly.rows.ids())
    }

    @Test
    fun `feed filters by upload window and unknown dates fail`() = runTest {
        val recent = data(Query(Sources.FEED, filters = VideoFilters(uploadedWithinDays = 10)))
        assertEquals(setOf("v1", "v2"), recent.rows.ids().toSet())
    }

    @Test
    fun `feed filters by watch state`() = runTest {
        val inProgress = data(
            Query(Sources.FEED, filters = VideoFilters(watchState = WatchState.InProgress))
        )
        assertEquals(listOf("v1"), inProgress.rows.ids())

        val completed = data(
            Query(Sources.FEED, filters = VideoFilters(watchState = WatchState.Completed))
        )
        assertEquals(listOf("v2"), completed.rows.ids())

        val unfinished = data(Query(Sources.FEED, filters = VideoFilters(completed = false))).rows.ids()
        assertTrue("a started one is not finished", "v1" in unfinished && "v2" !in unfinished)
        assertEquals(listOf("v2"), data(Query(Sources.FEED, filters = VideoFilters(completed = true))).rows.ids())

        val unwatched = data(
            Query(Sources.FEED, filters = VideoFilters(watchState = WatchState.Unwatched))
        )
        assertEquals(listOf("v3"), unwatched.rows.ids())
    }

    @Test
    fun `feed filters membership of a collection`() = runTest {
        val rows = data(
            Query(Sources.FEED, filters = VideoFilters(inCollection = "c1"))
        )
        assertEquals(setOf("v1", "v2"), rows.rows.ids().toSet())
    }

    @Test
    fun `history sorts by last watched and filters by state`() = runTest {
        val all = data(Query(Sources.HISTORY, limit = 50))
        assertEquals(listOf("v2", "v1"), all.rows.ids())
        // Only history carries the watch time; the list's date headings read it.
        assertEquals(listOf(now, now - 1000), all.rows.map { (it as Row.Video).watchedAt })
        assertEquals(null, (data(Query(Sources.FEED)).rows.firstOrNull() as? Row.Video)?.watchedAt)

        val completed = data(
            Query(Sources.HISTORY, filters = VideoFilters(watchState = WatchState.Completed))
        )
        assertEquals(listOf("v2"), completed.rows.ids())

        val inProgress = data(
            Query(Sources.HISTORY, filters = VideoFilters(watchState = WatchState.InProgress))
        )
        assertEquals(listOf("v1"), inProgress.rows.ids())

        val title = data(
            Query(Sources.HISTORY, filters = VideoFilters(titleContainsAny = listOf("kotlin")))
        )
        assertEquals(listOf("v1"), title.rows.ids())
    }

    @Test
    fun `history search matches titles and channels, case-insensitively, and escapes wildcards`() = runTest {
        val byTitle = data(Query(Sources.HISTORY, params = mapOf("q" to "KOTLIN")))
        assertEquals(listOf("v1"), byTitle.rows.ids())

        // The displayed channel name comes from the video metadata row ("Channel"), not the
        // history row's saved copy; search matches what the card shows.
        val byChannel = data(Query(Sources.HISTORY, params = mapOf("q" to "channel")))
        assertEquals(listOf("v2", "v1"), byChannel.rows.ids())

        val blank = data(Query(Sources.HISTORY, params = mapOf("q" to "   ")))
        assertEquals(listOf("v2", "v1"), blank.rows.ids())

        // A literal % is escaped, so it does not match everything.
        val wildcard = data(Query(Sources.HISTORY, params = mapOf("q" to "%")))
        assertTrue(wildcard.rows.isEmpty())
    }

    @Test
    fun `hidden videos and channels list what was dismissed, newest first`() = runTest {
        database.recommendationFeedbackDao().upsert(
            RecommendationFeedbackEntity("video", "v1", "UC1", "Kotlin coroutines", 100)
        )
        database.recommendationFeedbackDao().upsert(
            RecommendationFeedbackEntity("video", "gone", null, "A video that left the feed", 200)
        )
        database.recommendationFeedbackDao().upsert(
            RecommendationFeedbackEntity("channel", "UC2", "UC2", "Two", 150)
        )

        val videos = data(Query(Sources.HIDDEN_VIDEOS, limit = 50))
        assertEquals(listOf("gone", "v1"), videos.rows.ids())
        val gone = videos.rows.first() as Row.Video
        assertEquals("A video that left the feed", gone.title)
        assertEquals("metadata joins the saved video", "UC1", (videos.rows[1] as Row.Video).channelId)

        val channels = data(Query(Sources.HIDDEN_CHANNELS, limit = 50))
        assertEquals(listOf("UC2"), channels.rows.ids())
        val channel = channels.rows.single() as Row.Channel
        assertEquals("Two", channel.name)
        assertEquals("https://www.youtube.com/channel/UC2", channel.url)
    }

    @Test
    fun `a history row without metadata fails an upload date filter`() = runTest {
        database.historyDao().upsert(
            WatchHistoryEntity(
                videoId = "orphan",
                title = "No metadata",
                channelName = null,
                channelUrl = null,
                thumbnailUrl = null,
                durationMs = 100_000,
                positionMs = 20_000,
                lastWatchedAt = now
            )
        )
        val rows = data(Query(Sources.HISTORY, filters = VideoFilters(uploadedWithinDays = 3650)))
        assertTrue("orphan" !in rows.rows.ids())
    }

    @Test
    fun `collection rows carry fields and filter by field equality`() = runTest {
        val query = Query(
            source = Sources.COLLECTION,
            params = mapOf("collectionId" to "c1"),
            limit = 50
        )
        val rows = data(query)
        assertEquals(listOf("v1", "v2"), rows.rows.ids())
        val first = rows.rows.first() as Row.Video
        assertEquals("v1", first.itemId)
        assertEquals(null, first.part)
        assertEquals(mapOf("finished" to "true", "score" to "9"), first.fields)

        val finished = data(query.copy(filters = VideoFilters(fieldEquals = mapOf("finished" to "true"))))
        assertEquals(listOf("v1"), finished.rows.ids())

        val byField = data(query.copy(sort = SortSpec("finished")))
        assertEquals(listOf("v2", "v1"), byField.rows.ids())
    }

    @Test
    fun `a part is its own row and does not put the video in the collection`() = runTest {
        database.collectionDao().insertItem(
            CollectionItemEntity(
                collectionId = "c1",
                itemId = "v1@15000",
                videoId = "v1",
                position = 2,
                addedAt = 300,
                startMs = 15_000,
                endMs = 75_000,
                title = "Intro",
            ),
        )
        database.collectionDao().upsertField(ItemFieldEntity("c1", "v1@15000", "v1", "finished", "false"))
        database.collectionDao().insert(CollectionEntity("c4", "Moments", null, null, 3, 4))
        database.collectionDao().insertItem(
            CollectionItemEntity(
                collectionId = "c4",
                itemId = "v3@0",
                videoId = "v3",
                position = 0,
                addedAt = 400,
                startMs = 0,
                endMs = 10_000,
                title = "Start",
            ),
        )

        val rows = data(
            Query(Sources.COLLECTION, params = mapOf("collectionId" to "c1"), limit = 50),
        ).rows.filterIsInstance<Row.Video>()
        assertEquals(listOf("v1", "v2", "v1@15000"), rows.map { it.itemId })
        val part = rows.single { it.itemId == "v1@15000" }
        assertEquals("v1", part.id)
        assertEquals("Intro", part.title)
        assertEquals("Kotlin coroutines", part.part?.videoTitle)
        assertEquals(15_000L, part.part?.startMs)
        assertEquals(75_000L, part.part?.endMs)
        assertEquals(60L, part.durationSec)
        assertEquals(WatchState.Unwatched, part.watchState)
        assertEquals(0L, part.positionMs)
        assertEquals(mapOf("finished" to "false"), part.fields)
        val whole = rows.single { it.itemId == "v1" }
        assertEquals(null, whole.part)
        assertEquals("Kotlin coroutines", whole.title)
        assertEquals(WatchState.InProgress, whole.watchState)

        val finished = data(
            Query(
                Sources.COLLECTION,
                params = mapOf("collectionId" to "c1"),
                filters = VideoFilters(fieldEquals = mapOf("finished" to "true")),
                limit = 50,
            ),
        )
        assertEquals(listOf("v1"), finished.rows.filterIsInstance<Row.Video>().map { it.itemId })

        val momentsOnly = data(Query(Sources.FEED, filters = VideoFilters(inCollection = "c4")))
        assertEquals(emptyList<String>(), momentsOnly.rows.ids())
        val learning = data(Query(Sources.FEED, filters = VideoFilters(inCollection = "c1")))
        assertEquals(setOf("v1", "v2"), learning.rows.ids().toSet())
    }

    @Test
    fun `collection defaults to manual position and can sort by added date`() = runTest {
        val query = Query(Sources.COLLECTION, params = mapOf("collectionId" to "c1"), limit = 50)
        assertEquals(listOf("v1", "v2"), data(query).rows.ids())

        val byAdded = data(query.copy(sort = SortSpec("addedAt")))
        assertEquals(listOf("v2", "v1"), byAdded.rows.ids())
    }

    @Test
    fun `collections filter by type and parent and compute progress`() = runTest {
        val all = data(Query(Sources.COLLECTIONS, limit = 50))
        assertEquals(listOf("c1", "c2", "c3"), all.rows.ids())
        val progress = all.rows.filterIsInstance<Row.Collection>().associate { it.id to it.progress }
        assertEquals(0.5, progress["c1"]!!, 0.0001)
        assertEquals(0.0, progress["c2"]!!, 0.0001)

        val typed = data(Query(Sources.COLLECTIONS, params = mapOf("type" to "track")))
        assertEquals(listOf("c1", "c2"), typed.rows.ids())

        val child = data(Query(Sources.COLLECTIONS, params = mapOf("parentId" to "c1")))
        assertEquals(listOf("c3"), child.rows.ids())

        val byProgress = data(Query(Sources.COLLECTIONS, sort = SortSpec("progress")))
        assertEquals(listOf("c1", "c2", "c3"), byProgress.rows.ids())

        database.collectionDao().insert(CollectionEntity("c9", "Lessons", "track", null, 3, 9))
        database.collectionDao().insertItem(CollectionItemEntity("c9", "v2", "v2", 0, 1))
        database.collectionDao().insertItem(CollectionItemEntity("c9", "v1", "v1", 1, 2))
        database.collectionDao().insertItem(
            CollectionItemEntity("c9", "v1@0", "v1", 2, 3, startMs = 0, endMs = 60_000, title = "Intro", doneAt = now),
        )
        database.collectionDao().insertItem(
            CollectionItemEntity("c9", "v1@60000", "v1", 3, 4, startMs = 60_000, endMs = 120_000, title = "Next"),
        )
        database.collectionDao().insertItem(
            CollectionItemEntity("c9", "v1@900000", "v1", 4, 5, startMs = 900_000, endMs = null, title = "At 15:00"),
        )
        val lessons = data(Query(Sources.COLLECTIONS, limit = 50)).rows.filterIsInstance<Row.Collection>()
            .single { it.id == "c9" }
        // v2 is watched, the intro is done, the next part is not, and the moment is left out: 2 of 4.
        assertEquals(0.5, lessons.progress, 0.0001)
        // The moment is still one of the things in the collection.
        assertEquals(5, lessons.itemCount)
        assertEquals(4, lessons.finishableCount)

        database.collectionDao().insert(CollectionEntity("cm", "Moments", null, null, 4, 9))
        database.collectionDao().insertItem(
            CollectionItemEntity("cm", "v1@25000", "v1", 0, 6, startMs = 25_000, endMs = null, title = "At 0:25"),
        )
        val moments = data(Query(Sources.COLLECTIONS, limit = 50)).rows.filterIsInstance<Row.Collection>().single { it.id == "cm" }
        assertEquals(1, moments.itemCount)
        assertEquals(false, moments.hasProgress)
    }

    @Test
    fun `subscriptions sort by name and are not video rows`() = runTest {
        val rows = data(Query(Sources.SUBSCRIPTIONS, sort = SortSpec("name", descending = true)))
        assertEquals(listOf("UC2", "UC1"), rows.rows.ids())
        assertTrue(rows.rows.all { it is Row.Channel })
    }

    @Test
    fun `local observations are always cursorless and grow with the limit`() = runTest {
        val small = data(Query(Sources.FEED, limit = 1))
        val large = data(Query(Sources.FEED, limit = 500))
        assertEquals(1, small.rows.size)
        assertNull(small.cursor)
        assertEquals(3, large.rows.size)
        assertNull(large.cursor)
    }

    private val today = 20_000L

    private suspend fun watched(day: Long, videoId: String, minutes: Long, channelId: String? = null, channel: String? = null) {
        database.historyDao().upsertWatchTime(
            WatchTimeEntity(day, videoId, channelId, channel, channel?.let { "https://youtube.com/@$it" }, minutes * 60_000),
        )
    }

    @Test
    fun `a Short left halfway is history, not something to continue`() = runTest {
        database.videoDao().upsert(video("s1", "UC2", "A Short", duration = 60).copy(isShort = true))
        database.historyDao().upsert(WatchHistoryEntity("s1", "A Short", "Two", null, null, 60_000, 20_000, now))
        val all = data(Query(Sources.HISTORY, limit = 50)).rows
        assertEquals(WatchState.Unwatched, all.filterIsInstance<Row.Video>().first { it.id == "s1" }.watchState)
        val inProgress = data(Query(Sources.HISTORY, filters = VideoFilters(watchState = WatchState.InProgress)))
        assertEquals(listOf("v1"), inProgress.rows.ids())
        val unwatched = data(Query(Sources.HISTORY, filters = VideoFilters(watchState = WatchState.Unwatched)))
        assertEquals(listOf("s1"), unwatched.rows.ids())
        // Play on a headset resumes the first of these.
        assertEquals(listOf("v1"), database.historyDao().observeContinueWatching().first().map { it.videoId })
    }

    @Test
    fun `history for a period shows what was watched in it and for how long`() = runTest {
        executor.today = { today }
        watched(today, "v1", 5)
        watched(today - 6, "v1", 10)
        watched(today - 6, "v2", 20)
        watched(today - 7, "v1", 100)

        val week = Query(Sources.HISTORY, params = mapOf("period" to "week"), sort = SortSpec("playedMs"))
        assertEquals(
            listOf("v2" to 20L, "v1" to 15L),
            data(week).rows.map { (it as Row.Video).id to it.playedMs!! / 60_000 },
        )
        assertEquals(listOf("v1"), data(week.copy(params = mapOf("period" to "week", "q" to "kotlin"))).rows.ids())
        assertEquals(listOf("v1"), data(Query(Sources.HISTORY, params = mapOf("period" to "today"))).rows.ids())
        assertEquals(listOf(null, null), data(Query(Sources.HISTORY)).rows.map { (it as Row.Video).playedMs })
    }

    @Test
    fun `watched channels add up their videos, longest first`() = runTest {
        executor.today = { today }
        watched(today, "v1", 5)
        watched(today - 1, "v2", 10)
        // Not in videos any more: the channel comes from the entry itself, once with an id and once without.
        watched(today, "gone1", 30, "UC9", "Nine")
        watched(today, "gone2", 2, null, "Nine")
        watched(today, "gone3", 50)
        watched(today - 7, "v3", 500)

        val rows = data(Query(Sources.WATCHED_CHANNELS)).rows.map { it as Row.Channel }
        assertEquals(listOf("UC9" to 32L, "UC1" to 15L), rows.map { it.id to it.playedMs!! / 60_000 })
        assertEquals("https://youtube.com/@Nine", rows.first().url)
        val long = Query(Sources.WATCHED_CHANNELS, filters = VideoFilters(durationMinSec = 500))
        assertEquals(listOf("UC1" to 5L), data(long).rows.map { (it as Row.Channel).id to it.playedMs!! / 60_000 })
        assertEquals(listOf("UC9"), data(Query(Sources.WATCHED_CHANNELS, limit = 1)).rows.ids())
    }

    @Test
    fun `watch days fill the period and count days in a row`() = runTest {
        executor.today = { today }
        assertEquals(emptyList<Row>(), data(Query(Sources.WATCH_DAYS)).rows)
        // Nothing yet today, and a streak that is longer than the period.
        (1L..9L).forEach { watched(today - it, "v1", 2) }
        watched(today - 11, "v1", 2)

        val rows = data(Query(Sources.WATCH_DAYS)).rows.map { it as Row.Day }
        assertEquals((today - 6..today).toList(), rows.map { it.day })
        assertEquals(9 to 0L, rows.last().let { it.streak to it.playedMs })
        assertEquals(8, rows[4].streak)
        // Only today's row, which has no play: the streak is still there.
        assertEquals(9, (data(Query(Sources.WATCH_DAYS, mapOf("period" to "today"))).rows.single() as Row.Day).streak)

        watched(today, "v3", 3)
        val saved = Query(Sources.WATCH_DAYS, filters = VideoFilters(inCollection = "c2"))
        assertEquals(1, (data(saved).rows.last() as Row.Day).streak)
        assertEquals(10, (data(Query(Sources.WATCH_DAYS)).rows.last() as Row.Day).streak)
    }

    @Test
    fun `a few seconds do not make a streak day`() = runTest {
        executor.today = { today }
        watched(today - 1, "v1", 2)
        database.historyDao().upsertWatchTime(WatchTimeEntity(today, "v1", null, null, null, 59_000))
        val last = data(Query(Sources.WATCH_DAYS)).rows.last() as Row.Day
        assertEquals(listOf(1, false), listOf(last.streak, last.counts))
    }

    @Test
    fun `an unvalidated query fails instead of crashing`() = runTest {
        val state = executor.observe(Query(source = Sources.SEARCH, params = mapOf("text" to "x"))).first()
        assertTrue(state is QueryState.Failed)
    }

    private suspend fun data(query: Query): QueryState.Data = executor.observe(query).first { it !is QueryState.Loading } as QueryState.Data

    private fun List<Row>.ids(): List<String> = map { row ->
        when (row) {
            is Row.Video -> row.id
            is Row.Channel -> row.id
            is Row.Playlist -> row.id
            is Row.Collection -> row.id
            is Row.Day -> row.day.toString()
        }
    }

    private suspend fun seed() {
        database.subscriptionDao().insert(
            SubscriptionEntity("UC1", "https://youtube.com/@one", "One", null, 100)
        )
        database.subscriptionDao().insert(
            SubscriptionEntity("UC2", "https://youtube.com/@two", "Two", null, 200)
        )

        database.feedDao().upsertAll(
            listOf(
                feed("v1", "UC1", "Kotlin coroutines", duration = 900, uploadedAt = now - 2 * DAY, fetchedAt = 10),
                feed("v2", "UC1", "Rust live", duration = 300, uploadedAt = now - DAY, fetchedAt = 20, isLive = true),
                feed("v3", "UC2", "Shorts clip", duration = null, uploadedAt = now - 100 * DAY, fetchedAt = 30, isShort = true)
            )
        )

        database.videoDao().upsert(video("v1", "UC1", "Kotlin coroutines", duration = 900))
        database.videoDao().upsert(video("v2", "UC1", "Rust live"))
        database.historyDao().upsert(
            WatchHistoryEntity("v1", "Kotlin coroutines", "One", null, null, 900_000, 120_000, now - 1000)
        )
        database.historyDao().upsert(
            WatchHistoryEntity("v2", "Rust live", "One", null, null, 300_000, 300_000, now, completedAt = now)
        )

        database.collectionDao().insert(CollectionEntity("c1", "Learning", "track", null, 0, 1))
        database.collectionDao().insert(CollectionEntity("c2", "Watch later", "track", null, 1, 2))
        database.collectionDao().insert(CollectionEntity("c3", "Child", "note", "c1", 2, 3))
        database.collectionDao().insertItem(CollectionItemEntity("c1", "v1", "v1", 0, 100))
        database.collectionDao().insertItem(CollectionItemEntity("c1", "v2", "v2", 1, 200))
        database.collectionDao().insertItem(CollectionItemEntity("c2", "v3", "v3", 0, 300))
        database.collectionDao().upsertField(ItemFieldEntity("c1", "v1", "v1", "finished", "true"))
        database.collectionDao().upsertField(ItemFieldEntity("c1", "v1", "v1", "score", "9"))
        database.collectionDao().upsertField(ItemFieldEntity("c1", "v2", "v2", "finished", "false"))
        database.collectionDao().upsertField(ItemFieldEntity("c1", "v2", "v2", "score", "3"))
    }

    private fun feed(
        id: String,
        channelId: String,
        title: String,
        duration: Long?,
        uploadedAt: Long?,
        fetchedAt: Long,
        isShort: Boolean = false,
        isLive: Boolean = false
    ) = FeedItemEntity(
        videoId = id,
        channelId = channelId,
        channelName = if (channelId == "UC1") "One" else "Two",
        channelUrl = "https://youtube.com/@$channelId",
        title = title,
        url = "https://youtube.com/watch?v=$id",
        thumbnailUrl = null,
        durationSec = duration,
        uploadedAt = uploadedAt,
        viewCount = 1,
        isShort = isShort,
        isLive = isLive,
        fetchedAt = fetchedAt
    )

    private fun video(id: String, channelId: String, title: String, duration: Long = 100) = VideoEntity(
        id = id,
        url = "https://youtube.com/watch?v=$id",
        title = title,
        channelId = channelId,
        channelName = "Channel",
        channelUrl = null,
        channelAvatarUrl = null,
        thumbnailUrl = null,
        durationSec = duration,
        uploadedAt = now,
        viewCount = 1,
        isShort = false,
        isLive = false,
        updatedAt = now
    )

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
