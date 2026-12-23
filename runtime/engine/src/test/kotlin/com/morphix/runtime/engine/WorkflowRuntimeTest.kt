package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.Part
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.RuleMatch
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Moment
import com.morphix.runtime.definition.MomentContext
import com.morphix.runtime.definition.NetworkKind
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.RustWorkspace
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowCondition
import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import com.morphix.runtime.definition.WorkflowSettingsKeys
import com.morphix.runtime.definition.WorkflowTrigger
import com.morphix.runtime.definition.defaultExperience
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkflowRuntimeTest {

    private class FakeRuns : WorkflowRunStore {
        val all = mutableListOf<WorkflowRunRecord>()
        override suspend fun record(run: WorkflowRunRecord) {
            all += run
        }
        override suspend fun recent(limit: Int) = all.sortedByDescending { it.at }.take(limit)
        override suspend fun clear() {
            all.clear()
        }
    }

    private fun workflow(
        id: String,
        event: String,
        conditions: List<WorkflowCondition> = emptyList(),
        vararg actions: ActionSpec,
    ) = Workflow(id, id, trigger = WorkflowTrigger(event), conditions = conditions, actions = actions.toList())

    private fun action(name: String, vararg args: Pair<String, Any>) = ActionSpec(
        name,
        buildJsonObject {
            args.forEach { (key, value) ->
                when (value) {
                    is String -> put(key, value)
                    is Int -> put(key, value)
                    is Boolean -> put(key, value)
                    is kotlinx.serialization.json.JsonObject -> put(key, value)
                    else -> error("unsupported arg $value")
                }
            }
        },
    )

    private fun ref(name: String) = buildJsonObject { put("ref", name) }

    private fun sandbox(
        experience: Experience,
        core: FakeCore,
        runs: FakeRuns = FakeRuns(),
        settings: (String) -> Boolean = { false },
        clock: () -> Long = { 1_000L },
        scope: CoroutineScope,
    ) = WorkflowRuntime(
        core = core,
        currentExperience = { experience },
        runs = runs,
        settings = WorkflowSettings { settings(it) },
        clock = clock,
        newId = { "run${runs.all.size}" },
        scope = scope,
    )

    @Test
    fun `the Rust workspace workflow sets the item status when a tutorial finishes`() = runTest(UnconfinedTestDispatcher()) {
        val experience = (DefinitionPipeline.apply(defaultExperience(), RustWorkspace.patch) as PatchResult.Applied).experience
        val core = FakeCore()
        core.localRows(Sources.COLLECTIONS).value = listOf(
            Row.Collection(RustWorkspace.TRACK, "Rust learning", type = RustWorkspace.TYPE, itemCount = 2),
        )
        core.localRows(Sources.COLLECTION).value = listOf(video("rust1"), video("rust2"))
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        var now = 1_000L
        val runtime = sandbox(experience, core, runs, clock = { now }, scope = scope)
        runtime.start()

        core.emit(AppEvent.PlaybackCompleted("rust1", collectionId = RustWorkspace.TRACK, collectionType = RustWorkspace.TYPE))
        advanceUntilIdle()
        assertEquals(Action.ItemSetField(RustWorkspace.TRACK, "rust1", "status", "done"), core.performed.single())
        assertEquals(WorkflowOutcome.Ran, runs.all.single { it.workflowId == "rust-track-status" }.outcome)

        // The event arriving again writes the same status; the value cannot be counted twice.
        now += 2_000L
        core.emit(AppEvent.PlaybackCompleted("rust1", collectionId = RustWorkspace.TRACK, collectionType = RustWorkspace.TYPE))
        advanceUntilIdle()
        assertEquals(2, core.performed.size)
        assertEquals(core.performed[0], core.performed[1])
        runtime.stop()
    }

    @Test
    fun `adding to one collection runs a workflow for that collection only`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow(
            "commute",
            "collection.changed",
            conditions = listOf(WorkflowCondition.InCollection("commute"), WorkflowCondition.ChangeIs(CollectionChange.ItemAdded)),
            actions = arrayOf(action("download.save", "videoId" to ref("event.videoId"))),
        )
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, scope = scope)
        runtime.start()

        core.emit(AppEvent.CollectionChanged("other", CollectionChange.ItemAdded, "v1"))
        core.emit(AppEvent.CollectionChanged("commute", CollectionChange.ItemRemoved, "v1"))
        advanceUntilIdle()
        assertTrue(core.performed.isEmpty())

        core.emit(AppEvent.CollectionChanged("commute", CollectionChange.ItemAdded, "v1"))
        advanceUntilIdle()
        assertEquals(listOf<Action>(Action.DownloadSave("v1")), core.performed)
        runtime.stop()
    }

    @Test
    fun `an action that is already done does not stop the ones after it`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        core.performHandler = { action ->
            if (action is Action.CollectionAddItem) ActionResult.Rejected(RejectCodes.ALREADY_DONE, "in there") else ActionResult.Ok()
        }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val video = "videoId" to ref("event.videoId")
        val wf = workflow(
            "move",
            "video.finished",
            actions = arrayOf(
                action("collection.addItem", "collectionId" to "watched", video),
                action("collection.removeItem", "collectionId" to "later", video),
            ),
        )
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.VideoFinished("v1", collectionId = "later"))
        advanceUntilIdle()

        assertEquals(Action.CollectionRemoveItem("later", "v1"), core.performed.last())
        assertEquals(WorkflowOutcome.Ran, runs.all.single().outcome)
        runtime.stop()
    }

    @Test
    fun `matching event runs actions with event refs and logs ran`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow(
            "mark",
            "playback.completed",
            actions = arrayOf(action("history.markCompleted", "videoId" to ref("event.videoId"))),
        )
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertEquals(Action.HistoryMarkCompleted("v1"), core.performed.single())
        assertEquals(WorkflowOutcome.Ran, runs.all.single().outcome)
        runtime.stop()
    }

    @Test
    fun `disabled workflows and non-matching triggers do nothing`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val disabled = workflow("off", "playback.completed", actions = arrayOf(action("feed.refresh"))).copy(enabled = false)
        val other = workflow("other", "screen.opened", actions = arrayOf(action("feed.refresh")))
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(disabled, other)), core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertTrue(core.performed.isEmpty())
        assertTrue(core.observed.isEmpty())
        assertTrue(runs.all.isEmpty())
        runtime.stop()
    }

    @Test
    fun `a false condition skips the run and says why`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow(
            "setting",
            "playback.completed",
            conditions = listOf(WorkflowCondition.SettingEnabled(WorkflowSettingsKeys.AUTOPLAY_NEXT)),
            actions = arrayOf(action("feed.refresh")),
        )
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, settings = { false }, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertTrue(core.performed.isEmpty())
        assertEquals(WorkflowOutcome.Skipped, runs.all.single().outcome)
        assertTrue(runs.all.single().detail.contains("settingEnabled"))
        runtime.stop()
    }

    @Test
    fun `an action rejection fails the run and stops later actions`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.performHandler = { ActionResult.Rejected("not_found", "gone") }
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow(
            "two",
            "playback.completed",
            actions = arrayOf(
                action("history.markCompleted", "videoId" to "v1"),
                action("feed.refresh"),
            ),
        )
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertEquals(1, core.performed.size)
        assertEquals(WorkflowOutcome.Failed, runs.all.single().outcome)
        runtime.stop()
    }

    @Test
    fun `conditions read collections, item fields and history`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.localRows(Sources.COLLECTIONS).value = listOf(Row.Collection("c1", "Track", type = "course"))
        core.localRows(Sources.COLLECTION).value = listOf(
            Row.Video(
                id = "v1",
                url = "url",
                title = "Video",
                watchState = WatchState.Completed,
                fields = mapOf("level" to "advanced"),
            ),
        )
        core.localRows(Sources.HISTORY).value = listOf(
            Row.Video(id = "v1", url = "url", title = "Video", watchState = WatchState.Completed),
        )
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow(
            "conditions",
            "playback.completed",
            conditions = listOf(
                WorkflowCondition.InCollectionOfType("course"),
                WorkflowCondition.InCollection("c1"),
                WorkflowCondition.FieldEquals("level", "advanced"),
                WorkflowCondition.WatchStateIs(WatchState.Completed),
            ),
            actions = arrayOf(action("feed.refresh")),
        )
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1", collectionId = "c1", collectionType = "course"))
        advanceUntilIdle()
        assertEquals(WorkflowOutcome.Ran, runs.all.single().outcome)
        runtime.stop()
    }

    @Test
    fun `a part does not count as its video being in a collection`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.localRows(Sources.COLLECTIONS).value = listOf(Row.Collection("moments", "Moments"))
        core.localRows(Sources.COLLECTION).value = listOf(
            Row.Video(
                id = "v1",
                url = "url",
                title = "At 0:15",
                fields = mapOf("level" to "advanced"),
                itemId = "v1@15000",
                part = Part(startMs = 15_000, videoTitle = "Video"),
            ),
        )
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val experience = defaultExperience().copy(
            workflows = listOf(
                workflow(
                    "inside",
                    "playback.started",
                    conditions = listOf(WorkflowCondition.InCollection("moments")),
                    actions = arrayOf(action("feed.refresh")),
                ),
                workflow(
                    "field",
                    "playback.started",
                    conditions = listOf(WorkflowCondition.FieldEquals("level", "advanced")),
                    actions = arrayOf(action("feed.refresh")),
                ),
                workflow(
                    "outside",
                    "playback.started",
                    conditions = listOf(WorkflowCondition.NotInAnyCollection),
                    actions = arrayOf(action("feed.refresh")),
                ),
            ),
        )
        val runtime = sandbox(experience, core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackStarted("v1"))
        advanceUntilIdle()
        assertEquals(
            listOf(WorkflowOutcome.Skipped, WorkflowOutcome.Skipped, WorkflowOutcome.Ran),
            runs.all.map { it.outcome },
        )
        assertEquals(1, core.performed.size)
        assertEquals("v:v1@0", Row.Video(id = "v1", url = "u", title = "A", itemId = "v1@0").key)
        assertEquals("v:v1@15000", Row.Video(id = "v1", url = "u", title = "B", itemId = "v1@15000").key)
        assertEquals("v:v1", Row.Video(id = "v1", url = "u", title = "V").key)
        runtime.stop()
    }

    @Test
    fun `a workflow cannot re-trigger itself in the same chain`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.performHandler = {
            core.emit(AppEvent.FeedRefreshed(1))
            ActionResult.Ok()
        }
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow("loop", "feed.refreshed", actions = arrayOf(action("feed.refresh")))
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, clock = { 10_000L }, scope = scope)
        runtime.start()
        core.emit(AppEvent.FeedRefreshed(1))
        advanceUntilIdle()
        assertEquals(WorkflowOutcome.Ran, runs.all.first().outcome)
        assertEquals(WorkflowOutcome.Blocked, runs.all.last().outcome)
        assertTrue(runs.all.last().detail.contains("re-trigger"))
        runtime.stop()
    }

    @Test
    fun `depth stops above three`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.performHandler = { action ->
            when (action) {
                is Action.Subscribe -> core.emit(AppEvent.SubscriptionChanged("UC1", true))
                is Action.CollectionCreate -> core.emit(AppEvent.CollectionChanged("c1", CollectionChange.Created))
                Action.FeedRefresh -> core.emit(AppEvent.FeedRefreshed(1))
                else -> Unit
            }
            ActionResult.Ok()
        }
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val subscribe = action("subscribe", "channelId" to "UC1", "url" to "u", "name" to "N")
        val create = action("collection.create", "name" to "C")
        val refresh = action("feed.refresh")
        val workflows = listOf(
            workflow("a", "playback.completed", actions = arrayOf(subscribe)),
            workflow("b", "subscription.changed", actions = arrayOf(create)),
            workflow("c", "collection.changed", actions = arrayOf(refresh)),
            workflow("d", "feed.refreshed", actions = arrayOf(refresh)),
        )
        var now = 0L
        val runtime = sandbox(
            defaultExperience().copy(workflows = workflows),
            core,
            runs,
            clock = { now.also { now += 100 } },
            scope = scope,
        )
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d"), runs.all.filter { it.outcome == WorkflowOutcome.Ran }.map { it.workflowId })
        assertTrue(runs.all.any { it.outcome == WorkflowOutcome.Blocked && it.detail.contains("depth") })
        runtime.stop()
    }

    @Test
    fun `a workflow runs at most once per second`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow("rate", "playback.completed", actions = arrayOf(action("feed.refresh")))
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, clock = { 5_000L }, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        core.emit(AppEvent.PlaybackCompleted("v2"))
        advanceUntilIdle()
        assertEquals(1, core.performed.size)
        assertEquals(WorkflowOutcome.Blocked, runs.all.last().outcome)
        assertTrue(runs.all.last().detail.contains("rate"))
        runtime.stop()
    }

    @Test
    fun `the default autoplay workflow reads the setting and plays the next collection item`() =
        runTest(UnconfinedTestDispatcher()) {
            val core = FakeCore()
            val runs = FakeRuns()
            val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
            val runtime = sandbox(
                defaultExperience(),
                core,
                runs,
                settings = { it == WorkflowSettingsKeys.AUTOPLAY_NEXT },
                scope = scope,
            )
            runtime.start()
            core.emit(AppEvent.PlaybackCompleted("v1", collectionId = "c1", collectionType = "course"))
            advanceUntilIdle()
            assertEquals(
                listOf(
                    Action.HistoryMarkCompleted("v1"),
                    Action.PlayNextInCollection("c1"),
                ),
                core.performed,
            )
            assertEquals(WorkflowOutcome.Ran, runs.all.single { it.workflowId == DefaultIds.WORKFLOW_AUTOPLAY }.outcome)
            val related = runs.all.single { it.workflowId == DefaultIds.WORKFLOW_AUTOPLAY_RELATED }
            assertEquals(WorkflowOutcome.Skipped, related.outcome)
            assertTrue(related.detail.contains("notInAnyCollection"))
            runtime.stop()
        }

    @Test
    fun `a video outside every collection autoplays a related video`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val runtime = sandbox(
            defaultExperience(),
            core,
            runs,
            settings = { it == WorkflowSettingsKeys.AUTOPLAY_NEXT },
            scope = scope,
        )
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertEquals(listOf<Action>(Action.PlayRelated("v1")), core.performed)
        assertEquals(WorkflowOutcome.Ran, runs.all.single { it.workflowId == DefaultIds.WORKFLOW_AUTOPLAY_RELATED }.outcome)
        runtime.stop()
    }

    @Test
    fun `autoplay off runs neither default workflow`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val runtime = sandbox(defaultExperience(), core, runs, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        core.emit(AppEvent.PlaybackCompleted("v2", collectionId = "c1"))
        advanceUntilIdle()
        assertTrue(core.performed.isEmpty())
        assertTrue(runs.all.all { it.outcome == WorkflowOutcome.Skipped })
        runtime.stop()
    }

    @Test
    fun `the end of a collection is a skipped run, not a failure`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.performHandler = { action ->
            if (action is Action.PlayNextInCollection) {
                ActionResult.Rejected(RejectCodes.NO_NEXT, "end of collection")
            } else {
                ActionResult.Ok()
            }
        }
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val runtime = sandbox(
            defaultExperience(),
            core,
            runs,
            settings = { it == WorkflowSettingsKeys.AUTOPLAY_NEXT },
            scope = scope,
        )
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v3", collectionId = "c1"))
        advanceUntilIdle()
        val run = runs.all.single { it.workflowId == DefaultIds.WORKFLOW_AUTOPLAY }
        assertEquals(WorkflowOutcome.Skipped, run.outcome)
        assertTrue(run.detail.contains("end of collection"), run.detail)
        assertTrue(runs.all.none { it.outcome == WorkflowOutcome.Failed })
        runtime.stop()
    }

    @Test
    fun `two workflows that trigger each other stop even with unrelated events in between`() =
        runTest(UnconfinedTestDispatcher()) {
            val core = FakeCore()
            // Each caused event is preceded by an unrelated one that a third workflow listens to.
            core.performHandler = { action ->
                when (action) {
                    is Action.Subscribe -> {
                        core.emit(AppEvent.ScreenOpened("home"))
                        core.emit(AppEvent.SubscriptionChanged("UC1", true))
                    }

                    is Action.CollectionCreate -> {
                        core.emit(AppEvent.ScreenOpened("home"))
                        core.emit(AppEvent.CollectionChanged("c1", CollectionChange.Created))
                    }

                    else -> Unit
                }
                ActionResult.Ok()
            }
            val runs = FakeRuns()
            val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
            val workflows = listOf(
                workflow(
                    "a",
                    "collection.changed",
                    actions = arrayOf(action("subscribe", "channelId" to "UC1", "url" to "u", "name" to "N"))
                ),
                workflow("b", "subscription.changed", actions = arrayOf(action("collection.create", "name" to "C"))),
                workflow("noise", "screen.opened", actions = arrayOf(action("history.markCompleted", "videoId" to "v1"))),
            )
            var now = 0L
            val runtime = sandbox(
                defaultExperience().copy(workflows = workflows),
                core,
                runs,
                // Two seconds per event: the rate limit never applies, only the chain rule can stop it.
                clock = { now.also { now += 2_000 } },
                scope = scope,
            )
            runtime.start()
            core.emit(AppEvent.CollectionChanged("c0", CollectionChange.Created))
            advanceUntilIdle()
            val chain = runs.all.filter { it.workflowId != "noise" }
            assertEquals(listOf("a", "b"), chain.filter { it.outcome == WorkflowOutcome.Ran }.map { it.workflowId })
            val blocked = chain.single { it.outcome == WorkflowOutcome.Blocked }
            assertEquals("a", blocked.workflowId)
            assertTrue(blocked.detail.contains("re-trigger"))
            runtime.stop()
        }

    @Test
    fun `an expectation expires, so a later independent event starts a new chain`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow("refresh", "feed.refreshed", actions = arrayOf(action("history.markCompleted", "videoId" to "v1")))
        val emitter = workflow("emit", "playback.completed", actions = arrayOf(action("feed.refresh")))
        var now = 0L
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf, emitter)), core, runs, clock = { now }, scope = scope)
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        now = 10_000
        core.emit(AppEvent.FeedRefreshed(3))
        advanceUntilIdle()
        val later = runs.all.last { it.workflowId == "refresh" }
        assertEquals(WorkflowOutcome.Ran, later.outcome)
        assertEquals(0, later.depth)
        runtime.stop()
    }

    @Test
    fun `a throwing action is logged as failed and the runtime keeps going`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        var calls = 0
        core.performHandler = { if (calls++ == 0) error("boom") else ActionResult.Ok() }
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow("w", "feed.refreshed", actions = arrayOf(action("history.markCompleted", "videoId" to "v1")))
        var now = 0L
        val runtime =
            sandbox(defaultExperience().copy(workflows = listOf(wf)), core, runs, clock = { now.also { now += 2_000 } }, scope = scope)
        runtime.start()
        core.emit(AppEvent.FeedRefreshed(1))
        core.emit(AppEvent.FeedRefreshed(2))
        advanceUntilIdle()
        assertEquals(listOf(WorkflowOutcome.Failed, WorkflowOutcome.Ran), runs.all.map { it.outcome })
        assertTrue(runs.all.first().detail.contains("boom"))
        runtime.stop()
    }

    @Test
    fun `a missing optional event field skips instead of failing`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val runtime = sandbox(
            defaultExperience(),
            core,
            runs,
            settings = { it == WorkflowSettingsKeys.AUTOPLAY_NEXT },
            scope = scope,
        )
        runtime.start()
        core.emit(AppEvent.PlaybackCompleted("v1"))
        advanceUntilIdle()
        assertTrue(core.performed.none { it is Action.PlayNextInCollection || it is Action.HistoryMarkCompleted })
        val next = runs.all.single { it.workflowId == DefaultIds.WORKFLOW_AUTOPLAY }
        assertEquals(WorkflowOutcome.Skipped, next.outcome)
        assertTrue(next.detail.contains("event.collectionId"))
        runtime.stop()
    }

    @Test
    fun `a workflow can wait for a network and a kind of video`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore().apply { matching = { id, match -> id == "pod" && match.about == listOf("podcast") } }
        val runs = FakeRuns()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        var network = NetworkKind.Wifi
        var time = 1_000L
        val wf = workflow(
            "pod",
            "playback.started",
            listOf(
                WorkflowCondition.During(Moment(network = NetworkKind.Mobile)),
                WorkflowCondition.VideoMatches(RuleMatch(about = listOf("podcast"))),
            ),
            action("player.sleepEndOfItem"),
        )
        val runtime = WorkflowRuntime(
            core = core,
            currentExperience = { defaultExperience().copy(workflows = listOf(wf)) },
            runs = runs,
            settings = WorkflowSettings { false },
            now = { MomentContext(LocalDateTime.of(2026, 1, 5, 12, 0), network) },
            clock = { time },
            scope = scope,
        )
        runtime.start()
        core.emit(AppEvent.PlaybackStarted("pod"))
        advanceUntilIdle()
        assertEquals("videoId=pod; moment(on mobile data) is false", runs.all.last().detail)

        network = NetworkKind.Mobile
        core.emit(AppEvent.PlaybackStarted("other"))
        advanceUntilIdle()
        assertEquals("videoId=other; videoMatches is false", runs.all.last().detail)
        assertTrue(core.performed.isEmpty())

        core.emit(AppEvent.PlaybackStarted("pod"))
        advanceUntilIdle()
        assertEquals(Action.PlayerSleepEndOfItem, core.performed.single())
        runtime.stop()
    }

    @Test
    fun `the screen going off is a trigger`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val wf = workflow("audio", "device.screenOff", actions = arrayOf(action("player.audioOnly", "enabled" to true)))
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(wf)), core, scope = scope)
        runtime.start()
        core.emit(AppEvent.ScreenOn("v1"))
        core.emit(AppEvent.ScreenOff("v1"))
        advanceUntilIdle()
        assertEquals(Action.PlayerAudioOnly(true), core.performed.single())
        runtime.stop()
    }

    @Test
    fun `every upload of one check is handled, a folder narrows them, and a count waits`() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCore()
        core.localRows(Sources.COLLECTION_CHANNELS).value = listOf(Row.Channel("UCtech", "https://t", "Tech"))
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val notify = ActionSpec(
            "notify",
            buildJsonObject {
                put("title", buildJsonObject { put("ref", "event.title") })
                put("videoId", buildJsonObject { put("ref", "event.videoId") })
            }
        )
        val uploads = workflow("up", "channel.uploaded", listOf(WorkflowCondition.InCollection("tech")), notify)
        val hide = ActionSpec(
            "recommendations.hideChannel",
            buildJsonObject { put("channelId", buildJsonObject { put("ref", "event.channelId") }) }
        )
        val skips = workflow("skip", "video.skipped", listOf(WorkflowCondition.CountAtLeast(3)), hide)
        val runtime = sandbox(defaultExperience().copy(workflows = listOf(uploads, skips)), core, scope = scope)
        runtime.start()
        core.emit(AppEvent.ChannelUploaded("v1", "One", "UCtech", "Tech"))
        core.emit(AppEvent.ChannelUploaded("v2", "Two", "UCtech", "Tech"))
        core.emit(AppEvent.ChannelUploaded("v3", "Three", "UCcook", "Cook"))
        core.emit(AppEvent.VideoSkipped("s", "UCloud", "Loud", 2))
        core.emit(AppEvent.VideoSkipped("s", "UCloud", "Loud", 3))
        advanceUntilIdle()
        assertEquals(
            listOf(
                Action.Notify("One", videoId = "v1"),
                Action.Notify("Two", videoId = "v2"),
                Action.RecommendationsHideChannel("UCloud")
            ),
            core.performed.toList()
        )
        runtime.stop()
    }
}
