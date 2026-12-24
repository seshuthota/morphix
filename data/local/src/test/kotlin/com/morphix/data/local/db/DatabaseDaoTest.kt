package com.morphix.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ThemeMode
import com.morphix.core.model.VideoQuality
import com.morphix.data.local.WatchSnapshot
import com.morphix.data.local.repo.HistoryRepositoryImpl
import com.morphix.data.local.repo.SearchHistoryRepositoryImpl
import com.morphix.data.local.repo.SettingsRepositoryImpl
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class DatabaseDaoTest {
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
    fun `the version constant matches the schema Room opens`() {
        assertEquals(MorphixDatabase.VERSION, database.openHelper.readableDatabase.version)
    }

    @Test
    fun `subscribing twice keeps one row and the original timestamp`() = runTest {
        val dao = database.subscriptionDao()
        val original = SubscriptionEntity(
            channelId = "UCa",
            url = "https://youtube.com/channel/UCa",
            name = "Alpha",
            avatarUrl = null,
            subscribedAt = 1_000L,
        )

        assertEquals(1L, dao.insert(original))
        assertEquals(-1L, dao.insert(original.copy(name = "Renamed", subscribedAt = 9_999L)))
        assertEquals(1, dao.updateDetails("UCa", original.url, "Renamed", "https://img"))

        val rows = dao.getAll()
        assertEquals(1, rows.size)
        assertEquals("Renamed", rows.single().name)
        assertEquals(1_000L, rows.single().subscribedAt)
        assertEquals("https://img", rows.single().avatarUrl)
        assertTrue(dao.observeIsSubscribed("UCa").first())
        assertFalse(dao.observeIsSubscribed("UCb").first())
    }

    @Test
    fun `history is ordered newest first`() = runTest {
        val dao = database.historyDao()
        dao.upsert(history("a", lastWatchedAt = 100))
        dao.upsert(history("b", lastWatchedAt = 300))
        dao.upsert(history("c", lastWatchedAt = 200))

        assertEquals(listOf("b", "c", "a"), dao.observeAll().first().map { it.videoId })
    }

    @Test
    fun `continue watching filters resumed videos only`() = runTest {
        val dao = database.historyDao()
        dao.upsert(history("barely-started", positionMs = 3_000, durationMs = 100_000))
        dao.upsert(history("live", positionMs = 10_000, durationMs = 0))
        dao.upsert(history("finished", positionMs = 80_000, durationMs = 100_000))
        dao.upsert(history("completed", positionMs = 100_000, durationMs = 100_000, completedAt = 1))
        dao.upsert(history("resume", positionMs = 20_000, durationMs = 100_000, lastWatchedAt = 500))

        val continueWatching = dao.observeContinueWatching().first()

        assertEquals(listOf("resume", "live"), continueWatching.map { it.videoId })
    }

    @Test
    fun `the last position wins, also when the user went back`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        val video = com.morphix.core.model.VideoItem(
            id = "v1",
            url = "https://youtube.com/watch?v=v1",
            title = "Video",
        )

        repository.record(video, positionMs = 60_000, durationMs = 120_000)
        repository.record(video, positionMs = 30_500, durationMs = 120_000)
        assertEquals(30_500L, repository.getPosition("v1"))

        repository.record(video, positionMs = 1_000, durationMs = 120_000)
        assertEquals(1_000L, repository.getPosition("v1"))
    }

    @Test
    fun `playing a video keeps what was known about it`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        val listed = com.morphix.core.model.VideoItem(id = "v1", url = "u", title = "Old", uploadedAt = 5, viewCount = 900)
        repository.record(listed, positionMs = 1, durationMs = 10_000)
        repository.record(listed.copy(title = "New", uploadedAt = null, viewCount = null), positionMs = 2, durationMs = 10_000)
        val kept = database.videoDao().find("v1")!!
        assertEquals(listOf<Any?>("New", 5L, 900L), listOf(kept.title, kept.uploadedAt, kept.viewCount))
    }

    @Test
    fun `a video watched to the end resumes from the start`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        val video = com.morphix.core.model.VideoItem(id = "v1", url = "u", title = "Video")

        repository.record(video, positionMs = 100_000, durationMs = 100_000, completed = true)
        assertEquals(0L, repository.getPosition("v1"))
        // Completed at 90 % but left at 95 %: that exact spot is kept.
        repository.record(video, positionMs = 95_000, durationMs = 200_000)
        assertEquals(95_000L, repository.getPosition("v1"))
        assertNull(repository.getPosition("missing"))
    }

    @Test
    fun `completion is set at ninety percent and survives later progress`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        val video = com.morphix.core.model.VideoItem(
            id = "v1",
            url = "https://youtube.com/watch?v=v1",
            title = "Video",
        )

        repository.record(video, positionMs = 89_000, durationMs = 100_000)
        assertNull(database.historyDao().find("v1")!!.completedAt)

        repository.record(video, positionMs = 90_000, durationMs = 100_000)
        val completed = database.historyDao().find("v1")!!
        assertNotNull(completed.completedAt)
        assertTrue(!completed.toModel().isUnfinished)
        assertTrue(repository.continueWatching.first().none { it.videoId == "v1" })

        repository.record(video, positionMs = 1_000, durationMs = 100_000)
        assertNotNull(database.historyDao().find("v1")!!.completedAt)
    }

    @Test
    fun `an ended video is stored at its duration and marked completed`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        val video = com.morphix.core.model.VideoItem(
            id = "v2",
            url = "https://youtube.com/watch?v=v2",
            title = "Video",
        )

        repository.record(video, positionMs = 0, durationMs = 120_000, completed = true)

        val row = database.historyDao().find("v2")!!
        assertEquals(120_000L, row.positionMs)
        assertNotNull(row.completedAt)
    }

    @Test
    fun `markCompleted only succeeds for an existing history row`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        repository.record(
            com.morphix.core.model.VideoItem("v3", "url", "Video"),
            positionMs = 10_000,
            durationMs = 100_000,
        )

        assertTrue(repository.markCompleted("v3"))
        val row = database.historyDao().find("v3")!!
        assertNotNull(row.completedAt)
        assertEquals(100_000L, row.positionMs)

        assertFalse(repository.markCompleted("never-watched"))
        assertTrue(repository.markNotCompleted("v3"))
        assertEquals(WatchSnapshot(0, 100_000, null), repository.watchStates(listOf("v3"))["v3"])
        assertTrue(repository.markCompleted("v3"))
        val states = repository.watchStates(listOf("v3"))
        assertEquals(100_000L, states["v3"]!!.positionMs)
    }

    @Test
    fun `recording history upserts video metadata`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        repository.record(
            com.morphix.core.model.VideoItem(
                id = "v4",
                url = "https://youtube.com/watch?v=v4",
                title = "Metadata",
                channelId = "UC4",
                channelName = "Channel",
                durationSec = 42,
            ),
            positionMs = 1_000,
            durationMs = 42_000,
        )

        val video = database.videoDao().find("v4")!!
        assertEquals("Metadata", video.title)
        assertEquals("UC4", video.channelId)
        assertEquals(42L, video.durationSec)
    }

    @Test
    fun `clearing history clears watched spans and part progress`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        database.collectionDao().insert(CollectionEntity("c", "Moments", null, null, 0, 1))
        database.collectionDao().insertItem(
            CollectionItemEntity(
                collectionId = "c",
                itemId = "v1@1000",
                videoId = "v1",
                position = 0,
                addedAt = 1,
                startMs = 1_000,
                doneAt = 9,
                watchedMs = 800,
            ),
        )
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO watched_spans (videoId, startMs, endMs) VALUES ('v1', 0, 800)",
        )
        repository.record(
            com.morphix.core.model.VideoItem(id = "v1", url = "u", title = "Video"),
            positionMs = 1_000,
            durationMs = 10_000,
        )

        repository.delete("v1")

        assertNull(database.historyDao().find("v1"))
        val cleared = database.collectionDao().items("c").single()
        assertEquals(0L, cleared.watchedMs)
        assertNull(cleared.doneAt)
        assertSpanCount(0)

        database.collectionDao().insertItem(
            CollectionItemEntity(
                collectionId = "c",
                itemId = "v2@0",
                videoId = "v2",
                position = 1,
                addedAt = 2,
                startMs = 0,
                doneAt = 3,
                watchedMs = 50,
            ),
        )
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO watched_spans (videoId, startMs, endMs) VALUES ('v2', 0, 50)",
        )
        repository.record(
            com.morphix.core.model.VideoItem(id = "v2", url = "u", title = "Two"),
            positionMs = 1_000,
            durationMs = 10_000,
        )

        repository.clear()

        assertNull(database.historyDao().find("v2"))
        val both = database.collectionDao().items("c").associate { it.videoId to it }
        assertEquals(0L, both.getValue("v1").watchedMs)
        assertEquals(0L, both.getValue("v2").watchedMs)
        assertNull(both.getValue("v2").doneAt)
        assertSpanCount(0)
    }

    @Test
    fun `watch time adds up per day, keeps its channel and goes with the history`() = runTest {
        val repository = HistoryRepositoryImpl(database, database.historyDao(), database.videoDao())
        val dao = database.historyDao()
        repository.addWatchTime("v1", 10, 1_000)
        assertNull(dao.watchTime(10, "v1")?.channelName)
        val video = com.morphix.core.model.VideoItem(id = "v1", url = "u", title = "Video", channelId = "UC1", channelName = "One")
        repository.record(video, positionMs = 1_000, durationMs = 10_000)
        repository.addWatchTime("v1", 10, 2_000)
        repository.addWatchTime("v1", 11, 500)
        repository.addWatchTime("v2", 11, 700)

        assertEquals(3_000L, dao.watchTime(10, "v1")?.playedMs)
        assertEquals("UC1" to "One", dao.watchTime(10, "v1")?.let { it.channelId to it.channelName })
        assertEquals(500L, dao.watchTime(11, "v1")?.playedMs)

        repository.delete("v1")
        assertNull(dao.watchTime(10, "v1"))
        assertNull(dao.watchTime(11, "v1"))
        assertEquals(700L, dao.watchTime(11, "v2")?.playedMs)
        repository.clear()
        assertNull(dao.watchTime(11, "v2"))
    }

    private fun assertSpanCount(expected: Int) {
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM watched_spans").use { cursor ->
            cursor.moveToFirst()
            assertEquals(expected, cursor.getInt(0))
        }
    }

    @Test
    fun `settings round trip and fall back to defaults when malformed`() = runTest {
        val repository = SettingsRepositoryImpl(database, database.settingsDao())

        repository.set(AppSettings(themeMode = ThemeMode.Dark, dynamicColor = false))
        var stored = repository.settings.first()
        assertEquals(ThemeMode.Dark, stored.themeMode)
        assertFalse(stored.dynamicColor)

        repository.update { it.copy(wifiQuality = VideoQuality.P1080) }
        stored = repository.settings.first()
        assertEquals(VideoQuality.P1080, stored.wifiQuality)
        assertEquals(ThemeMode.Dark, stored.themeMode)

        database.settingsDao().put(SettingsEntity(SettingsKeys.APP_SETTINGS, "{broken"))
        assertEquals(AppSettings(), repository.settings.first())
    }

    @Test
    fun `search history trims to twenty newest entries`() = runTest {
        val dao = database.searchHistoryDao()
        (1..25).forEach { dao.upsert(SearchHistoryEntity("query$it", it.toLong())) }

        dao.trim(20)

        val recent = dao.observeRecent(20).first()
        assertEquals(20, recent.size)
        assertEquals("query25", recent.first())
        assertEquals("query6", recent.last())
    }

    @Test
    fun `search repository ignores blank queries`() = runTest {
        val repository = SearchHistoryRepositoryImpl(database, database.searchHistoryDao())

        repository.add("  ")
        assertTrue(repository.recent.first().isEmpty())

        repository.add("  kotlin  ")
        assertEquals(listOf("kotlin"), repository.recent.first())

        repository.delete("kotlin")
        assertTrue(repository.recent.first().isEmpty())
    }

    @Test
    fun `feed items are ordered with undated rows last`() = runTest {
        val dao = database.feedDao()
        dao.upsertAll(
            listOf(
                feed("old", uploadedAt = 100, fetchedAt = 100),
                feed("undated", uploadedAt = null, fetchedAt = 500),
                feed("new", uploadedAt = 300, fetchedAt = 300),
            ),
        )

        assertEquals(
            listOf("new", "old", "undated"),
            dao.observeAll().first().map { it.videoId },
        )
        assertEquals(500L, dao.observeLastFetchedAt().first())
        assertEquals(3, dao.count())
    }

    @Test
    fun `feed errors do not overwrite the last successful fetch`() = runTest {
        val dao = database.feedDao()
        dao.insertMeta(FeedMetaEntity("UCa", lastFetchedAt = 0, lastError = null))

        dao.markError("UCa", "boom")
        assertEquals(0L, dao.allMeta().single().lastFetchedAt)
        assertEquals("boom", dao.allMeta().single().lastError)

        dao.markFetched("UCa", 5_000L)
        assertNull(dao.allMeta().single().lastError)
        assertEquals(5_000L, dao.lastSuccessfulFetchAt())
    }

    private fun history(
        videoId: String,
        positionMs: Long = 10_000,
        durationMs: Long = 100_000,
        lastWatchedAt: Long = 100,
        completedAt: Long? = null,
    ) = WatchHistoryEntity(
        videoId = videoId,
        title = videoId,
        channelName = null,
        channelUrl = null,
        thumbnailUrl = null,
        durationMs = durationMs,
        positionMs = positionMs,
        lastWatchedAt = lastWatchedAt,
        completedAt = completedAt,
    )

    private fun feed(videoId: String, uploadedAt: Long?, fetchedAt: Long) = FeedItemEntity(
        videoId = videoId,
        channelId = "UCa",
        channelName = "Alpha",
        channelUrl = "https://youtube.com/@alpha",
        title = videoId,
        url = "https://youtube.com/watch?v=$videoId",
        thumbnailUrl = null,
        durationSec = 60,
        uploadedAt = uploadedAt,
        viewCount = null,
        isShort = false,
        fetchedAt = fetchedAt,
    )
}
