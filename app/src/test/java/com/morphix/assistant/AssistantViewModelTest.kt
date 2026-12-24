package com.morphix.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morphix.agent.AgentTools
import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatModel
import com.morphix.agent.ChatReply
import com.morphix.agent.ModelProfile
import com.morphix.agent.ProbeReport
import com.morphix.agent.ScriptedChatModel
import com.morphix.agent.ToolCall
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchCodec
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

/** Reversible stand-in for the Keystore, which Robolectric does not provide. */
class FakeSecretBox : SecretBox {
    override fun seal(plain: String) = "sealed:" + plain.reversed()
    override fun open(sealed: String) = sealed.removePrefix("sealed:").takeIf { it != sealed }?.reversed()
}

/** Records probes and returns a fixed report, so tests never touch a network. */
private class FakeProber : CapabilityProber {
    val probed = mutableListOf<ModelProfile>()
    var report = ProbeReport(toolCalling = true, jsonReliable = true, contextTokens = 8_000, latencyMs = 12)
    override suspend fun probe(profile: ModelProfile): ProbeReport {
        probed += profile
        return report
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AssistantViewModelTest {

    private class MemoryStore : DefinitionVersionStore {
        val versions = linkedMapOf<String, StoredVersion>()
        var headId: String? = null

        override suspend fun head() = headId?.let { versions[it] }
        override suspend fun get(id: String) = versions[id]
        override suspend fun commit(version: StoredVersion) {
            versions[version.id] = version
            headId = version.id
        }
        override suspend fun moveHead(id: String): Boolean {
            if (id !in versions) return false
            headId = id
            return true
        }
        override suspend fun list(limit: Int) = versions.values.reversed().take(limit)
    }

    private class EmptyCore : MorphixCore {
        override val catalog = CapabilityCatalog.Default
        val performed = mutableListOf<Action>()
        override fun observe(query: Query): Flow<QueryState> = flowOf(QueryState.Data(emptyList(), null))
        override suspend fun loadMore(query: Query, cursor: String): PageResult =
            PageResult.Failed(PageFailureCodes.INVALID_QUERY, "not paged")
        override suspend fun perform(action: Action): ActionResult {
            performed += action
            return ActionResult.Ok()
        }
        override val events: SharedFlow<AppEvent> = MutableSharedFlow()
    }

    /** Search rows for the combined scripted request, and an optional action that fails. */
    private class RowsCore(private val failAt: Int = -1, private val delayMs: Long = 0) : MorphixCore {
        override val catalog = CapabilityCatalog.Default
        val performed = mutableListOf<Action>()
        private val search = (1..5).map {
            Row.Video("chess$it", "https://youtube.com/watch?v=chess$it", "Chess opening $it")
        }
        override fun observe(query: Query): Flow<QueryState> =
            flowOf(QueryState.Data(if (query.source == Sources.SEARCH) search else emptyList(), null))
        override suspend fun loadMore(query: Query, cursor: String): PageResult =
            PageResult.Failed(PageFailureCodes.INVALID_QUERY, "not paged")
        override suspend fun perform(action: Action): ActionResult {
            if (delayMs > 0) kotlinx.coroutines.delay(delayMs)
            if (performed.size == failAt) return ActionResult.Rejected("storage_full", "No space left")
            performed += action
            return ActionResult.Ok()
        }
        override val events: SharedFlow<AppEvent> = MutableSharedFlow()
    }

    private val store = MemoryStore()
    private val core = EmptyCore()
    private var ids = 0
    private val engine = DefinitionEngine(store, newId = { "v${ids++}" })
    private val modelStore = ModelProfileStore(ApplicationProvider.getApplicationContext<Context>(), FakeSecretBox())
    private val prober = FakeProber()

    /** A real file, so every test also round-trips the session through JSON. */
    private val sessionFile = kotlin.io.path.createTempFile("assistant-session", ".json").toFile().apply { delete() }
    private val sessionStore = FileAssistantSessionStore(sessionFile)
    private val memoryFile = kotlin.io.path.createTempFile("assistant-memory", ".json").toFile().apply { delete() }
    private val memory = FileMemoryNoteStore(memoryFile)
    private val layoutFile = kotlin.io.path.createTempFile("layouts", ".json").toFile().apply { delete() }
    private val layouts = com.morphix.layouts.SavedLayoutStore(layoutFile)

    private val videos = object : com.morphix.agent.VideoReader {
        override fun playing() = com.morphix.agent.PlayingVideo("rust1", 65_000)

        override suspend fun read(videoId: String) = com.morphix.agent.SpokenVideo(
            videoId,
            "Ownership",
            durationSec = 600,
            lines = listOf(com.morphix.agent.SpokenVideo.Line(62_000, "a value has one owner")),
        )
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun viewModel(
        model: com.morphix.agent.ChatModel = ScriptedChatModel(),
        testCore: MorphixCore = core,
    ): AssistantViewModel {
        engine.start()
        // The scripted model keeps unit tests off the network; the profile list is still real.
        return AssistantViewModel(testCore, engine, model, modelStore, prober, sessionStore, memory, layouts, videos)
    }

    private fun AssistantViewModel.change() = state.value.entries.filterIsInstance<AssistantEntry.Change>().last()

    @Test
    fun `an answer about the playing video keeps the video for its times, after a restart too`() = runTest {
        val calls = ArrayDeque(listOf(AgentTools.READ_VIDEO, null))
        val model = ChatModel {
            val name = calls.removeFirst() ?: return@ChatModel ChatReply("One owner (1:02).")
            ChatReply(null, listOf(ToolCall("c", name, JsonObject(emptyMap()))))
        }
        viewModel(model).send("what did that mean?")
        val reply = viewModel(model).state.value.entries.filterIsInstance<AssistantEntry.Reply>().last()
        assertEquals("One owner (1:02).", reply.text)
        assertEquals(com.morphix.agent.TimedVideo("rust1", 600), reply.about)
        assertTrue("the words are not stored", "one owner" !in sessionFile.readText())
    }

    @Test
    fun `the assistant saves the layout in use and offers it later, and a deleted one is said to be gone`() = runTest {
        val calls = ArrayDeque(
            listOf(AgentTools.SAVE_LAYOUT to "Focus", null, AgentTools.SHOW_LAYOUT to "focus", AgentTools.SHOW_LAYOUT to "Focus"),
        )
        val model = ChatModel {
            val next = calls.removeFirst() ?: return@ChatModel ChatReply("Saved it.")
            val arguments = JsonObject(mapOf("name" to JsonPrimitive(next.second)))
            ChatReply(null, listOf(ToolCall("c", next.first, arguments)))
        }
        val viewModel = viewModel(model)
        viewModel.send("save this as Focus")
        assertEquals(listOf("Focus"), layouts.layouts.value.map { it.name })

        // The layout in use changes, so Focus is worth offering.
        engine.apply(DemoPatches.hideShorts, summary = "x")
        val head = store.headId
        viewModel.send("switch to focus")
        val offer = viewModel.state.value.entries.last() as AssistantEntry.Reply
        assertEquals(layouts.named("Focus")!!.id, offer.layoutId)
        assertEquals("offering switches nothing", head, store.headId)
        assertEquals(offer, SavedEntry.of(offer).toEntry())

        viewModel.layoutGone(offer.id)
        val gone = viewModel.state.value.entries.last() as AssistantEntry.Reply
        assertTrue(gone.isError && gone.layoutId == null)
    }

    @Test
    fun `videos in an answer survive a restart and are queued once`() = runTest {
        val query = Json.parseToJsonElement("""{"query":{"source":"search","params":{"text":"chess"}}}""") as JsonObject
        val show = Json.parseToJsonElement("""{"text":"Two on chess.","videoIds":["chess2","chess1"]}""") as JsonObject
        val calls = ArrayDeque(listOf(ToolCall("a", AgentTools.PREVIEW_QUERY, query), ToolCall("b", AgentTools.SHOW_VIDEOS, show)))
        val rows = RowsCore()
        val viewModel = viewModel(ChatModel { ChatReply(null, listOf(calls.removeFirst())) }, rows)
        viewModel.send("queue two chess videos")
        val reply = viewModel.state.value.entries.last() as AssistantEntry.Reply
        assertEquals(listOf("chess2", "chess1"), reply.videos.map { it.id })
        assertTrue("nothing runs before a tap", rows.performed.isEmpty())

        viewModel.queueAll(reply.id)
        viewModel.queueAll(reply.id)
        assertEquals(listOf<Action>(Action.QueueAdd("chess2"), Action.QueueAdd("chess1")), rows.performed)

        val restored = viewModel(testCore = rows).state.value.entries.last() as AssistantEntry.Reply
        assertEquals(reply.videos, restored.videos)
        assertEquals("Added to the queue", restored.queued)
    }

    @Test
    fun `a request shows a change card and commits nothing until Apply`() = runTest {
        val viewModel = viewModel()
        val before = store.headId
        viewModel.send("hide shorts")

        val card = viewModel.change()
        assertEquals(ChangeStatus.Pending, card.status)
        assertTrue(card.lines.single().contains("hideShorts = true"))
        assertEquals(before, store.headId)
        assertFalse(engine.current!!.contentRules.hideShorts)
        assertTrue(viewModel.state.value.modelNote.contains("not a real AI"))

        viewModel.apply(card.id)
        assertEquals(ChangeStatus.Applied, viewModel.change().status)
        assertTrue(engine.current!!.contentRules.hideShorts)
        val head = store.head()!!
        assertEquals(VersionSource.Agent, head.source)
        assertEquals("hide shorts", head.request)
        assertEquals(before, head.parentId)
        assertTrue(core.performed.isEmpty())

        // Applying twice does nothing more, and the engine's undo reverts it.
        viewModel.apply(card.id)
        assertEquals(head.id, store.headId)
        engine.undoLast()
        assertFalse(engine.current!!.contentRules.hideShorts)
    }

    @Test
    fun `the model is told what became of its last change`() = runTest {
        val scripted = ScriptedChatModel()
        val seen = mutableListOf<String>()
        val viewModel = viewModel(
            ChatModel { ask ->
                seen += ask.messages.filterIsInstance<ChatMessage.Tool>().lastOrNull()?.content.orEmpty()
                scripted.complete(ask)
            },
        )
        viewModel.send("hide shorts")
        viewModel.send("hello")
        assertTrue(seen.last(), "has not decided yet" in seen.last())
        viewModel.apply(viewModel.change().id)
        viewModel.send("hello")
        assertTrue(seen.last(), "The user applied it" in seen.last() && "not decided" !in seen.last())
    }

    @Test
    fun `a kept note is shown in the chat, listed, forgettable, and survives a restart`() = runTest {
        var turn = 0
        val model = com.morphix.agent.ChatModel {
            turn++
            if (turn == 1) {
                com.morphix.agent.ChatReply(
                    null,
                    listOf(
                        com.morphix.agent.ToolCall(
                            "r",
                            com.morphix.agent.AgentTools.REMEMBER,
                            kotlinx.serialization.json.buildJsonObject {
                                put("text", kotlinx.serialization.json.JsonPrimitive("Learning Rust"))
                            },
                        ),
                    ),
                )
            } else {
                com.morphix.agent.ChatReply("Noted.")
            }
        }
        val viewModel = viewModel(model)
        viewModel.send("remember I'm learning Rust")
        val line = viewModel.state.value.entries.filterIsInstance<AssistantEntry.Remembered>().single()
        assertEquals("Learning Rust", line.text)
        assertEquals(listOf("Learning Rust"), viewModel.state.value.memory.map { it.text })

        val resumed = viewModel()
        assertEquals(listOf("Learning Rust"), resumed.state.value.memory.map { it.text })
        assertEquals(line.noteId, resumed.state.value.entries.filterIsInstance<AssistantEntry.Remembered>().single().noteId)

        resumed.forgetNote(line.noteId)
        assertTrue(resumed.state.value.memory.isEmpty())
        assertTrue(resumed.state.value.entries.filterIsInstance<AssistantEntry.Remembered>().single().forgotten)
        assertTrue(FileMemoryNoteStore(memoryFile).all().isEmpty())
    }

    @Test
    fun `a pending change survives a restart and still applies`() = runTest {
        viewModel().send("hide shorts")
        assertTrue(sessionFile.exists())

        // A new view model is what the user gets after the process was killed.
        val resumed = viewModel()
        val card = resumed.change()
        assertEquals(ChangeStatus.Pending, card.status)
        assertEquals("hide shorts", (resumed.state.value.entries.first() as AssistantEntry.User).text)
        resumed.apply(card.id)
        assertEquals(ChangeStatus.Applied, resumed.change().status)
        assertTrue(engine.current!!.contentRules.hideShorts)
        assertEquals("hide shorts", store.head()!!.request)

        // Applied is saved too: a third start shows it applied and does not offer it again.
        val third = viewModel()
        assertEquals(ChangeStatus.Applied, third.change().status)
        third.apply(third.change().id)
        assertEquals(1, store.versions.values.count { it.source == VersionSource.Agent })
    }

    @Test
    fun `a pending data change survives a restart and runs on confirm`() = runTest {
        viewModel().send("create a collection called Rainy day")
        val resumed = viewModel()
        val card = resumed.change()
        assertTrue(card.isData)
        assertEquals(ChangeStatus.Pending, card.status)
        assertTrue(core.performed.isEmpty())
        resumed.apply(card.id)
        assertEquals(ChangeStatus.Applied, resumed.change().status)
        assertEquals("Rainy day", (core.performed.single() as Action.CollectionCreate).name)
    }

    @Test
    fun `a combined change commits the layout first, then runs the actions, and one Apply does it all`() = runTest {
        val rowsCore = RowsCore()
        val viewModel = viewModel(testCore = rowsCore)
        val before = store.headId
        viewModel.send("Make a chess screen and a collection of chess videos")

        val card = viewModel.change()
        assertEquals(ChangeStatus.Pending, card.status)
        assertTrue(card.isDefinition)
        assertTrue(card.isData)
        assertFalse(card.isPlayer)
        assertEquals(2, card.requirements.size)
        assertTrue(card.requirements.all { it.status == com.morphix.agent.RequirementStatus.Done })
        assertTrue(card.lines.toString(), card.lines.any { it.startsWith("Add the screen") })
        assertTrue(card.lines.toString(), card.lines.any { it.startsWith("Create the collection") })
        assertEquals(before, store.headId)
        assertTrue(rowsCore.performed.isEmpty())

        // The checklist is saved with the pending change, so a restart still shows it.
        val resumed = viewModel(testCore = rowsCore)
        assertEquals(2, resumed.change().requirements.size)

        viewModel.apply(card.id)
        val applied = viewModel.change()
        assertEquals(ChangeStatus.Applied, applied.status)
        // One definition version, with the screen, and then six actions (create + five adds).
        assertTrue(engine.current!!.screens.any { it.id == "chess_library" })
        assertEquals(6, applied.steps.size)
        assertTrue(applied.steps.all { it.ok })
        assertTrue(rowsCore.performed.first() is Action.CollectionCreate)
        assertEquals(5, rowsCore.performed.count { it is Action.CollectionAddItem })
        assertEquals(1, store.versions.values.count { it.source == VersionSource.Agent })

        // Undo reverts the layout version; the actions that ran are not undone.
        engine.undoLast()
        assertFalse(engine.current!!.screens.any { it.id == "chess_library" })
        assertEquals(6, rowsCore.performed.size)
    }

    @Test
    fun `a combined change that fails partway keeps the layout and shows each step`() = runTest {
        val rowsCore = RowsCore(failAt = 3)
        val viewModel = viewModel(testCore = rowsCore)
        viewModel.send("Make a chess screen and a collection of chess videos")
        val card = viewModel.change()

        viewModel.apply(card.id)
        val failed = viewModel.change()
        assertEquals(ChangeStatus.Failed, failed.status)
        // Create and two adds ran; the third failed and the run stopped.
        assertEquals(listOf(true, true, true, false), failed.steps.map { it.ok })
        assertEquals(4, failed.steps.size)
        assertTrue(failed.failure!!.contains("No space left"))
        assertTrue(engine.current!!.screens.any { it.id == "chess_library" })
        assertEquals(3, rowsCore.performed.size)
    }

    @Test
    fun `a failure at the first action still records that the layout was applied`() = runTest {
        val rowsCore = RowsCore(failAt = 0)
        val viewModel = viewModel(testCore = rowsCore)
        viewModel.send("Make a chess screen and a collection of chess videos")
        val card = viewModel.change()
        viewModel.apply(card.id)
        val failed = viewModel.change()
        assertEquals(ChangeStatus.Failed, failed.status)
        assertTrue(failed.layoutApplied)
        assertEquals(listOf(false), failed.steps.map { it.ok })
        assertTrue(engine.current!!.screens.any { it.id == "chess_library" })
        assertTrue(rowsCore.performed.isEmpty())
    }

    @Test
    fun `a preview shows the layout, runs nothing, and leaves the card to be kept or discarded`() = runTest {
        val rowsCore = RowsCore()
        val viewModel = viewModel(testCore = rowsCore)
        val before = store.headId
        viewModel.send("Make a chess screen and a collection of chess videos")
        val card = viewModel.change()

        assertTrue(viewModel.preview(card.id))
        val preview = engine.state.value.preview!!
        assertEquals(card.id, viewModel.previewed(preview.key)!!.id)
        assertEquals("chess_library", preview.places.screens.first().id)
        assertTrue(preview.places.screens.first().added)
        assertEquals(before, store.headId)
        assertTrue(rowsCore.performed.isEmpty())

        viewModel.endPreview()
        assertNull(engine.state.value.preview)
        assertEquals(ChangeStatus.Pending, viewModel.change().status)

        viewModel.preview(card.id)
        viewModel.apply(card.id)
        assertEquals(ChangeStatus.Applied, viewModel.settled(card.id))
        assertNull(engine.state.value.preview)
        assertTrue(engine.current!!.screens.any { it.id == "chess_library" })
    }

    @Test
    fun `discarding a previewed change ends the preview`() = runTest {
        val viewModel = viewModel()
        viewModel.send("hide shorts")
        viewModel.preview(viewModel.change().id)
        assertTrue(engine.state.value.shown!!.contentRules.hideShorts)
        viewModel.discard(viewModel.change().id)
        assertFalse(engine.state.value.shown!!.contentRules.hideShorts)
    }

    @Test
    fun `the card takes its change back while it is the latest version, also after a restart`() = runTest {
        val viewModel = viewModel()
        viewModel.send("hide shorts")
        viewModel.apply(viewModel.change().id)
        val resumed = viewModel()
        val card = resumed.change()
        assertEquals(resumed.state.value.headId, card.versionId)
        resumed.undo(card.id)
        assertEquals(ChangeStatus.Undone, resumed.change().status)
        assertFalse(engine.current!!.contentRules.hideShorts)
    }

    @Test
    fun `a change that made no version offers no undo`() = runTest {
        val viewModel = viewModel()
        viewModel.send("hide shorts")
        viewModel.send("hide shorts")
        val cards = viewModel.state.value.entries.filterIsInstance<AssistantEntry.Change>()
        assertEquals(2, cards.size)
        cards.forEach { viewModel.apply(it.id) }
        assertNull(viewModel.change().versionId)
    }

    @Test
    fun `a double tap on Apply runs the actions once`() = runTest {
        val rowsCore = RowsCore(delayMs = 100)
        val viewModel = viewModel(testCore = rowsCore)
        viewModel.send("create a collection called Rainy day")
        advanceUntilIdle()
        val card = viewModel.change()
        viewModel.apply(card.id)
        viewModel.apply(card.id)
        advanceUntilIdle()
        assertEquals(1, rowsCore.performed.size)
        assertEquals(ChangeStatus.Applied, viewModel.change().status)
    }

    @Test
    fun `a resumed combined apply does not commit the patch again`() = runTest {
        val rowsCore = RowsCore()
        val patch = PatchCodec.encode(
            Patch(
                listOf(
                    PatchOp.SetContentRules(
                        kotlinx.serialization.json.buildJsonObject {
                            put("hideShorts", kotlinx.serialization.json.JsonPrimitive(true))
                        },
                    ),
                ),
            ),
        )
        val actions = listOf(
            Action.CollectionCreate(id = "one", name = "One"),
            Action.CollectionRename(collectionId = "one", name = "Two"),
        )
        sessionStore.save(
            AssistantSession(
                entries = listOf(
                    SavedEntry(
                        0,
                        SavedEntry.CHANGE,
                        "Resume the change",
                        isData = true,
                        isDefinition = true,
                    ),
                ),
                pendingPatches = mapOf(
                    0 to PendingPatch(
                        patchJson = patch,
                        summary = "Resume the change",
                        request = "hide shorts",
                        actions = actions,
                        lines = listOf("Create One", "Rename One to Two"),
                        committedVersionId = "v0",
                        nextAction = 1,
                    ),
                ),
            ),
        )
        val viewModel = viewModel(testCore = rowsCore)
        assertEquals(ChangeStatus.Pending, viewModel.change().status)
        viewModel.apply(viewModel.change().id)
        advanceUntilIdle()
        assertEquals(ChangeStatus.Applied, viewModel.change().status)
        // Only the action after the saved index runs, and no new definition version is committed.
        assertEquals(listOf(Action.CollectionRename(collectionId = "one", name = "Two")), rowsCore.performed)
        // Only the engine's initial version exists: the patch was not committed again.
        assertEquals(1, store.versions.size)
    }

    @Test
    fun `a request cut off by the app closing is reported, not re-sent`() = runTest {
        sessionStore.save(
            AssistantSession(
                entries = listOf(SavedEntry(0, SavedEntry.USER, "hide shorts")),
                nextId = 1,
                inFlight = "hide shorts",
            ),
        )
        val resumed = viewModel()
        val last = resumed.state.value.entries.last() as AssistantEntry.Reply
        assertTrue(last.isError)
        assertTrue(last.text.contains("closed before I answered"))
        assertTrue(core.performed.isEmpty())
        assertNull(sessionStore.load()!!.inFlight)
    }

    @Test
    fun `clear forgets the saved session, and a corrupt file starts fresh`() = runTest {
        val viewModel = viewModel()
        viewModel.send("hide shorts")
        viewModel.clear()
        assertFalse(sessionFile.exists())

        sessionFile.writeText("{ not json")
        assertTrue(viewModel().state.value.entries.isEmpty())
    }

    @Test
    fun `discard leaves the definition alone`() = runTest {
        val viewModel = viewModel()
        val before = store.headId
        viewModel.send("dark teal theme")
        val card = viewModel.change()
        viewModel.discard(card.id)
        assertEquals(ChangeStatus.Discarded, viewModel.change().status)
        viewModel.apply(card.id)
        assertEquals(before, store.headId)
    }

    @Test
    fun `a proposal that no longer fits is reported, not forced`() = runTest {
        val viewModel = viewModel()
        viewModel.send("make the feed compact")
        val card = viewModel.change()
        // The list the proposal targets is removed before the user taps Apply.
        val removed = engine.apply(Patch(listOf(PatchOp.Remove(DefaultIds.FOR_YOU_SECTION))), summary = "Remove Latest")
        assertTrue(removed is ApplyResult.Committed)
        val head = store.headId

        viewModel.apply(card.id)
        val failed = viewModel.change()
        assertEquals(ChangeStatus.Failed, failed.status)
        assertNotNull(failed.failure)
        assertEquals(head, store.headId)
    }

    @Test
    fun `replies, refusals and clear`() = runTest {
        val viewModel = viewModel()
        viewModel.send("let me download videos")
        val reply = viewModel.state.value.entries.last() as AssistantEntry.Reply
        assertTrue(reply.text.contains("cannot download"))
        viewModel.send("   ")
        assertEquals(2, viewModel.state.value.entries.size)
        viewModel.clear()
        assertTrue(viewModel.state.value.entries.isEmpty())
    }

    @Test
    fun `profiles are stored with each key sealed, and the active one is used`() = runTest {
        val viewModel = viewModel()
        viewModel.send("hide shorts")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.entries.isNotEmpty())
        viewModel.saveProfile(null, "Big", " https://api.example.test/v1 ", "big-model", "key-one, key-two")

        val state = viewModel.state.value
        assertTrue(state.entries.isEmpty())
        assertEquals("big-model via api.example.test", state.modelNote)
        val big = state.model.active!!
        assertTrue(big.hasKey)
        assertEquals("Big", big.label)
        assertFalse(state.toString().contains("key-one"))
        assertEquals("adding a profile checks it", 1, prober.probed.size)
        assertEquals("api.example.test", prober.probed.single().chatUrl.substringAfter("//").substringBefore("/"))
        assertEquals(8_000, state.model.profiles.single().probe?.contextTokens ?: -1)
        assertNull(state.checkingProfile)

        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("assistant_model", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.any { it.toString().contains("key-one") })
        val profile = modelStore.profile()!!
        assertEquals(listOf("key-one", "key-two"), profile.apiKeys)
        assertEquals("https://api.example.test/v1/chat/completions", profile.chatUrl)

        // Null keeps the key; a blank one removes it (a local model needs none).
        modelStore.saveProfile(big.id, "Big", "https://api.example.test/v1", "other", null)
        assertEquals(2, modelStore.profile()!!.apiKeys.size)
        val localId = modelStore.saveProfile(null, "Local", "http://localhost:11434/v1", "local", "")
        assertEquals("Local", modelStore.settings.value.active!!.label)
        assertTrue(modelStore.profile()!!.apiKeys.isEmpty())

        // The list keeps both and the active one can be picked.
        assertEquals(2, modelStore.settings.value.profiles.size)
        assertEquals(localId, modelStore.settings.value.activeId)
        modelStore.select(big.id)
        assertEquals(2, modelStore.profile()!!.apiKeys.size)
        modelStore.select(null)
        assertEquals(null, modelStore.profile())
    }

    @Test
    fun `picking another model starts a new conversation, and removing the active one goes scripted`() = runTest {
        val viewModel = viewModel()
        viewModel.saveProfile(null, "Big", "https://api.example.test/v1", "big-model", "key-one")
        val id = viewModel.state.value.model.active!!.id
        viewModel.send("hide shorts")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.entries.isNotEmpty())

        viewModel.selectProfile(null)
        assertTrue(viewModel.state.value.entries.isEmpty())
        assertTrue(viewModel.state.value.modelNote.contains("Scripted"))

        viewModel.selectProfile(id)
        viewModel.removeProfile(id)
        assertEquals(emptyList<ModelProfileSettings>(), viewModel.state.value.model.profiles)
        assertEquals(null, viewModel.state.value.model.active)
        viewModel.useScriptedModel()
        assertTrue(viewModel.state.value.modelNote.contains("Scripted"))
    }
}
