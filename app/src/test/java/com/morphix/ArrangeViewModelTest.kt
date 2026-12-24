package com.morphix

import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.engine.DefinitionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArrangeViewModelTest {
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

    private val store = MemoryStore()
    private val engine = DefinitionEngine(store)
    private val viewModel = ArrangeViewModel(engine)
    private val target = ArrangeTarget(DefaultIds.HOME, DefaultIds.HOME_TAB, null)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun tabs() = viewModel.groups.value.single { it.isTabs }.sections

    @Test
    fun `edits show at once, are saved as one version, and one undo takes them all back`() = runTest {
        engine.start()
        val before = engine.current
        viewModel.open(target)
        viewModel.edit(tabs()[1].down!!)
        viewModel.edit(tabs()[2].down!!)
        viewModel.rename(DefaultIds.FOR_YOU_SECTION, "Mine")
        assertEquals(listOf("Home", "Live", "Gaming", "Music"), tabs().map { it.title })
        assertNotNull(engine.state.value.preview)
        assertEquals(before, engine.current)

        viewModel.save()
        assertNull(engine.state.value.preview)
        assertEquals(2, store.versions.size)
        assertEquals("Arrange sections", engine.state.value.head!!.summary)
        engine.undoLast()
        assertEquals(before, engine.current)
    }

    @Test
    fun `cancel and closing untouched save nothing`() = runTest {
        engine.start()
        viewModel.open(target)
        viewModel.edit(tabs()[1].down!!)
        viewModel.cancel()
        assertNull(engine.state.value.preview)
        viewModel.open(target)
        assertEquals("Music", tabs()[1].title)
        viewModel.save()
        assertEquals(1, store.versions.size)
    }

    @Test
    fun `edits ended from elsewhere are not carried into the next arrangement`() = runTest {
        engine.start()
        viewModel.open(target)
        viewModel.edit(tabs()[1].down!!)
        engine.endPreview()
        viewModel.open(target)
        assertEquals("Music", tabs()[1].title)
        viewModel.save()
        assertEquals(1, store.versions.size)
    }
}
