package com.morphix.core.kernel

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.ArrangedItem
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.LiveParams
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Part
import com.morphix.core.api.PartSpec
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.RuleMatch
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.UiCommand
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import com.morphix.core.model.AppSettings
import com.morphix.core.model.BuiltInCollections
import com.morphix.core.model.Chapter
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.data.local.WatchSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MorphixKernelTest {

    @Test
    fun `remote post-filter stops after three provider pages and continues with the cursor`() = runTest {
        val source = FakeVideoSource(
            searchPages = listOf(
                listOf(testVideo("nope1"), testVideo("nope2")),
                listOf(testVideo("nope3"), testVideo("nope4")),
                listOf(testVideo("nope5"), testVideo("nope6")),
                listOf(testVideo("match")),
            ),
        )
        val kernel = testKernel(videoSource = source)
        val query = Query(
            source = Sources.SEARCH,
            params = mapOf("text" to "anything"),
            filters = VideoFilters(titleContainsAny = listOf("match")),
            limit = 5,
        )

        val first = data(kernel.observe(query).first { it !is QueryState.Loading })
        assertTrue(first.rows.isEmpty())
        assertNotNull(first.cursor)
        assertEquals(3, source.pagesFetched)

        val next = kernel.loadMore(query, first.cursor!!)
        assertTrue(next is PageResult.Page)
        assertEquals(listOf("match"), (next as PageResult.Page).rows.map { it.videoIds() })
        assertEquals(4, source.pagesFetched)
    }

    @Test
    fun `an unknown remote value fails an active filter`() = runTest {
        val source = FakeVideoSource(
            searchPages = listOf(listOf(testVideo("unknown", durationSec = null))),
        )
        val kernel = testKernel(videoSource = source)
        val query = Query(
            source = Sources.SEARCH,
            params = mapOf("text" to "x"),
            filters = VideoFilters(durationMinSec = 10),
        )
        assertTrue(data(kernel.observe(query).first { it !is QueryState.Loading }).rows.isEmpty())
    }

    @Test
    fun `trending is a remote source with rows`() = runTest {
        val source = FakeVideoSource().apply {
            trendingVideos = listOf(testVideo("t1").item, testVideo("t2").item)
        }
        val kernel = testKernel(videoSource = source)
        val state = data(
            kernel.observe(Query(Sources.TRENDING, limit = 50)).first { it !is QueryState.Loading },
        )
        assertEquals(listOf("t1", "t2"), state.rows.map { it.videoIds() })
        assertEquals(null, source.trendingCategory)
    }

    @Test
    fun `trending passes its category to the source`() = runTest {
        val source = FakeVideoSource().apply { trendingVideos = listOf(testVideo("m1").item) }
        val kernel = testKernel(videoSource = source)
        val query = Query(Sources.TRENDING, params = mapOf("category" to "music"), limit = 50)
        data(kernel.observe(query).first { it !is QueryState.Loading })
        assertEquals("music", source.trendingCategory)
    }

    @Test
    fun `recommended uses recent history, removes watched videos and de-duplicates`() = runTest {
        val history = FakeHistoryRepository()
        history.historyFlow.value = listOf(
            com.morphix.core.model.HistoryEntry("seed", "Seed"),
            com.morphix.core.model.HistoryEntry("older", "Older"),
        )
        val source = FakeVideoSource().apply {
            relatedVideos = listOf(
                testVideo("r1").item,
                testVideo("seed").item,
                testVideo("r2").item,
                testVideo("r1").item,
            )
        }
        val kernel = testKernel(videoSource = source, history = history)
        val rows = data(
            kernel.observe(Query(Sources.RECOMMENDED, limit = 50)).first { it !is QueryState.Loading },
        ).rows.map { it.videoIds() }
        assertEquals(listOf("r1", "r2"), rows)
    }

    @Test
    fun `For you shows the saved list first and offers the new one`() = runTest {
        val history = FakeHistoryRepository()
        history.historyFlow.value = listOf(com.morphix.core.model.HistoryEntry("seed", "Seed"))
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("fresh").item) }
        val cache = FakeRelatedCacheRepository().apply {
            lastFeed = listOf(testVideo("old1").item, testVideo("seed").item, testVideo("old2").item)
        }
        val kernel = testKernel(videoSource = source, history = history, relatedCache = cache)

        val states = kernel.observe(Query(Sources.RECOMMENDED, limit = 50)).take(2).toList()
        // The saved list, without what has been watched since, and no loading state first.
        assertEquals(listOf("old1", "old2"), data(states[0]).rows.map { it.videoIds() })
        assertFalse(data(states[0]).held)
        assertTrue("marked as last time's list", data(states[0]).saved)
        assertTrue(data(states[1]).held)
        assertTrue("fresh" in data(states[1]).rows.map { it.videoIds() })
        assertTrue(cache.lastFeed.any { it.id == "fresh" })
    }

    @Test
    fun `recommended reloads after a new video is watched`() = runTest {
        val history = FakeHistoryRepository()
        history.historyFlow.value = listOf(com.morphix.core.model.HistoryEntry("seed", "Seed"))
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val kernel = testKernel(videoSource = source, history = history)
        val results = kernel.observe(Query(Sources.RECOMMENDED, limit = 50))
            .filterIsInstance<QueryState.Data>()
            .onEach {
                if (history.historyFlow.value.size == 1) {
                    source.relatedVideos = listOf(testVideo("r2").item)
                    history.historyFlow.value = listOf(
                        com.morphix.core.model.HistoryEntry("next", "Next"),
                        com.morphix.core.model.HistoryEntry("seed", "Seed"),
                    )
                }
            }
            .take(2)
            .toList()
        // The new video's related list joins in; the earlier seed's (now cached) list still counts.
        // Near-equal videos may swap places from day to day, so only membership is fixed here.
        assertEquals(listOf(setOf("r1"), setOf("r2", "r1")), results.map { state -> state.rows.map { it.videoIds() }.toSet() })
        assertEquals("each seed is extracted once; the cache serves repeats", 2, source.detailCalls)
    }

    @Test
    fun `not interested removes a video from for you at once`() = runTest {
        val history = FakeHistoryRepository()
        history.historyFlow.value = listOf(com.morphix.core.model.HistoryEntry("seed", "Seed"))
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item, testVideo("r2").item) }
        val kernel = testKernel(videoSource = source, history = history)
        val results = kernel.observe(Query(Sources.RECOMMENDED, limit = 50))
            .filterIsInstance<QueryState.Data>()
            .onEach { state ->
                if (state.rows.size == 2) kernel.perform(Action.RecommendationsNotInterested("r1"))
            }
            .take(2)
            .toList()
        assertEquals(listOf(setOf("r1", "r2"), setOf("r2")), results.map { state -> state.rows.map { it.videoIds() }.toSet() })
    }

    @Test
    fun `undo brings a dismissed video and a hidden channel back`() = runTest {
        val feedback = FakeFeedbackRepository()
        val kernel = testKernel(feedback = feedback)
        kernel.perform(Action.RecommendationsNotInterested("v1"))
        kernel.perform(Action.RecommendationsHideChannel("UC1", "Chan"))
        assertEquals(setOf("v1"), feedback.state.value.notInterested)
        assertEquals(setOf("UC1"), feedback.state.value.hiddenChannels)
        kernel.perform(Action.RecommendationsUndoNotInterested("v1"))
        kernel.perform(Action.RecommendationsShowChannel("UC1"))
        assertEquals(emptySet<String>(), feedback.state.value.notInterested)
        assertEquals(emptySet<String>(), feedback.state.value.hiddenChannels)
    }

    @Test
    fun `play next goes first, add goes last, and a repeat add changes nothing`() = runTest {
        val playback = FakePlaybackController()
        playback.emit(PlaybackInfo(videoId = "v0", isPlaying = true))
        val queue = com.morphix.media.PlaybackQueue()
        val kernel = testKernel(playback = playback, queue = queue)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.QueueAdd("a")))
        kernel.perform(Action.QueueAdd("b"))
        kernel.perform(Action.QueuePlayNext("c"))
        kernel.perform(Action.QueueAdd("a"))
        assertEquals(listOf("c", "a", "b"), queue.items.value.map { it.id })

        kernel.perform(Action.QueuePlayNext("b"))
        assertEquals(listOf("b", "c", "a"), queue.items.value.map { it.id })
        kernel.perform(Action.QueueRemove("c"))
        assertEquals(listOf("b", "a"), queue.items.value.map { it.id })
        assertEquals(ActionResult.Ok(), kernel.perform(Action.QueueMove("a", 0)))
        assertEquals(listOf("a", "b"), queue.items.value.map { it.id })
        kernel.perform(Action.QueueMove("a", 1))
        assertEquals(listOf("b", "a"), queue.items.value.map { it.id })
        assertEquals("not_queued", (kernel.perform(Action.QueueMove("zz", 0)) as ActionResult.Rejected).code)

        val playing = kernel.perform(Action.QueueAdd("v0"))
        assertEquals(RejectCodes.INVALID_ARGUMENT, (playing as ActionResult.Rejected).code)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.QueueSkip))
        assertEquals(listOf("b"), playback.played)
        kernel.perform(Action.QueueClear)
        assertTrue(queue.items.value.isEmpty())
        assertEquals(RejectCodes.NO_NEXT, (kernel.perform(Action.QueueSkip) as ActionResult.Rejected).code)
    }

    @Test
    fun `a queued video plays when the current one ends and autoplay steps aside`() = runTest {
        val playback = FakePlaybackController()
        val queue = com.morphix.media.PlaybackQueue()
        val source = FakeVideoSource()
        val kernel = testKernel(playback = playback, queue = queue, videoSource = source)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)

        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 100_000, positionMs = 50_000, isPlaying = true))
        kernel.perform(Action.QueueAdd("q1"))
        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 100_000, positionMs = 100_000, isEnded = true))
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("q1"), playback.played)
        assertTrue(queue.items.value.isEmpty())
        // The completion workflows run after this; their autoplay must not replace the queued video.
        val related = kernel.perform(Action.PlayRelated("v1"))
        assertEquals(RejectCodes.NO_NEXT, (related as ActionResult.Rejected).code)
        assertEquals(listOf("q1"), playback.played)

        // Once the queued video ends with an empty queue, autoplay is back in charge.
        playback.emit(PlaybackInfo(videoId = "q1", durationMs = 100_000, positionMs = 100_000, isEnded = true))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("q1"), playback.played)
        assertTrue(kernel.perform(Action.PlayNextInCollection("missing")) is ActionResult.Rejected)
        val guard = kernel.perform(Action.PlayRelated("q1")) as? ActionResult.Rejected
        assertTrue(guard == null || guard.message != "the queue plays next")
        kernelScope.cancel()
    }

    @Test
    fun `recommended rows carry a why-this reason`() = runTest {
        val history = FakeHistoryRepository().apply {
            historyFlow.value = listOf(
                HistoryEntry(
                    videoId = "seed",
                    title = "A seed video",
                    durationMs = 600_000,
                    positionMs = 600_000,
                    lastWatchedAt = System.currentTimeMillis() - 60_000,
                    completedAt = 1,
                ),
            )
        }
        val source = FakeVideoSource().apply { relatedVideos = listOf(testVideo("r1").item) }
        val kernel = testKernel(history = history, videoSource = source)
        val state = kernel.observe(Query(Sources.RECOMMENDED, limit = 10)).first { it is QueryState.Data }
        val row = (state as QueryState.Data).rows.filterIsInstance<Row.Video>().first { it.id == "r1" }
        assertEquals("Because you watched A seed video", row.reason)
    }

    @Test
    fun `the sleep timer end-of-video mode stops the queue and consumes itself`() = runTest {
        val playback = FakePlaybackController()
        val queue = com.morphix.media.PlaybackQueue()
        val timer = com.morphix.media.SleepTimer(playback, this, tickMs = 1_000L)
        val kernel = testKernel(playback = playback, queue = queue, sleepTimer = timer)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)

        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 100_000, positionMs = 50_000, isPlaying = true))
        kernel.perform(Action.QueueAdd("q1"))
        timer.startEndOfItem()

        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 100_000, positionMs = 100_000, isEnded = true))
        testScheduler.advanceUntilIdle()

        assertTrue(playback.played.isEmpty())
        assertEquals(listOf("q1"), queue.items.value.map { it.id })
        assertFalse(timer.state.value.active)
        kernelScope.cancel()
    }

    @Test
    fun `player and download actions are callable through the kernel`() = runTest {
        val playback = FakePlaybackController()
        val timer = com.morphix.media.SleepTimer(playback, this, tickMs = 1_000L)
        val downloads = FakeVideoDownloads()
        val settings = FakeSettingsRepository()
        val kernel = testKernel(playback = playback, sleepTimer = timer, downloads = downloads, settings = settings)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayerSleep(30)))
        assertEquals(com.morphix.media.SleepTimer.Mode.Countdown, timer.state.value.mode)
        assertEquals(30, timer.state.value.minutes)
        assertTrue(kernel.perform(Action.PlayerSleep(0)) is ActionResult.Rejected)
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayerCancelSleep))
        assertFalse(timer.state.value.active)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayerAudioOnly(true)))
        assertTrue(playback.audioOnly)

        playback.emit(PlaybackInfo(videoId = "v1"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.DownloadSave()))
        assertTrue(downloads.isSaved("v1"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.DownloadRemove("v1")))
        assertFalse(downloads.isSaved("v1"))
        assertTrue(kernel.perform(Action.DownloadSave("")) is ActionResult.Rejected)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.SettingsSet("sponsorBlock", true)))
        assertTrue(settings.settings.first().sponsorBlock)
        assertTrue(kernel.perform(Action.SettingsSet("nope", true)) is ActionResult.Rejected)
    }

    @Test
    fun `remote rows are enriched with watch state`() = runTest {
        val history = FakeHistoryRepository()
        history.states["v1"] = WatchSnapshot(positionMs = 20_000, durationMs = 100_000, completedAt = null)
        history.states["v2"] = WatchSnapshot(positionMs = 100_000, durationMs = 100_000, completedAt = 5)
        val source = FakeVideoSource(
            searchPages = listOf(listOf(testVideo("v1"), testVideo("v2"), testVideo("v3"))),
        )
        val kernel = testKernel(videoSource = source, history = history)

        val rows = data(
            kernel.observe(Query(Sources.SEARCH, params = mapOf("text" to "x"), limit = 50))
                .first { it !is QueryState.Loading },
        ).rows.filterIsInstance<Row.Video>()

        assertEquals(WatchState.InProgress, rows.single { it.id == "v1" }.watchState)
        assertEquals(WatchState.Completed, rows.single { it.id == "v2" }.watchState)
        assertEquals(WatchState.Unwatched, rows.single { it.id == "v3" }.watchState)
    }

    @Test
    fun `sorting a remote source is rejected`() = runTest {
        val kernel = testKernel()
        val state = kernel.observe(
            Query(
                source = Sources.SEARCH,
                params = mapOf("text" to "x"),
                sort = SortSpec("uploadedAt"),
            ),
        ).first()
        assertTrue(state is QueryState.Failed)
    }

    @Test
    fun `a cursor is evicted after thirty two cached queries`() = runTest {
        val source = FakeVideoSource(
            searchPages = listOf(listOf(testVideo("first")), listOf(testVideo("second"))),
        )
        val kernel = testKernel(videoSource = source)
        var firstCursor: String? = null
        var firstQuery: Query? = null

        repeat(33) { index ->
            val query = Query(
                source = Sources.SEARCH,
                params = mapOf("text" to "query$index"),
                limit = 1,
            )
            val data = data(kernel.observe(query).first { it !is QueryState.Loading })
            assertNotNull(data.cursor)
            if (index == 0) {
                firstCursor = data.cursor
                firstQuery = query
            }
        }

        val failure = kernel.loadMore(firstQuery!!, firstCursor!!)
        assertTrue(failure is PageResult.Failed)
        assertEquals(PageFailureCodes.EXPIRED, (failure as PageResult.Failed).code)
    }

    @Test
    fun `local sources never page and reject a cursor`() = runTest {
        val kernel = testKernel()
        val result = kernel.loadMore(Query(source = Sources.FEED), "anything")
        assertTrue(result is PageResult.Failed)
        assertEquals(PageFailureCodes.INVALID_QUERY, (result as PageResult.Failed).code)
    }

    @Test
    fun `collection create returns the generated id`() = runTest {
        val collections = FakeCollectionRepository()
        val kernel = testKernel(collections = collections)
        val result = kernel.perform(Action.CollectionCreate(name = "Generated"))
        assertEquals(ActionResult.Ok(createdId = "col1"), result)
        assertTrue(collections.exists("col1"))
    }

    @Test
    fun `progress thresholds fire once per video`() = runTest {
        val playback = FakePlaybackController()
        val kernel = testKernel(playback = playback)
        val events = mutableListOf<AppEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.events.collect { events += it }
        }
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)

        listOf(10_000L, 25_000L, 26_000L, 50_000L, 51_000L, 75_000L, 90_000L, 95_000L)
            .forEach { position ->
                playback.emit(
                    PlaybackInfo(
                        videoId = "v1",
                        durationMs = 100_000,
                        positionMs = position,
                        isPlaying = true,
                    ),
                )
                testScheduler.advanceUntilIdle()
            }

        assertEquals(
            listOf(25, 50, 75, 90),
            events.filterIsInstance<AppEvent.PlaybackProgress>().map { it.percent },
        )
        assertEquals(1, events.filterIsInstance<AppEvent.PlaybackStarted>().size)
        kernelScope.cancel()
    }

    @Test
    fun `history is recorded with no UI attached and completion is preserved`() = runTest {
        val playback = FakePlaybackController()
        val history = FakeHistoryRepository()
        val kernel = testKernel(playback = playback, history = history)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)

        playback.emit(
            PlaybackInfo(
                videoId = "v1",
                title = "A video",
                channelId = "UC1",
                durationMs = 100_000,
                positionMs = 6_000,
                isPlaying = true,
                isShort = true,
            ),
        )
        testScheduler.advanceUntilIdle()
        assertEquals(1, history.records.size)
        assertTrue(history.records.last().video.isShort)
        assertEquals(6_000L, history.records.last().positionMs)
        assertFalse(history.records.last().completed)
        assertEquals("UC1", history.records.last().video.channelId)

        Thread.sleep(600)
        playback.emit(
            PlaybackInfo(
                videoId = "v1",
                title = "A video",
                durationMs = 100_000,
                positionMs = 100_000,
                isEnded = true,
                isPlaying = false,
            ),
        )
        testScheduler.advanceUntilIdle()
        assertEquals(2, history.records.size)
        assertTrue(history.records.last().completed)
        kernelScope.cancel()
    }

    @Test
    fun `paused history writes nothing until it is turned back on`() = runTest {
        val playback = FakePlaybackController()
        val history = FakeHistoryRepository()
        val settings = FakeSettingsRepository()
        settings.set(AppSettings(pauseHistory = true))
        val kernel = testKernel(playback = playback, history = history, settings = settings)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)

        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 600_000, positionMs = 6_000, isPlaying = true))
        playback.departed.emit(PlaybackInfo(videoId = "v1", title = "A", durationMs = 600_000, positionMs = 243_217))
        testScheduler.advanceUntilIdle()
        assertTrue(history.records.isEmpty())

        settings.set(AppSettings(pauseHistory = false))
        playback.emit(PlaybackInfo(videoId = "v2", durationMs = 600_000, positionMs = 6_000, isPlaying = true))
        testScheduler.advanceUntilIdle()
        assertEquals(1, history.records.size)
        assertEquals("v2", history.records.single().video.id)
        kernelScope.cancel()
    }

    @Test
    fun `the exact spot is saved when a video is left and loading is never saved`() = runTest {
        val playback = FakePlaybackController()
        val history = FakeHistoryRepository()
        val kernel = testKernel(playback = playback, history = history)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)

        // Loading a video that resumes at 4:00: the player still says 0:01.5 and is buffering.
        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 600_000, positionMs = 1_500, isBuffering = true))
        testScheduler.advanceUntilIdle()
        assertTrue(history.records.isEmpty())

        // Left at 4:03.217 for another video: that exact position is stored.
        playback.departed.emit(PlaybackInfo(videoId = "v1", title = "A", durationMs = 600_000, positionMs = 243_217))
        testScheduler.advanceUntilIdle()
        assertEquals(243_217L, history.records.single().positionMs)
        assertFalse(history.records.single().completed)
        kernelScope.cancel()
    }

    @Test
    fun `completion carries the collection and autoplay is left to workflows`() = runTest {
        val playback = FakePlaybackController()
        val collections = FakeCollectionRepository()
        val collectionId = collections.create("Track", "course", null, null, null)
        collections.addItem(collectionId, "v1")
        val kernel = testKernel(playback = playback, collections = collections)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val events = mutableListOf<AppEvent>()
        val collector = kernelScope.launch { kernel.events.collect { events += it } }
        kernel.start(kernelScope)

        playback.emit(
            PlaybackInfo(
                videoId = "v1",
                durationMs = 100_000,
                positionMs = 100_000,
                isEnded = true,
            ),
        )
        testScheduler.advanceUntilIdle()

        val completed = events.filterIsInstance<AppEvent.PlaybackCompleted>().single()
        assertEquals("v1", completed.videoId)
        assertEquals(collectionId, completed.collectionId)
        assertEquals("course", completed.collectionType)
        assertTrue(playback.played.isEmpty())
        collector.cancel()
        kernelScope.cancel()
    }

    /** Plays through [infos] and returns the events the kernel sent. */
    private fun TestScope.eventsOf(
        playback: FakePlaybackController,
        collections: FakeCollectionRepository = FakeCollectionRepository(),
        vararg infos: PlaybackInfo,
    ): List<AppEvent> {
        val kernel = testKernel(playback = playback, collections = collections)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val events = mutableListOf<AppEvent>()
        kernelScope.launch { kernel.events.collect { events += it } }
        kernel.start(kernelScope)
        infos.forEach { playback.emit(it) }
        testScheduler.advanceUntilIdle()
        kernelScope.cancel()
        return events
    }

    private fun at(videoId: String?, percent: Int, ended: Boolean = false) =
        PlaybackInfo(videoId = videoId, durationMs = 100_000, positionMs = percent * 1_000L, isPlaying = !ended, isEnded = ended)

    @Test
    fun `leaving a video after 90 percent finishes it and leaving earlier does not`() = runTest {
        val collections = FakeCollectionRepository()
        val inbox = collections.create("Watch later", null, null, null, null)
        collections.addItem(inbox, "v1")
        val events = eventsOf(FakePlaybackController(), collections, at("v1", 50), at("v1", 93), at("v2", 0), at("v2", 80), at(null, 0))

        assertEquals(listOf("v1" to inbox), events.filterIsInstance<AppEvent.VideoFinished>().map { it.videoId to it.collectionId })
        val order = events.filter { it is AppEvent.VideoFinished || it is AppEvent.PlaybackStarted }
        assertEquals(
            listOf("v1", "v1", "v2"),
            order.map {
                (it as? AppEvent.VideoFinished)?.videoId
                    ?: (it as AppEvent.PlaybackStarted).videoId
            }
        )
        assertTrue(events.none { it is AppEvent.PlaybackCompleted })
    }

    @Test
    fun `a video still playing past 90 percent is not finished yet and one that ends is finished once`() = runTest {
        assertTrue(eventsOf(FakePlaybackController(), infos = arrayOf(at("v1", 95))).none { it is AppEvent.VideoFinished })

        val events =
            eventsOf(FakePlaybackController(), infos = arrayOf(at("v1", 95), at("v1", 100, ended = true), at("v2", 0), at(null, 0)))
        assertEquals("v1", events.filterIsInstance<AppEvent.VideoFinished>().single().videoId)
        val completed = events.indexOfFirst { it is AppEvent.PlaybackCompleted }
        assertTrue(completed in 0 until events.indexOfFirst { it is AppEvent.VideoFinished })
    }

    @Test
    fun `leaving a video early is a skip, counted per channel, and paused history counts nothing`() = runTest {
        val now = System.currentTimeMillis()
        fun entry(id: String, channel: String, position: Long, completedAt: Long? = null) = HistoryEntry(
            videoId = id,
            title = id,
            channelName = channel,
            durationMs = 600_000,
            positionMs = position,
            lastWatchedAt = now,
            completedAt = completedAt,
        )
        val history = FakeHistoryRepository().apply {
            historyFlow.value = listOf(
                entry("a1", "Loud", 5_000),
                entry("a2", "Loud", 200_000),
                entry("a3", "Loud", 5_000, now),
                entry("b1", "Calm", 5_000),
            )
        }
        suspend fun skips(settings: AppSettings = AppSettings()): List<AppEvent.VideoSkipped> {
            val playback = FakePlaybackController()
            val kernel = testKernel(playback = playback, history = history, settings = FakeSettingsRepository(settings))
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
            val events = mutableListOf<AppEvent>()
            scope.launch { kernel.events.collect { events += it } }
            kernel.start(scope)
            fun info(id: String, position: Long, playing: Boolean = true) = PlaybackInfo(
                videoId = id,
                durationMs = 600_000,
                positionMs = position,
                isPlaying = playing,
                channelId = "UCloud",
                channelName = "Loud",
            )
            // Skipped, watched for more than a minute, and one that never started.
            listOf(info("v1", 10_000), info("v2", 0), info("v2", 61_000), info("v3", 0, playing = false), info("v4", 0))
                .forEach { playback.emit(it) }
            testScheduler.advanceUntilIdle()
            scope.cancel()
            return events.filterIsInstance<AppEvent.VideoSkipped>()
        }
        val skip = skips().single()
        assertEquals("v1", skip.videoId)
        assertEquals("UCloud", skip.channelId)
        assertEquals("a1 and v1; not the half watched or the finished one", 2, skip.count)
        assertTrue(skips(AppSettings(pauseHistory = true)).isEmpty())
    }

    @Test
    fun `an upload becomes an event and notify shows it unless notifications are off`() = runTest {
        val feed = FakeFeedRepository()
        val notifier = FakeNotifier()
        val kernel = testKernel(feed = feed, notifier = notifier)
        val events = mutableListOf<AppEvent>()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        scope.launch { kernel.events.collect { events += it } }
        kernel.start(scope)
        feed.newUploads.emit(listOf(testVideo("n1").item))
        val upload = events.filterIsInstance<AppEvent.ChannelUploaded>().single()
        assertEquals(listOf("n1", "UCn1", "Channel n1"), listOf(upload.videoId, upload.channelId, upload.channelName))
        assertTrue("workflows can ask about it", kernel.videoMatches("n1", RuleMatch(channels = listOf("Channel n1"))))

        assertEquals(ActionResult.Ok(), kernel.perform(Action.Notify("New", "Channel n1", "n1")))
        assertEquals(Triple("New", "Channel n1", "n1"), notifier.shown.single())
        notifier.allowed = false
        assertTrue(kernel.perform(Action.Notify("New")) is ActionResult.Rejected)
        scope.cancel()
    }

    @Test
    fun `watching a video again finishes it again`() = runTest {
        val events = eventsOf(
            FakePlaybackController(),
            infos = arrayOf(at("v1", 100, ended = true), at("v1", 0), at("v1", 95), at(null, 0)),
        )
        assertEquals(2, events.count { it is AppEvent.VideoFinished })
    }

    @Test
    fun `the next video of a collection is kept when the ended one is taken out first`() = runTest {
        val playback = FakePlaybackController()
        val collections = FakeCollectionRepository()
        val inbox = collections.create("Watch later", null, null, null, null)
        listOf("v1", "v2", "v3").forEach { collections.addItem(inbox, it) }
        val kernel = testKernel(playback = playback, collections = collections)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)
        playback.emit(at("v2", 100, ended = true))
        testScheduler.advanceUntilIdle()

        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionRemoveItem(inbox, "v2")))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayNextInCollection(inbox)))
        assertEquals("v3", playback.played.last())
        kernelScope.cancel()
    }

    @Test
    fun `a like fills the built-in collection, once, and can be taken back`() = runTest {
        val collections = FakeCollectionRepository()
        val kernel = testKernel(collections = collections)
        val events = mutableListOf<AppEvent>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { kernel.events.collect { events += it } }

        assertEquals(ActionResult.Ok(), kernel.perform(Action.VideoLike("v1", liked = false)))
        assertTrue(collections.collections.isEmpty())
        repeat(2) { assertEquals(ActionResult.Ok(), kernel.perform(Action.VideoLike("v1"))) }
        assertEquals(listOf("v1"), collections.items["liked"]?.toList())
        assertEquals(1, events.count { it is AppEvent.VideoLiked })
        // "Add to collection" on Liked is the same like.
        kernel.perform(Action.CollectionAddItem("liked", "v2"))
        assertEquals(2, events.count { it is AppEvent.VideoLiked })

        assertTrue(kernel.perform(Action.CollectionDelete("liked")) is ActionResult.Rejected)
        assertEquals(ActionResult.Ok(), kernel.perform(Action.VideoLike("v1", liked = false)))
        assertEquals(listOf("v2"), collections.items["liked"]?.toList())
        assertEquals("v1", events.filterIsInstance<AppEvent.VideoUnliked>().single().videoId)
        collector.cancel()
    }

    @Test
    fun `navigation commands require a foreground collector`() = runTest {
        val kernel = testKernel()
        val rejected = kernel.perform(Action.Navigate("home"))
        assertTrue(rejected is ActionResult.Rejected)
        assertEquals(RejectCodes.NOT_FOREGROUND, (rejected as ActionResult.Rejected).code)

        val commands = mutableListOf<UiCommand>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.commands.collect { commands += it }
        }
        testScheduler.advanceUntilIdle()

        assertEquals(ActionResult.Ok(), kernel.perform(Action.Navigate("home")))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.OpenVideo("v1", 10L)))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.OpenVideo("s1", shorts = listOf("s1", "s2"))))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.OpenChannel("https://youtube.com/@c")))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.OpenPlaylist("https://www.youtube.com/playlist?list=PL1")))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.OpenPlaylist("PL2")))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.Back))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.ShowMessage("hi")))

        assertTrue(commands.any { it is UiCommand.Navigate })
        assertTrue(commands.any { it is UiCommand.OpenVideo && it.startMs == 10L })
        assertTrue(commands.any { it is UiCommand.OpenVideo && it.shorts == listOf("s1", "s2") })
        assertTrue(commands.any { it is UiCommand.OpenChannel })
        assertEquals(listOf("PL1", "PL2"), commands.filterIsInstance<UiCommand.OpenPlaylist>().map { it.id })
        assertTrue(commands.any { it is UiCommand.Back })
        assertTrue(commands.any { it is UiCommand.ShowMessage })
    }

    @Test
    fun `an item is added together with its fields`() = runTest {
        val collections = FakeCollectionRepository()
        val kernel = testKernel(collections = collections)
        kernel.perform(Action.CollectionCreate(id = "c1", name = "Path"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddItem("c1", "v3", fields = mapOf("topic" to "KV cache"))))
        assertEquals(mapOf("topic" to "KV cache"), collections.fields("c1", "v3"))
    }

    @Test
    fun `data actions update repositories and emit events`() = runTest {
        val playback = FakePlaybackController()
        val history = FakeHistoryRepository()
        val collections = FakeCollectionRepository()
        val feed = FakeFeedRepository()
        val subscriptions = FakeSubscriptionRepository()
        val kernel = testKernel(
            playback = playback,
            history = history,
            collections = collections,
            feed = feed,
            subscriptions = subscriptions,
        )
        val events = mutableListOf<AppEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.events.collect { events += it }
        }

        assertEquals(
            ActionResult.Ok(),
            kernel.perform(Action.Subscribe("UC1", "https://youtube.com/@c", "Channel")),
        )
        assertTrue("UC1" in subscriptions.subscribed)
        assertEquals(
            ActionResult.Ok(),
            kernel.perform(Action.Unsubscribe("UC1")),
        )
        assertTrue("UC1" in subscriptions.unsubscribed)

        assertEquals(ActionResult.Ok(createdId = "c1"), kernel.perform(Action.CollectionCreate(id = "c1", name = "Track")))
        assertTrue(collections.exists("c1"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddItem("c1", "v1")))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddItem("c1", "v2")))
        val duplicate = kernel.perform(Action.CollectionAddItem("c1", "v1"))
        assertTrue(duplicate is ActionResult.Rejected)
        assertEquals(RejectCodes.ALREADY_DONE, (duplicate as ActionResult.Rejected).code)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.ItemSetField("c1", "v1", "finished", "true")))
        assertEquals("true", collections.fields[Triple("c1", "v1", "finished")])

        history.states["v9"] = WatchSnapshot(1_000, 10_000, null)
        assertEquals(ActionResult.Ok(), kernel.perform(Action.HistoryMarkCompleted("v9")))
        assertTrue("v9" in history.completed)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.FeedRefresh))
        assertEquals(1, feed.refreshes)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.Play("v1")))
        assertEquals(listOf("v1"), playback.played)

        playback.emit(PlaybackInfo(videoId = "v1"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayNextInCollection("c1")))
        assertEquals(listOf("v1", "v2"), playback.played)

        // The last item has no next: nothing plays and the collection does not wrap around.
        playback.emit(PlaybackInfo(videoId = "v2"))
        val end = kernel.perform(Action.PlayNextInCollection("c1"))
        assertEquals(RejectCodes.NO_NEXT, (end as ActionResult.Rejected).code)
        assertEquals(listOf("v1", "v2"), playback.played)

        testScheduler.advanceUntilIdle()
        assertTrue(events.any { it is AppEvent.SubscriptionChanged })
        assertTrue(events.any { it is AppEvent.CollectionChanged })
        assertTrue(events.any { it is AppEvent.ItemFieldChanged })
        assertTrue(events.any { it is AppEvent.FeedRefreshed })
    }

    @Test
    fun `speed, audio for one video and segment kinds act on what is playing`() = runTest {
        val playback = FakePlaybackController()
        val settings = FakeSettingsRepository()
        val kernel = testKernel(playback = playback, settings = settings)
        assertTrue(kernel.perform(Action.PlayerSpeed(1.5f)) is ActionResult.Rejected)

        playback.emit(PlaybackInfo(videoId = "v1", isPlaying = true))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayerSpeed(1.5f)))
        assertEquals(listOf(1.5f), playback.speeds)
        assertTrue(kernel.perform(Action.PlayerSpeed(9f)) is ActionResult.Rejected)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayerAudioOnly(true, scope = "video")))
        assertTrue(playback.audioOnly && playback.audioOnlyThisVideo)

        val off = kernel.perform(Action.PlayerSkipSegments("intro"))
        assertTrue((off as ActionResult.Rejected).message.contains("Skip sponsors is off"))
        settings.update { it.copy(sponsorBlock = true) }
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayerSkipSegments("intro")))
        assertEquals(listOf("intro"), playback.skipped)
        assertTrue(kernel.perform(Action.PlayerSkipSegments("nope")) is ActionResult.Rejected)
    }

    @Test
    fun `shuffle plays the whole collection once and keeps what the user queued in front`() = runTest {
        val playback = FakePlaybackController()
        val queue = com.morphix.media.PlaybackQueue()
        val collections = FakeCollectionRepository()
        val local = FakeLocalQueryExecutor()
        val kernel = testKernel(playback = playback, queue = queue, collections = collections, local = local)
        collections.create("Music", null, null, "c1", null)
        assertEquals(RejectCodes.NO_NEXT, (kernel.perform(Action.CollectionShuffle("c1")) as ActionResult.Rejected).code)
        assertEquals(RejectCodes.NOT_FOUND, (kernel.perform(Action.CollectionShuffle("nope")) as ActionResult.Rejected).code)

        val ids = (1..20).map { "m$it" }
        local.data = QueryState.Data(ids.map { Row.Video(id = it, url = "u/$it", title = it) })
        queue.add(testVideo("mine").item)
        repeat(2) {
            assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionShuffle("c1")))
            val order = queue.items.value.map { it.id }
            assertEquals("mine", order.first())
            assertEquals(ids.toSet(), (order.drop(1) + playback.played.last()).toSet())
            assertEquals(20, order.size)
        }
    }

    @Test
    fun `shuffle skips parts and says so when a collection has nothing else`() = runTest {
        val playback = FakePlaybackController()
        val queue = com.morphix.media.PlaybackQueue()
        val collections = FakeCollectionRepository()
        val local = FakeLocalQueryExecutor()
        val kernel = testKernel(playback = playback, queue = queue, collections = collections, local = local)
        collections.create("Lessons", null, null, "c1", null)
        val part = Row.Video(
            id = "v1",
            url = "u",
            title = "Intro",
            itemId = "v1@0",
            part = Part(0, 10_000, "Video"),
        )
        local.data = QueryState.Data(listOf(part))
        val onlyParts = kernel.perform(Action.CollectionShuffle("c1")) as ActionResult.Rejected
        assertEquals(RejectCodes.NO_NEXT, onlyParts.code)
        assertTrue(onlyParts.message.contains("only has parts"))
        assertTrue(playback.played.isEmpty())

        local.data = QueryState.Data(
            listOf(part, Row.Video(id = "v2", url = "u2", title = "Whole")),
        )
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionShuffle("c1")))
        assertEquals(listOf("v2"), playback.played)
        assertTrue(queue.items.value.none { it.id == "v1" })
    }

    @Test
    fun `addPart saves the moment playing now in Moments and a second start is another item`() = runTest {
        val playback = FakePlaybackController()
        playback.emit(PlaybackInfo(videoId = "v1", positionMs = 754_000, isPlaying = true))
        playback.currentDetails = StreamDetails(
            video = VideoItem("v1", "u", "Talk"),
            chapters = listOf(Chapter("Intro", 0), Chapter("Middle", 600_000), Chapter("End", 900_000)),
        )
        val collections = FakeCollectionRepository()
        val kernel = testKernel(playback = playback, collections = collections)
        val events = mutableListOf<AppEvent>()
        val commands = mutableListOf<UiCommand>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            launch { kernel.events.collect { events += it } }
            launch { kernel.commands.collect { commands += it } }
        }

        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddPart()))
        val saved = commands.filterIsInstance<UiCommand.ShowMessage>().single()
        assertEquals("Saved this moment", saved.text)
        assertEquals(
            Action.CollectionRemoveItem(BuiltInCollections.MOMENTS, "v1", "v1@754000"),
            saved.action,
        )
        assertEquals(listOf("v1@754000"), collections.items[BuiltInCollections.MOMENTS]?.toList())
        assertEquals("Moments", collections.collections[BuiltInCollections.MOMENTS]?.name)
        assertEquals("Middle", collections.partTitles[BuiltInCollections.MOMENTS to "v1@754000"])
        assertNull(collections.firstForVideo("v1"))
        assertFalse(collections.containsItem(BuiltInCollections.MOMENTS, "v1"))

        val again = kernel.perform(Action.CollectionAddPart(startMs = 754_000)) as ActionResult.Rejected
        assertEquals(RejectCodes.ALREADY_DONE, again.code)

        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddPart(startMs = 0, endMs = 600_000)))
        assertEquals("Intro", collections.partTitles[BuiltInCollections.MOMENTS to "v1@0"])
        assertEquals(1, events.count { it is AppEvent.CollectionChanged && it.change == CollectionChange.Created })

        val badEnd = kernel.perform(Action.CollectionAddPart(startMs = 10, endMs = 10)) as ActionResult.Rejected
        assertEquals(RejectCodes.INVALID_ARGUMENT, badEnd.code)

        playback.emit(PlaybackInfo())
        val none = kernel.perform(Action.CollectionAddPart()) as ActionResult.Rejected
        assertEquals(RejectCodes.INVALID_ARGUMENT, none.code)

        collections.create("Notes", null, null, "c1", null)
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddPart(collectionId = "c1", videoId = "v9", startMs = 754_000)))
        assertEquals("At 12:34", collections.partTitles["c1" to "v9@754000"])
        assertTrue(kernel.perform(Action.CollectionDelete(BuiltInCollections.MOMENTS)) is ActionResult.Rejected)
        collector.cancel()
    }

    @Test
    fun `arrange orders and labels what is there, and refuses what is not`() = runTest {
        val collections = FakeCollectionRepository()
        collections.create("Path", null, null, "c1", null)
        val kernel = testKernel(collections = collections)
        listOf("a", "b", "c").forEach { kernel.perform(Action.CollectionAddItem("c1", it)) }
        val order = listOf(ArrangedItem("c", mapOf("topic" to "First")), ArrangedItem("a"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionArrange("c1", order)))
        assertEquals(listOf("c", "a", "b"), collections.items.getValue("c1").toList())
        assertTrue(kernel.perform(Action.CollectionArrange("c1", listOf(ArrangedItem("gone")))) is ActionResult.Rejected)
        assertTrue(kernel.perform(Action.CollectionArrange("missing", order)) is ActionResult.Rejected)
    }

    @Test
    fun `addParts saves every new chapter and skips ones already there`() = runTest {
        val collections = FakeCollectionRepository()
        collections.create("Lessons", null, null, "c1", null)
        val kernel = testKernel(collections = collections)
        val commands = mutableListOf<UiCommand>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.commands.collect { commands += it }
        }
        val parts = listOf(PartSpec("v1", 0, 60_000, "Intro"), PartSpec("v1", 60_000, 120_000, "Next"))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddParts("c1", parts)))
        assertEquals(listOf("v1@0", "v1@60000"), collections.items.getValue("c1").toList())
        assertTrue(commands.none { it is UiCommand.ShowMessage })

        val again = kernel.perform(Action.CollectionAddParts("c1", parts)) as ActionResult.Rejected
        assertEquals(RejectCodes.ALREADY_DONE, again.code)
        assertTrue(again.message.contains("already"))

        assertEquals(
            ActionResult.Ok(),
            kernel.perform(Action.CollectionAddParts("c1", parts + PartSpec("v1", 120_000, null, "Moment"))),
        )
        assertEquals(listOf("v1@0", "v1@60000", "v1@120000"), collections.items.getValue("c1").toList())
        assertEquals(1, commands.filterIsInstance<UiCommand.ShowMessage>().size)

        val missing = kernel.perform(Action.CollectionAddParts("missing", parts)) as ActionResult.Rejected
        assertEquals(RejectCodes.NOT_FOUND, missing.code)
        val empty = kernel.perform(Action.CollectionAddParts("c1", emptyList())) as ActionResult.Rejected
        assertEquals(RejectCodes.INVALID_ARGUMENT, empty.code)
        collector.cancel()
    }

    @Test
    fun `a channel goes into a folder once, needs a link when not followed, and never into Liked`() = runTest {
        val collections = FakeCollectionRepository()
        collections.create("Tech", null, null, "tech", null)
        collections.create("Liked", null, null, BuiltInCollections.LIKED, null)
        val kernel = testKernel(collections = collections)
        val add = Action.CollectionAddChannel("tech", "UCa", "https://a", "A")
        fun code(result: ActionResult) = (result as ActionResult.Rejected).code

        assertEquals(ActionResult.Ok(), kernel.perform(add))
        assertEquals(RejectCodes.ALREADY_DONE, code(kernel.perform(add)))
        assertEquals(RejectCodes.NOT_FOUND, code(kernel.perform(add.copy(collectionId = "missing"))))
        assertEquals(RejectCodes.INVALID_ARGUMENT, code(kernel.perform(add.copy(collectionId = BuiltInCollections.LIKED))))
        assertEquals(RejectCodes.INVALID_ARGUMENT, code(kernel.perform(Action.CollectionAddChannel("tech", "UCb"))))
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionRemoveChannel("tech", "UCa")))
        assertEquals(RejectCodes.ALREADY_DONE, code(kernel.perform(Action.CollectionRemoveChannel("tech", "UCa"))))
    }

    @Test
    fun `chapters of the video playing come from its details and do not ask YouTube`() = runTest {
        val source = FakeVideoSource()
        source.chapters = listOf(Chapter("From network", 0), Chapter("Also", 30_000))
        val playback = FakePlaybackController()
        playback.currentDetails = StreamDetails(
            video = VideoItem("v1", "u", "Talk"),
            chapters = listOf(Chapter("Intro", 0), Chapter("Next", 60_000)),
        )
        playback.emit(PlaybackInfo(videoId = "v1", isPlaying = true))
        val kernel = testKernel(videoSource = source, playback = playback)

        val playing = kernel.observe(Query(Sources.CHAPTERS, params = mapOf("videoId" to LiveParams.NOW_PLAYING)))
            .first { it !is QueryState.Loading } as QueryState.Data
        val rows = playing.rows.filterIsInstance<Row.Video>()
        assertEquals(listOf("v1@0", "v1@60000"), rows.map { it.itemId })
        assertEquals(listOf("v1", "v1"), rows.map { it.id })
        assertEquals(0L, rows[0].part?.startMs)
        assertEquals(60_000L, rows[0].part?.endMs)
        assertEquals("Intro", rows[0].title)
        assertEquals("Talk", rows[0].part?.videoTitle)
        assertEquals(60L, rows[0].durationSec)
        assertNull(rows[1].part?.endMs)
        assertEquals(0, source.detailCalls)

        playback.emit(PlaybackInfo())
        val idle = kernel.observe(Query(Sources.CHAPTERS, params = mapOf("videoId" to LiveParams.NOW_PLAYING)))
            .first { it !is QueryState.Loading } as QueryState.Data
        assertTrue(idle.rows.isEmpty())
        assertEquals(0, source.detailCalls)

        val fetched = kernel.observe(Query(Sources.CHAPTERS, params = mapOf("videoId" to "v9")))
            .first { it !is QueryState.Loading } as QueryState.Data
        assertEquals(listOf("v9@0", "v9@30000"), fetched.rows.filterIsInstance<Row.Video>().map { it.itemId })
        assertEquals(1, source.detailCalls)

        source.chapters = listOf(Chapter("Only", 0))
        val one = kernel.observe(Query(Sources.CHAPTERS, params = mapOf("videoId" to "v8")))
            .first { it !is QueryState.Loading } as QueryState.Data
        assertTrue(one.rows.isEmpty())
    }

    @Test
    fun `the last chapter ends with the video`() = runTest {
        val playback = FakePlaybackController()
        val chapters = listOf(Chapter("Intro", 0), Chapter("Next", 60_000))
        playback.currentDetails = StreamDetails(video = VideoItem("v1", "u", "Talk", durationSec = 120), chapters = chapters)
        val data = testKernel(playback = playback)
            .observe(Query(Sources.CHAPTERS, params = mapOf("videoId" to "v1")))
            .first { it !is QueryState.Loading } as QueryState.Data
        val last = data.rows.last() as Row.Video
        assertEquals(120_000L, last.part?.endMs)
        assertEquals(60L, last.durationSec)
    }

    @Test
    fun `a chapters list follows the video playing`() = runTest {
        val playback = FakePlaybackController()
        fun playing(id: String) {
            playback.currentDetails = StreamDetails(
                video = VideoItem(id, "u", id, durationSec = 120),
                chapters = listOf(Chapter("Intro", 0), Chapter("Next", 60_000)),
            )
            playback.emit(PlaybackInfo(videoId = id, isPlaying = true))
        }
        val kernel = testKernel(playback = playback)
        val shown = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            kernel.observe(Query(Sources.CHAPTERS, params = mapOf("videoId" to LiveParams.NOW_PLAYING))).collect { state ->
                if (state is QueryState.Data) shown += state.rows.filterIsInstance<Row.Video>().map { it.itemId }
            }
        }
        testScheduler.runCurrent()
        playing("v1")
        testScheduler.runCurrent()
        // Progress in the same video asks for nothing new.
        playback.emit(PlaybackInfo(videoId = "v1", positionMs = 5_000, isPlaying = true))
        testScheduler.runCurrent()
        playing("v2")
        testScheduler.runCurrent()
        assertEquals(listOf(emptyList(), listOf("v1@0", "v1@60000"), listOf("v2@0", "v2@60000")), shown)
    }

    @Test
    fun `sleep at the end of this video is not broken by the next lesson`() = runTest {
        val playback = FakePlaybackController()
        val timer = com.morphix.media.SleepTimer(playback, backgroundScope)
        val collections = FakeCollectionRepository()
        val history = FakeHistoryRepository()
        collections.create("Lessons", null, null, "c1", null)
        collections.addPart("c1", "v1", 0, 5_000, "a")
        collections.addPart("c1", "v1", 5_000, 10_000, "b")
        collections.addPart("c1", "v2", 0, 10_000, "c")
        history.spans["v1"] = listOf(0L to 9_900L)
        val kernel = testKernel(playback = playback, sleepTimer = timer, collections = collections, history = history)
        val outcomes = mutableListOf<ActionResult>()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        scope.launch {
            kernel.events.collect { event ->
                if (event is AppEvent.PartFinished) {
                    outcomes +=
                        kernel.perform(Action.PlayNextInCollection("c1", afterItemId = event.itemId))
                }
            }
        }
        kernel.start(scope)
        playback.emit(PlaybackInfo(videoId = "v1", positionMs = 9_800, durationMs = 10_000, isPlaying = true))
        testScheduler.runCurrent()
        timer.startEndOfItem()

        // Before the end the timer is still set, and a lesson of another video may not start.
        assertTrue(kernel.perform(Action.PlayNextInCollection("c1", afterItemId = "v1@5000")) is ActionResult.Rejected)
        playback.emit(PlaybackInfo(videoId = "v1", positionMs = 10_000, durationMs = 10_000, isEnded = true))
        testScheduler.runCurrent()
        assertEquals(1, outcomes.size)
        assertTrue(outcomes.single() is ActionResult.Rejected)
        // The timer is spent, but a workflow that runs a moment later is still held.
        assertFalse(timer.shouldStopAtEnd())
        assertTrue(kernel.perform(Action.PlayNextInCollection("c1", afterItemId = "v1@5000")) is ActionResult.Rejected)
        assertEquals(emptyList<String>(), playback.played)
        scope.cancel()
    }

    @Test
    fun `play next after a part seeks only when it does not follow on`() = runTest {
        val playback = FakePlaybackController()
        playback.emit(PlaybackInfo(videoId = "v1", positionMs = 10_000, isPlaying = true))
        val collections = FakeCollectionRepository()
        val kernel = testKernel(playback = playback, collections = collections)
        collections.create("Lessons", "course", null, "c1", null)
        collections.addPart("c1", "v1", 0, 10_000, "Intro")
        collections.addPart("c1", "v1", 10_200, 20_000, "Next")
        collections.addPart("c1", "v9", 0, 5_000, "Other")

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayNextInCollection("c1", afterItemId = "v1@0")))
        assertTrue(playback.played.isEmpty())

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayNextInCollection("c1", afterItemId = "v1@10200")))
        assertEquals(listOf("v9"), playback.played)
        assertEquals(listOf(0L), playback.starts)

        playback.emit(PlaybackInfo(videoId = "other", positionMs = 0, isPlaying = true))
        val left = kernel.perform(Action.PlayNextInCollection("c1", afterItemId = "v1@0")) as ActionResult.Rejected
        assertEquals(RejectCodes.NO_NEXT, left.code)
    }

    @Test
    fun `the next part of the same video is a seek, so its speed is kept`() = runTest {
        val playback = FakePlaybackController()
        playback.emit(PlaybackInfo(videoId = "v1", positionMs = 10_000, isPlaying = true))
        val collections = FakeCollectionRepository()
        val kernel = testKernel(playback = playback, collections = collections)
        collections.create("Lessons", "course", null, "c1", null)
        collections.addPart("c1", "v1", 0, 10_000, "Intro")
        collections.addPart("c1", "v1", 60_000, 90_000, "Later")

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayNextInCollection("c1", afterItemId = "v1@0")))
        assertTrue(playback.played.isEmpty())
        assertEquals(listOf(60_000L), playback.seeks)
        assertEquals(1, playback.resumed)
    }

    @Test
    fun `a part watched earlier is done when it is saved, and a tick can be taken back`() = runTest {
        val history = FakeHistoryRepository()
        history.spans["v1"] = listOf(0L to 10_000L)
        val collections = FakeCollectionRepository()
        val kernel = testKernel(playback = FakePlaybackController(), history = history, collections = collections)
        collections.create("Lessons", null, null, "c1", null)
        assertEquals(
            ActionResult.Ok(),
            kernel.perform(Action.CollectionAddPart(collectionId = "c1", videoId = "v1", startMs = 0, endMs = 10_000)),
        )
        assertEquals(1L, collections.partDone["c1" to "v1@0"])

        assertEquals(ActionResult.Ok(), kernel.perform(Action.PartMarkDone("c1", "v1@0", done = false)))
        assertNull(collections.partDone["c1" to "v1@0"])
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PartMarkDone("c1", "v1@0", done = true)))
        assertEquals(1L, collections.partDone["c1" to "v1@0"])
    }

    @Test
    fun `a video is matched by what is stored or known about it`() = runTest {
        val videos = FakeVideoRepository()
        val cache = FakeRelatedCacheRepository()
        videos.upsert(testVideo("v1", durationSec = 3_000).item.copy(title = "The Big Podcast #4"))
        videos.upsert(testVideo("v2").item.copy(title = "Something"))
        cache.put("v2", com.morphix.data.local.VideoSignals(emptyList(), category = "Music"))
        val kernel = testKernel(videos = videos, relatedCache = cache)

        assertTrue(kernel.videoMatches("v1", RuleMatch(about = listOf("podcast"), durationMinSec = 1_200)))
        assertFalse(kernel.videoMatches("v1", RuleMatch(about = listOf("podcast"), durationMaxSec = 60)))
        assertTrue(kernel.videoMatches("v2", RuleMatch(about = listOf("music"))))
        assertFalse(kernel.videoMatches("unknown", RuleMatch(about = listOf("music"))))
    }

    @Test
    fun `screen power is an event only while something plays`() = runTest {
        val playback = FakePlaybackController()
        val kernel = testKernel(playback = playback)
        val events = mutableListOf<AppEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { kernel.events.collect { events += it } }

        kernel.onScreenPower(on = false)
        playback.emit(PlaybackInfo(videoId = "v1"))
        kernel.onScreenPower(on = false)
        assertTrue(events.isEmpty())

        playback.emit(PlaybackInfo(videoId = "v1", isPlaying = true))
        kernel.onScreenPower(on = false)
        kernel.onScreenPower(on = true)
        assertEquals("v1", (events[0] as AppEvent.ScreenOff).videoId)
        assertEquals("v1", (events[1] as AppEvent.ScreenOn).videoId)
        assertEquals(2, events.size)
    }

    @Test
    fun `playRelated plays the first related video or reports nothing next`() = runTest {
        val source = FakeVideoSource()
        val playback = FakePlaybackController()
        val kernel = testKernel(videoSource = source, playback = playback)

        val none = kernel.perform(Action.PlayRelated("v1"))
        assertEquals(RejectCodes.NO_NEXT, (none as ActionResult.Rejected).code)
        assertTrue(playback.played.isEmpty())

        source.relatedVideos = listOf(testVideo("r1").item, testVideo("r2").item)
        assertEquals(ActionResult.Ok(), kernel.perform(Action.PlayRelated("v1")))
        assertEquals(listOf("r1"), playback.played)

        val blank = kernel.perform(Action.PlayRelated(" "))
        assertEquals(RejectCodes.INVALID_ARGUMENT, (blank as ActionResult.Rejected).code)
    }

    @Test
    fun `missing collections and history rows are rejected`() = runTest {
        val kernel = testKernel()
        val missingCollection = kernel.perform(Action.CollectionRename("nope", "name"))
        assertEquals(RejectCodes.NOT_FOUND, (missingCollection as ActionResult.Rejected).code)

        val missingItem = kernel.perform(Action.ItemSetField("nope", "v", "k", "v"))
        assertEquals(RejectCodes.NOT_FOUND, (missingItem as ActionResult.Rejected).code)

        val missingHistory = kernel.perform(Action.HistoryMarkCompleted("never"))
        assertEquals(RejectCodes.NOT_FOUND, (missingHistory as ActionResult.Rejected).code)

        val invalid = kernel.perform(Action.Play(" "))
        assertEquals(RejectCodes.INVALID_ARGUMENT, (invalid as ActionResult.Rejected).code)
    }

    @Test
    fun `the catalog is the default capability set`() {
        assertEquals(CapabilityCatalog.Default, testKernel().catalog)
    }

    @Test
    fun `adding a video seen in a remote result stores its metadata`() = runTest {
        val source = FakeVideoSource(searchPages = listOf(listOf(testVideo("v1"))))
        val videos = FakeVideoRepository()
        val kernel = testKernel(videoSource = source, videos = videos)
        kernel.perform(Action.CollectionCreate(id = "c1", name = "Track"))

        kernel.observe(Query(Sources.SEARCH, params = mapOf("text" to "x"))).first { it !is QueryState.Loading }
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddItem("c1", "v1")))
        assertEquals("Channel v1", videos.videos["v1"]?.channelName)

        // A video no query has shown is added at once and looked up after.
        assertEquals(ActionResult.Ok(), kernel.perform(Action.CollectionAddItem("c1", "v2")))
        awaitTrue { videos.videos["v2"] != null }
        assertEquals("only the unknown one is looked up", 1, source.detailCalls)
    }

    @Test
    fun `a video of a list kept since before a restart is added with its details`() = runTest {
        val source = FakeVideoSource(searchPages = listOf(listOf(testVideo("v1"))))
        val cache = FakeRelatedCacheRepository()
        val query = Query(Sources.SEARCH, params = mapOf("text" to "x"), hold = com.morphix.core.api.Hold.Day)
        testKernel(videoSource = source, relatedCache = cache).observe(query).first { it is QueryState.Data }

        val videos = FakeVideoRepository()
        val restarted = testKernel(videoSource = source, videos = videos, relatedCache = cache)
        restarted.perform(Action.CollectionCreate(id = "c1", name = "Track"))
        restarted.observe(query).first { it is QueryState.Data }
        restarted.perform(Action.CollectionAddItem("c1", "v1"))

        assertEquals("Channel v1", videos.videos["v1"]?.channelName)
        assertEquals("nothing is fetched for it", 0, source.detailCalls)
    }

    @Test
    fun `adding a video keeps the details already stored`() = runTest {
        val source = FakeVideoSource(searchPages = listOf(listOf(testVideo("v1"))))
        val videos = FakeVideoRepository()
        videos.upsert(com.morphix.core.model.VideoItem("v1", "https://youtube.com/watch?v=v1", "Stored title"))
        val kernel = testKernel(videoSource = source, videos = videos)
        kernel.perform(Action.CollectionCreate(id = "c1", name = "Track"))
        kernel.observe(Query(Sources.SEARCH, params = mapOf("text" to "x"))).first { it !is QueryState.Loading }

        kernel.perform(Action.CollectionAddItem("c1", "v1"))

        assertEquals("Stored title", videos.videos["v1"]?.title)
    }

    /** The lookup runs on the kernel's own scope, in real time. */
    private fun awaitTrue(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun data(state: QueryState): QueryState.Data = state as QueryState.Data

    @Test
    fun `a playlist is a source, by link or by id`() = runTest {
        val source = FakeVideoSource(searchPages = listOf(listOf(testVideo("p1"), testVideo("p2")), listOf(testVideo("p3"))))
        val kernel = testKernel(videoSource = source)
        val byLink = Query(Sources.PLAYLIST, params = mapOf("playlist" to "https://www.youtube.com/playlist?list=PL123"), limit = 2)
        val first = data(kernel.observe(byLink).first { it !is QueryState.Loading })
        assertEquals(listOf("p1", "p2"), first.rows.map { it.videoIds() })
        assertEquals(listOf("p3"), (kernel.loadMore(byLink, first.cursor!!) as PageResult.Page).rows.map { it.videoIds() })
        data(kernel.observe(byLink.copy(params = mapOf("playlist" to "PL123"))).first { it !is QueryState.Loading })
        assertEquals(listOf("PL123", "PL123"), source.playlistsAsked)
    }

    @Test
    fun `playlists are rows in search and under a channel's playlists tab, and video filters leave them alone`() = runTest {
        fun playlist(id: String) = com.morphix.core.model.SearchResultItem.Playlist(
            com.morphix.core.model.PlaylistSummary(id, "https://www.youtube.com/playlist?list=$id", "List $id", videoCount = 3)
        )
        val source = FakeVideoSource(searchPages = listOf(listOf(testVideo("v1"), playlist("PL1")), listOf(playlist("PL2"))))
        val kernel = testKernel(videoSource = source)
        val filters = com.morphix.core.api.VideoFilters(durationMinSec = 10_000)
        val search = Query(Sources.SEARCH, params = mapOf("text" to "x"), filters = filters)
        val found = data(kernel.observe(search).first { it !is QueryState.Loading })
        assertEquals(listOf("PL1", "PL2"), found.rows.map { (it as Row.Playlist).id })

        val tab = Query(Sources.CHANNEL_VIDEOS, params = mapOf("channel" to "@a", "tab" to "playlists"), limit = 1)
        val first = data(kernel.observe(tab).first { it !is QueryState.Loading })
        assertEquals("List PL1", (first.rows.single() as Row.Playlist).title)
        val next = kernel.loadMore(tab, first.cursor!!) as PageResult.Page
        assertEquals("PL2", (next.rows.single() as Row.Playlist).id)
    }

    @Test
    fun `play all puts the rest of the list before what was queued earlier`() = runTest {
        val queue = com.morphix.media.PlaybackQueue()
        val kernel = testKernel(queue = queue)
        listOf("old", "b").forEach { queue.add(testVideo(it).item) }
        kernel.queueAfterFirst(listOf("a", "b", "c").map { testVideo(it).item })
        assertEquals(listOf("b", "c", "old"), queue.items.value.map { it.id })
    }

    @Test
    fun `saving a playlist again adds only what is new and keeps the order`() = runTest {
        val collections = FakeCollectionRepository()
        val kernel = testKernel(collections = collections)
        kernel.savePlaylist("PL1", "Rust course", listOf("a", "b").map { testVideo(it).item })
        kernel.savePlaylist("PL1", "Rust course", listOf("a", "b", "c").map { testVideo(it).item })
        assertEquals("Rust course", collections.collections.values.single().name)
        assertEquals(listOf("a", "b", "c"), collections.items["playlist-PL1"])
        assertTrue(kernel.savePlaylist("PL2", "Empty", emptyList()) is ActionResult.Rejected)
    }

    @Test
    fun `a live stream is in history once, with no place to resume and no progress`() = runTest {
        val playback = FakePlaybackController()
        val history = FakeHistoryRepository()
        val kernel = testKernel(playback = playback, history = history)
        val events = mutableListOf<AppEvent>()
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernelScope.launch { kernel.events.collect { events += it } }
        kernel.start(kernelScope)

        val live = com.morphix.core.model.LivePlayback(windowMs = 30_000)
        listOf(17_000L, 22_000L, 29_000L).forEach {
            playback.emit(PlaybackInfo(videoId = "live1", positionMs = it, isPlaying = true, live = live))
        }
        playback.departed.tryEmit(PlaybackInfo(videoId = "live1", positionMs = 29_000, live = live))
        testScheduler.advanceUntilIdle()

        val record = history.records.single()
        assertEquals(0L, record.positionMs)
        assertFalse(record.completed)
        assertTrue(record.video.isLive)
        assertNull(record.video.durationSec)
        assertTrue(events.none { it is AppEvent.PlaybackProgress })
        kernelScope.cancel()
    }

    @Test
    fun `the head of the queue is prepared once, near the end`() = runTest {
        val playback = FakePlaybackController()
        val queue = com.morphix.media.PlaybackQueue()
        val kernel = testKernel(playback = playback, queue = queue)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)
        queue.add(testVideo("q1").item)
        fun at(positionMs: Long) = playback.emit(
            PlaybackInfo(videoId = "v1", durationMs = 100_000, positionMs = positionMs, isPlaying = true),
        )
        at(50_000)
        assertTrue(playback.prepared.isEmpty())
        at(80_000)
        at(81_000)
        assertEquals(listOf("q1"), playback.prepared)
        // The user picks another one to play next.
        queue.playNext(testVideo("q2").item)
        at(82_000)
        assertEquals(listOf("q1", "q2"), playback.prepared)
        kernelScope.cancel()
    }

    @Test
    fun `nothing is prepared on a guess`() = runTest {
        val playback = FakePlaybackController()
        val kernel = testKernel(playback = playback)
        val kernelScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        kernel.start(kernelScope)
        playback.emit(PlaybackInfo(videoId = "v1", durationMs = 100_000, positionMs = 90_000, isPlaying = true))
        testScheduler.advanceUntilIdle()
        assertTrue(playback.prepared.isEmpty())
        kernelScope.cancel()
    }
}

private fun Row.videoIds(): String = (this as Row.Video).id
