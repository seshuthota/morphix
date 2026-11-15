package com.morphix.assistant

import com.morphix.agent.ScriptedChatModel
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.Patch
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
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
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

    private val store = MemoryStore()
    private val core = EmptyCore()
    private var ids = 0
    private val engine = DefinitionEngine(store, newId = { "v${ids++}" })

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun viewModel(): AssistantViewModel {
        engine.start()
        return AssistantViewModel(core, engine, ScriptedChatModel())
    }

    private fun AssistantViewModel.change() = state.value.entries.filterIsInstance<AssistantEntry.Change>().last()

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
        assertNotNull(viewModel.state.value.modelNote)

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
        val removed = engine.apply(Patch(listOf(PatchOp.Remove(DefaultIds.LATEST_SECTION))), summary = "Remove Latest")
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
}
