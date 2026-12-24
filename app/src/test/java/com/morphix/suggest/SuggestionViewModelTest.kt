package com.morphix.suggest

import com.morphix.core.api.UsageLog
import com.morphix.core.api.UsageRecorder
import com.morphix.core.api.UsageStore
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.engine.DefinitionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SuggestionViewModelTest {
    private class MemoryStore : DefinitionVersionStore {
        val versions = linkedMapOf<String, StoredVersion>()
        var headId: String? = null
        override suspend fun head() = headId?.let { versions[it] }
        override suspend fun get(id: String) = versions[id]
        override suspend fun commit(version: StoredVersion) {
            versions[version.id] = version
            headId = version.id
        }
        override suspend fun moveHead(id: String): Boolean = (id in versions).also { if (it) headId = id }
        override suspend fun list(limit: Int) = versions.values.reversed().take(limit)
    }

    private class Usage : UsageStore, UsageRecorder by UsageRecorder.None {
        override val log = MutableStateFlow(UsageLog(searches = mapOf("lofi" to listOf(98L, 99L, 100L), "chess" to listOf(98L, 99L, 100L))))
        val dismissed = mutableListOf<String>()
        override fun today() = 100L
        override fun dismiss(suggestionId: String) {
            dismissed += suggestionId
        }
    }

    private val engine = DefinitionEngine(MemoryStore())
    private val usage = Usage()
    private val viewModel by lazy { SuggestionViewModel(engine, usage) }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a suggestion is previewed, then kept as one version, and no other follows`() = runTest {
        engine.start()
        val before = engine.current
        val offer = viewModel.offer.filterNotNull().first()
        assertEquals("search:lofi", offer.id)
        assertTrue(viewModel.preview(offer))
        assertTrue(viewModel.isSuggestion(engine.state.value.preview!!.key))
        assertEquals(before, engine.current)

        viewModel.keep { error(it) }
        assertNull(engine.state.value.preview)
        assertNotNull(engine.current!!.dataSources["search_lofi"])
        assertNull(viewModel.offer.first { it == null })
        engine.undoLast()
        assertEquals(before, engine.current)
    }

    @Test
    fun `not now snoozes it, passing by does not`() = runTest {
        engine.start()
        viewModel.offer.filterNotNull().first()
        viewModel.passBy()
        assertNull(viewModel.offer.first { it == null })
        assertTrue(usage.dismissed.isEmpty())

        val next = SuggestionViewModel(engine, usage)
        next.dismiss(next.offer.filterNotNull().first())
        assertEquals(listOf("search:lofi"), usage.dismissed)
    }
}
