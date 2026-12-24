package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.Part
import com.morphix.core.api.Query
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.UsageRecorder
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.ContentRules
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.NativeScreens
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.QuerySpec
import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QueryRuntimeTest {

    @Test
    fun `one handle per distinct query`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val runtime = QueryRuntime(core, scope)
        val a = runtime.handle(Query(Sources.FEED, limit = 10))
        val b = runtime.handle(Query(Sources.FEED, limit = 10))
        val c = runtime.handle(Query(Sources.FEED, limit = 11))
        assertTrue(a === b)
        assertFalse(a === c)
        assertEquals(2, core.observed.size)
        runtime.retain(setOf(Query(Sources.FEED, limit = 10)))
        assertEquals(1, runtime.active().size)
        scope.cancel()
    }

    @Test
    fun `a background result is offered, not swapped in, and refresh shows the next one at once`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val results = kotlinx.coroutines.flow.MutableSharedFlow<com.morphix.core.api.QueryState>()
        val observations = mutableListOf<Unit>()
        core.remoteFlows[Sources.RECOMMENDED] = kotlinx.coroutines.flow.flow {
            observations += Unit
            results.collect { emit(it) }
        }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val handle = QueryRuntime(core, scope).handle(Query(Sources.RECOMMENDED, limit = 50))

        // The saved list shows at once; the new one waits behind "New videos".
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("a"), video("b"))))
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("c"), video("a")), held = true))
        assertEquals(listOf("a", "b"), handle.state.value.rows.map { (it as Row.Video).id })
        assertEquals(listOf("c"), handle.state.value.pending!!.newRows.map { (it as Row.Video).id })

        handle.applyPending()
        assertEquals(listOf("c", "a"), handle.state.value.rows.map { (it as Row.Video).id })
        kotlin.test.assertNull(handle.state.value.pending)

        // New rows go first when the offer is taken, even when the ranking put them lower.
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("c"), video("a"), video("n")), held = true))
        handle.applyPending()
        assertEquals(listOf("n", "c", "a"), handle.state.value.rows.map { (it as Row.Video).id })
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("c"), video("a")), held = true))
        handle.applyPending()

        // The same list again changes nothing and offers nothing.
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("c"), video("a")), held = true))
        kotlin.test.assertNull(handle.state.value.pending)

        // Pull-to-refresh: the user asked, so the next held result replaces the list. Last
        // time's saved list, which the kernel sends first, does not replace what is on screen.
        handle.refresh()
        assertTrue(handle.state.value.isRefreshing)
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("old")), saved = true))
        assertEquals(listOf("c", "a"), handle.state.value.rows.map { (it as Row.Video).id })
        assertTrue(handle.state.value.isRefreshing)
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("d")), held = true))
        kotlin.test.assertFalse(handle.state.value.isRefreshing)
        assertEquals(listOf("d"), handle.state.value.rows.map { (it as Row.Video).id })
        kotlin.test.assertNull(handle.state.value.pending)
        assertEquals(2, observations.size)
        scope.cancel()
    }

    @Test
    fun `a pull always fetches, and coming back after a while fetches in the background`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val results = kotlinx.coroutines.flow.MutableSharedFlow<com.morphix.core.api.QueryState>()
        var observations = 0
        core.remoteFlows[Sources.RECOMMENDED] = kotlinx.coroutines.flow.flow {
            observations++
            results.collect { emit(it) }
        }
        var now = 1_000_000L
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val handle = QueryRuntime(core, scope) { now }.handle(Query(Sources.RECOMMENDED, limit = 50))
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("a"))))
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("b")), held = true))
        kotlin.test.assertNotNull(handle.state.value.pending)

        // A pull with a list waiting still fetches; the next result replaces the list.
        handle.refresh()
        assertEquals(2, observations)
        kotlin.test.assertNull(handle.state.value.pending)
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("c")), held = true))
        assertEquals(listOf("c"), handle.state.value.rows.map { (it as Row.Video).id })

        // Back soon: nothing happens. Back later: what waits is shown and a new one is fetched.
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("d")), held = true))
        handle.resume(staleAfterMs = 60_000)
        assertEquals(2, observations)
        now += 120_000
        handle.resume(staleAfterMs = 60_000)
        assertEquals(listOf("d"), handle.state.value.rows.map { (it as Row.Video).id })
        assertEquals(3, observations)
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("e"), video("d")), held = true))
        assertEquals(listOf("d"), handle.state.value.rows.map { (it as Row.Video).id })
        assertEquals(listOf("e"), handle.state.value.pending!!.newRows.map { (it as Row.Video).id })

        // A video from far down the shown list that moves to the top counts as new.
        handle.applyPending()
        val long = (1..30).map { video("x$it") }
        results.emit(com.morphix.core.api.QueryState.Data(long, held = true))
        handle.applyPending()
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("x30")) + long.dropLast(1), held = true))
        assertEquals(listOf("x30"), handle.state.value.pending!!.newRows.map { (it as Row.Video).id })
        scope.cancel()
    }

    @Test
    fun `identical re-emissions do not change state`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val rows = core.localRows(Sources.FEED)
        rows.value = listOf(video("a"), video("b"))
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val handle = QueryRuntime(core, scope).handle(Query(Sources.FEED, limit = 10))
        val seen = mutableListOf<SourceState>()
        val job = scope.launchCollect(handle.state, seen)
        rows.value = listOf(video("a"), video("b")) // history write re-runs the query, same rows
        assertEquals(1, seen.size)
        job.cancel()
        scope.cancel()
    }

    @Test
    fun `local pagination grows the limit and keeps rows while re-observing`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.localRows(Sources.FEED).value = (1..25).map { video("v$it") }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val handle = QueryRuntime(core, scope).handle(Query(Sources.FEED, limit = 10))
        assertEquals(10, handle.state.value.rows.size)
        assertTrue(handle.state.value.canLoadMore)

        handle.loadMore()
        assertEquals(20, core.observed.last().limit)
        assertEquals(20, handle.state.value.rows.size)
        handle.loadMore()
        assertEquals(25, handle.state.value.rows.size)
        assertFalse(handle.state.value.canLoadMore, "fewer rows than the limit means the end")
        scope.cancel()
    }

    @Test
    fun `local pagination stops at the catalog max`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.localRows(Sources.FEED).value = (1..600).map { video("v$it") }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val handle = QueryRuntime(core, scope).handle(Query(Sources.FEED, limit = 200))
        handle.loadMore()
        handle.loadMore()
        assertEquals(500, core.observed.last().limit)
        assertFalse(handle.state.value.canLoadMore)
        scope.cancel()
    }

    @Test
    fun `remote pagination uses loadMore`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.remotePages[Sources.SEARCH] = listOf(listOf(video("a")), listOf(video("b")), listOf(video("c")))
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val query = Query(Sources.SEARCH, params = mapOf("text" to "k"))
        val handle = QueryRuntime(core, scope).handle(query)
        handle.loadMore()
        handle.loadMore()
        assertEquals(listOf("a", "b", "c"), handle.state.value.rows.map { (it as Row.Video).id })
        assertFalse(handle.state.value.canLoadMore)
        assertEquals(listOf("1", "2"), core.loadMoreCalls.map { it.second })
        scope.cancel()
    }

    @Test
    fun `expired cursor restarts from the first page without clearing`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.remotePages[Sources.SEARCH] = listOf(listOf(video("a")), listOf(video("b")))
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val handle = QueryRuntime(core, scope).handle(Query(Sources.SEARCH, params = mapOf("text" to "k")))
        val seen = mutableListOf<SourceState>()
        val job = scope.launchCollect(handle.state, seen)
        core.expireNextCursor = true
        handle.loadMore()
        assertEquals(2, core.observed.size, "restarted")
        assertTrue(seen.none { it.rows.isEmpty() && it.hasLoaded }, "list never cleared: $seen")
        assertEquals(listOf("a"), handle.state.value.rows.map { (it as Row.Video).id })
        assertTrue(handle.state.value.canLoadMore)
        job.cancel()
        scope.cancel()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ExpiredFeedPageTest {
    @Test
    fun `an expired page on For you adds the restarted rows instead of waiting behind New videos`() =
        runTest(UnconfinedTestDispatcher()) {
            val core = FakeCore()
            val results = kotlinx.coroutines.flow.MutableSharedFlow<com.morphix.core.api.QueryState>()
            core.remoteFlows[Sources.RECOMMENDED] = kotlinx.coroutines.flow.flow { results.collect { emit(it) } }
            val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
            val handle = QueryRuntime(core, scope).handle(Query(Sources.RECOMMENDED, limit = 50))
            results.emit(com.morphix.core.api.QueryState.Data(listOf(video("a"), video("b")), "1"))

            // Scrolled to the end after a long pause: the cursor has expired and the feed restarts.
            core.expireNextCursor = true
            handle.loadMore()
            // The restarted feed arrives held, as every rebuild of "For you" does.
            results.emit(com.morphix.core.api.QueryState.Data(listOf(video("c"), video("a")), "1", held = true))

            val state = handle.state.value
            assertFalse(state.isLoadingMore, "the spinner at the end of the list stops")
            assertEquals(listOf("a", "b", "c"), state.rows.map { (it as Row.Video).id }, "what was shown stays; new rows follow")
            assertEquals(null, state.pending)
            assertTrue(state.canLoadMore)
            scope.cancel()
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenControllerTest {

    private fun setup(experience: Experience = defaultExperience()) =
        Triple(FakeCore(), MutableStateFlow<Experience?>(experience), experience)

    @Test
    fun `binds components to effective queries and refreshes the feed once`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        core.localRows(Sources.FEED).value = listOf(video("f1"), video("s1", isShort = true))
        core.localRows(Sources.HISTORY).value = listOf(video("h1", isShort = true))
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.SUBSCRIPTIONS, scope)
        val snapshot = controller.snapshot.value
        assertTrue(snapshot.loaded)
        assertTrue(snapshot.usesFeed)
        assertEquals(2, snapshot.sources[DefaultIds.SUBSCRIPTIONS_FEED]!!.rows.size)
        assertEquals<List<Action>>(listOf(Action.FeedRefresh), core.performed)
        scope.cancel()
    }

    @Test
    fun `hide Shorts filters the feed but never history`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow, base) = setup()
        core.localRows(Sources.FEED).value = listOf(video("f1"), video("s1", isShort = true))
        core.localRows(Sources.HISTORY).value = listOf(video("h1", isShort = true))
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val subscriptions = ScreenController(core, flow, DefaultIds.SUBSCRIPTIONS, scope)
        val home = ScreenController(core, flow, DefaultIds.HOME, scope)
        flow.value = (DefinitionPipeline.apply(base, DemoPatches.hideShorts) as PatchResult.Applied).experience
        assertEquals(listOf("f1"), subscriptions.snapshot.value.sources[DefaultIds.SUBSCRIPTIONS_FEED]!!.rows.map { (it as Row.Video).id })
        assertEquals(listOf("h1"), home.snapshot.value.sources[DefaultIds.CONTINUE_LIST]!!.rows.map { (it as Row.Video).id })
        assertEquals(false, core.observed.last { it.source == Sources.FEED }.filters.isShort)
        assertEquals(false, core.observed.last { it.source == Sources.RECOMMENDED }.filters.isShort)
        assertEquals(null, core.observed.last { it.source == Sources.HISTORY }.filters.isShort)
        scope.cancel()
    }

    @Test
    fun `a layout or theme patch does not re-observe`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow, base) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        ScreenController(core, flow, DefaultIds.HOME, scope)
        val before = core.observed.size
        var e = base
        listOf(DemoPatches.compactList, DemoPatches.forYouFirst, DemoPatches.theme).forEach {
            e = (DefinitionPipeline.apply(e, it) as PatchResult.Applied).experience
            flow.value = e
        }
        assertEquals(before, core.observed.size)
        scope.cancel()
    }

    @Test
    fun `refresh performs feed refresh and reports rejection`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        core.performResult = ActionResult.Rejected("failed", "offline")
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        assertEquals("offline", controller.snapshot.value.refreshError)
        core.performResult = ActionResult.Ok()
        controller.refresh()
        assertEquals(null, controller.snapshot.value.refreshError)
        assertEquals(2, core.performed.count { it == Action.FeedRefresh })
        scope.cancel()
    }

    @Test
    fun `refresh re-observes remote sources when the screen has no feed`() = runTest(UnconfinedTestDispatcher()) {
        val base = defaultExperience().let { e ->
            e.copy(
                dataSources = mapOf(
                    DefaultIds.FOR_YOU_SOURCE to QuerySpec.of(Sources.SEARCH, params = mapOf("text" to "k")),
                    DefaultIds.CONTINUE_SOURCE to e.dataSources[DefaultIds.CONTINUE_SOURCE]!!
                )
            )
        }
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, MutableStateFlow(base), DefaultIds.HOME, scope)
        val before = core.observed.count { it.source == Sources.SEARCH }
        controller.refresh()
        assertEquals(before + 1, core.observed.count { it.source == Sources.SEARCH })
        assertTrue(core.performed.isEmpty())
        scope.cancel()
    }

    @Test
    fun `a search bar writes a defaulted screen param and rebinds the source`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val library = ScreenController(core, flow, DefaultIds.LIBRARY, scope)

        fun historyQuery() = core.observed.last { it.source == Sources.HISTORY }
        // The param's default fills the gap, so the history source binds before anyone types.
        assertEquals("", historyQuery().params["q"])

        library.setParam(DefaultIds.HISTORY_QUERY_PARAM, "kotlin")
        assertEquals("kotlin", historyQuery().params["q"])

        // Clearing the text drops the override and the default applies again.
        library.setParam(DefaultIds.HISTORY_QUERY_PARAM, "  ")
        assertEquals("", historyQuery().params["q"])

        // A param the screen does not declare, or a required one, cannot be written this way.
        library.setParam("nope", "x")
        assertEquals(null, core.observed.last { it.source == Sources.HISTORY }.params["nope"])
        scope.cancel()
    }

    @Test
    fun `subscriptions appearing triggers a feed refresh`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        ScreenController(core, flow, DefaultIds.HOME, scope)
        assertEquals(1, core.performed.size)
        core.localRows(Sources.SUBSCRIPTIONS).value = listOf(Row.Channel("UC1", "https://youtube.com/channel/UC1", "C"))
        assertEquals(2, core.performed.size)
        scope.cancel()
    }

    @Test
    fun `opening a Short takes the other Shorts of its list along`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        fun short(id: String) = video(id, isShort = true)
        val rows = listOf(short("s1"), video("v1"), short("s2"), short("s3"))
        listOf(Sources.RECOMMENDED, Sources.FEED).forEach { core.remotePages[it] = listOf(rows) }
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        // A Short that is no longer in the list still opens in the Shorts player, alone.
        controller.itemClick(DefaultIds.FOR_YOU_LIST, short("gone"))
        assertEquals(Action.OpenVideo("gone", shorts = listOf("gone")), core.performed.last())
        controller.itemClick(DefaultIds.FOR_YOU_LIST, short("s2"))
        assertEquals(Action.OpenVideo("s2", shorts = listOf("s1", "s2", "s3")), core.performed.last())
        controller.itemClick(DefaultIds.FOR_YOU_LIST, video("v1"))
        assertEquals(Action.OpenVideo("v1"), core.performed.last())
        scope.cancel()
    }

    @Test
    fun `default item click opens the video, custom click resolves refs`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow, base) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        controller.itemClick(DefaultIds.FOR_YOU_LIST, video("abc"))
        assertEquals(Action.OpenVideo("abc", null), core.performed.last())

        val custom = ActionSpec("openChannel", buildJsonObject { put("url", buildJsonObject { put("ref", "item.channelUrl") }) })
        assertIs<ActionResult.Ok>(controller.dispatch(custom, video("abc")))
        assertEquals(Action.OpenChannel("https://youtube.com/@cabc"), core.performed.last())

        val missing = video("x").copy(channelUrl = null)
        assertIs<ActionResult.Rejected>(controller.dispatch(custom, missing))
        scope.cancel()
    }

    @Test
    fun `empty action and search navigate`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        controller.emptyAction(DefaultIds.FOR_YOU_LIST)
        assertEquals(Action.Navigate(NativeScreens.SETTINGS), core.performed.last())
        controller.search("  kotlin ")
        assertEquals(Action.Navigate(NativeScreens.SEARCH, mapOf("query" to "kotlin")), core.performed.last())
        scope.cancel()
    }

    @Test
    fun `missing screen yields a null screen, not a crash`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, "ghost", scope)
        assertTrue(controller.snapshot.value.loaded)
        assertEquals(null, controller.snapshot.value.screen)
        scope.cancel()
    }

    @Test
    fun `for you card actions resolve, leaving out an optional channel the row lacks`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        val row = video("abc").copy(channelId = null)
        assertIs<ActionResult.Ok>(controller.itemAction(DefaultIds.FOR_YOU_LIST, 0, row))
        assertEquals(Action.RecommendationsNotInterested("abc", channelId = null, title = row.title), core.performed.last())
        // The channel id is required to hide a channel, so a row without one is rejected.
        assertIs<ActionResult.Rejected>(controller.itemAction(DefaultIds.FOR_YOU_LIST, 1, row))
        assertIs<ActionResult.Ok>(
            controller.itemAction(DefaultIds.FOR_YOU_LIST, 1, video("abc").copy(channelId = "UC1", channelName = "Chan"))
        )
        assertEquals(Action.RecommendationsHideChannel("UC1", "Chan"), core.performed.last())
        scope.cancel()
    }

    @Test
    fun `screen params resolve into queries and actions`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val params = mapOf(DefaultIds.COLLECTION_PARAM to "c42")
        val plan = ScreenController.plan(defaultExperience(), DefaultIds.COLLECTION_SCREEN, params)
        assertEquals("c42", plan.bindings[DefaultIds.COLLECTION_LIST]!!.params["collectionId"])
        assertEquals(Sources.COLLECTION, plan.bindings[DefaultIds.COLLECTION_LIST]!!.source)

        val controller = ScreenController(core, flow, DefaultIds.COLLECTION_SCREEN, scope, params)
        val row = video("v1")
        val spec = ActionSpec(
            "navigate",
            buildJsonObject {
                put("screen", DefaultIds.COLLECTION_SCREEN)
                put(
                    "params",
                    buildJsonObject {
                        put(DefaultIds.COLLECTION_PARAM, buildJsonObject { put("ref", "screen.param.${DefaultIds.COLLECTION_PARAM}") })
                    }
                )
            }
        )
        controller.dispatch(spec, row)
        assertEquals(
            Action.Navigate(DefaultIds.COLLECTION_SCREEN, mapOf(DefaultIds.COLLECTION_PARAM to "c42")),
            core.performed.last()
        )
        scope.cancel()
    }

    @Test
    fun `a noteField list saves notes through item setField, and other lists refuse`() = runTest(UnconfinedTestDispatcher()) {
        val noted = DefinitionPipeline.apply(
            defaultExperience(),
            Patch(listOf(PatchOp.SetProps(DefaultIds.COLLECTION_LIST, buildJsonObject { put("noteField", "note") })))
        )
        val experience = (noted as PatchResult.Applied).experience
        val (core, flow) = setup(experience)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.COLLECTION_SCREEN, scope, mapOf(DefaultIds.COLLECTION_PARAM to "c7"))
        assertIs<ActionResult.Ok>(controller.setNote(DefaultIds.COLLECTION_LIST, video("v9"), "  chapter 3 is the key part "))
        assertEquals(Action.ItemSetField("c7", "v9", "note", "chapter 3 is the key part"), core.performed.last())
        val part = video("v9").copy(itemId = "v9@60000", part = Part(60_000, 90_000, "Video v9"))
        assertIs<ActionResult.Ok>(controller.setNote(DefaultIds.COLLECTION_LIST, part, "loops"))
        assertEquals(Action.ItemSetField("c7", "v9", "note", "loops", itemId = "v9@60000"), core.performed.last())
        assertTrue(controller.showsCollection(DefaultIds.COLLECTION_LIST))
        assertIs<ActionResult.Ok>(controller.markPart(DefaultIds.COLLECTION_LIST, part, done = true))
        assertEquals(Action.PartMarkDone("c7", "v9@60000", done = true), core.performed.last())
        assertIs<ActionResult.Rejected>(controller.markPart("elsewhere", part, done = true))

        val plain =
            ScreenController(
                core,
                MutableStateFlow(defaultExperience()),
                DefaultIds.COLLECTION_SCREEN,
                scope,
                mapOf(DefaultIds.COLLECTION_PARAM to "c7")
            )
        assertIs<ActionResult.Rejected>(plain.setNote(DefaultIds.COLLECTION_LIST, video("v9"), "x"))
        scope.cancel()
    }

    @Test
    fun `item collectionId ref resolves from the bound collection source`() = runTest(UnconfinedTestDispatcher()) {
        val (core, flow) = setup()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(
            core,
            flow,
            DefaultIds.COLLECTION_SCREEN,
            scope,
            mapOf(DefaultIds.COLLECTION_PARAM to "c7")
        )
        val spec = ActionSpec(
            "collection.addItem",
            buildJsonObject {
                put("collectionId", buildJsonObject { put("ref", "item.collectionId") })
                put("videoId", buildJsonObject { put("ref", "item.id") })
            }
        )
        controller.dispatch(spec, video("v9"), DefaultIds.COLLECTION_LIST)
        assertEquals(Action.CollectionAddItem(collectionId = "c7", videoId = "v9"), core.performed.last())
        scope.cancel()
    }

    @Test
    fun `selected tab is screen state and survives definition changes`() = runTest(UnconfinedTestDispatcher()) {
        val experience = defaultExperience().copy(
            screens = defaultExperience().screens.map { screen ->
                if (screen.id != DefaultIds.HOME) {
                    screen
                } else {
                    screen.copy(
                        root = Node.Container(
                            "tabs",
                            ContainerKind.Tabs,
                            children = listOf(
                                Node.Container(
                                    "a",
                                    ContainerKind.Section,
                                    title = "A",
                                    children = listOf(
                                        Node.Component(
                                            "ta",
                                            ComponentNames.TEXT,
                                            buildJsonObject {
                                                put("text", "A")
                                            }
                                        )
                                    )
                                ),
                                Node.Container(
                                    "b",
                                    ContainerKind.Section,
                                    title = "B",
                                    children = listOf(
                                        Node.Component(
                                            "tb",
                                            ComponentNames.TEXT,
                                            buildJsonObject {
                                                put("text", "B")
                                            }
                                        )
                                    )
                                )
                            )
                        )
                    )
                }
            }
        )
        val core = FakeCore()
        val flow = MutableStateFlow<Experience?>(experience)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        assertEquals("a", controller.snapshot.value.selectedTabId)
        controller.selectTab("b")
        assertEquals("b", controller.snapshot.value.selectedTabId)
        scope.cancel()
    }

    @Test
    fun `a tabs screen observes only the selected tab's sources`() = runTest {
        val core = FakeCore()
        val flow = MutableStateFlow<Experience?>(defaultExperience())
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, DefaultIds.HOME, scope)
        val homeLists = setOf(DefaultIds.CONTINUE_LIST, DefaultIds.FOR_YOU_LIST)
        assertEquals(homeLists, controller.snapshot.value.sources.keys)
        controller.selectTab("music_tab")
        assertEquals(setOf("music_list"), controller.snapshot.value.sources.keys)
        scope.cancel()
    }

    @Test
    fun `usage records the selected tab's sections once per switch, and taps`() = runTest {
        val usage = object : UsageRecorder {
            val shown = mutableListOf<Set<String>>()
            val clicks = mutableListOf<String>()

            override fun sectionsShown(nodeIds: Collection<String>) {
                shown += nodeIds.toSet()
            }

            override fun itemClicked(nodeId: String) {
                clicks += nodeId
            }

            override fun searched(query: String) = Unit
        }
        val flow = MutableStateFlow<Experience?>(defaultExperience())
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(FakeCore(), flow, DefaultIds.HOME, scope, usage = usage)
        controller.selectTab("music_tab")
        controller.selectTab("music_tab")
        assertEquals(listOf(setOf(DefaultIds.CONTINUE_LIST, DefaultIds.FOR_YOU_LIST), setOf("music_list")), usage.shown)
        controller.itemClick("music_list", video("abc"))
        assertEquals(listOf("music_list"), usage.clicks)
        scope.cancel()
    }

    @Test
    fun `content rules from patches are visible in plans`() {
        val rules = ContentRules(hideShorts = true)
        val plan = ScreenController.plan(defaultExperience().copy(contentRules = rules), DefaultIds.HOME)
        assertEquals(false, plan.bindings[DefaultIds.FOR_YOU_LIST]!!.filters.isShort)
        assertEquals(null, plan.bindings[DefaultIds.CONTINUE_LIST]!!.filters.isShort)
    }
}

private fun <T> CoroutineScope.launchCollect(flow: Flow<T>, into: MutableList<T>) = launch { flow.collect { into += it } }
