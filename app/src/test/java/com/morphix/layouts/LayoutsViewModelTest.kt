package com.morphix.layouts

import com.morphix.runtime.definition.CollectionType
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.engine.DefinitionEngine
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LayoutsViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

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

    private val engine = DefinitionEngine(MemoryStore())
    private val file by lazy { File(folder.root, SavedLayoutStore.FILE_NAME) }
    private val store by lazy { SavedLayoutStore(file) { 1L } }
    private val viewModel by lazy { LayoutsViewModel(engine, store) }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `switching goes through a preview, keeps collection types made since, and one undo goes back`() = runTest {
        engine.start()
        viewModel.save("Plain")
        engine.apply(DemoPatches.hideShorts, summary = "x")
        engine.apply(Patch(listOf(PatchOp.UpsertCollectionType(CollectionType("recipe", "Recipe")))), summary = "y")
        val before = engine.current

        val id = store.named("plain")!!.id
        assertTrue(viewModel.preview(id))
        val preview = engine.state.value.preview!!
        assertTrue(viewModel.isLayout(preview.key))
        assertFalse(preview.experience.contentRules.hideShorts)
        assertEquals(before, engine.current)

        viewModel.use(preview.key) { error(it) }
        assertNull(engine.state.value.preview)
        assertFalse(engine.current!!.contentRules.hideShorts)
        assertNotNull(engine.current!!.collectionType("recipe"))
        assertEquals("Layout: Plain", engine.state.value.head!!.summary)
        assertTrue(viewModel.rows.first { it.isNotEmpty() }.single().inUse)

        engine.undoLast()
        assertEquals(before, engine.current)
    }

    @Test
    fun `layouts survive a restart, and saving under the same name replaces`() = runTest {
        engine.start()
        viewModel.save(" Focus ")
        engine.apply(DemoPatches.hideShorts, summary = "x")
        viewModel.save("focus")
        val again = SavedLayoutStore(file).layouts.value.single()
        assertEquals("focus", again.name)
        assertTrue(again.json.contains("hideShorts"))
    }

    @Test
    fun `names are unique, blank ones are refused, and the list has an end`() = runTest {
        assertFalse(store.save("  ", "{}"))
        repeat(SavedLayoutStore.MAX_LAYOUTS) { assertTrue(store.save("L$it", "{}")) }
        assertFalse(store.save("one more", "{}"))
        assertTrue(store.save("L0", "{}"))
        assertFalse(store.rename(store.named("L1")!!.id, "l2"))
        assertTrue(store.rename(store.named("L1")!!.id, "L1b"))
        assertTrue(store.delete(store.named("L2")!!.id))
        assertEquals(SavedLayoutStore.MAX_LAYOUTS - 1, SavedLayoutStore(file).layouts.value.size)
    }

    @Test
    fun `a layout this app cannot read stays listed and is not shown`() = runTest {
        engine.start()
        store.save("Old", "{\"nonsense\":1}")
        assertFalse(viewModel.rows.first { it.isNotEmpty() }.single().readable)
        assertFalse(viewModel.preview(store.named("Old")!!.id))
        assertNotNull(viewModel.problem.value)
        assertNull(engine.state.value.preview)
    }

    @Test
    fun `a damaged file is set aside, not overwritten`() {
        file.writeText("[{")
        assertTrue(SavedLayoutStore(file).save("New", "{}"))
        assertEquals("[{", File(folder.root, "${SavedLayoutStore.FILE_NAME}.unreadable").readText())
    }
}
