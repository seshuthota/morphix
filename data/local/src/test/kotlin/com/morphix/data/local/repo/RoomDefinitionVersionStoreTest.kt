package com.morphix.data.local.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.definition.VersionSource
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
class RoomDefinitionVersionStoreTest {
    private lateinit var database: MorphixDatabase
    private lateinit var store: RoomDefinitionVersionStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, MorphixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomDefinitionVersionStore(database, database.definitionDao())
    }

    @After
    fun tearDown() = database.close()

    private fun version(id: String, parent: String?, at: Long, source: VersionSource = VersionSource.Manual) =
        StoredVersion(id, parent, """{"v":"$id"}""", source, "summary $id", "request $id".takeIf { parent != null }, at)

    @Test
    fun `empty store has no head`() = runTest {
        assertNull(store.head())
        assertTrue(store.list(10).isEmpty())
    }

    @Test
    fun `commit round-trips and moves the head`() = runTest {
        val first = version("a", null, 1, VersionSource.Default)
        store.commit(first)
        assertEquals(first, store.head())
        val second = version("b", "a", 2)
        store.commit(second)
        assertEquals(second, store.head())
        assertEquals(first, store.get("a"))
        assertEquals(listOf("b", "a"), store.list(10).map { it.id })
    }

    @Test
    fun `parent chain and head move for undo`() = runTest {
        store.commit(version("a", null, 1))
        store.commit(version("b", "a", 2))
        store.commit(version("c", "b", 3))
        val head = store.head()!!
        assertTrue(store.moveHead(head.parentId!!))
        assertEquals("b", store.head()!!.id)
        assertEquals("a", store.head()!!.parentId)
        assertFalse(store.moveHead("missing"))
        assertEquals("b", store.head()!!.id)
        // A new commit after undo branches from the new head; the undone version is kept.
        store.commit(version("d", "b", 4))
        assertEquals("d", store.head()!!.id)
        assertNotNull(store.get("c"))
    }

    @Test
    fun `duplicate id aborts the whole commit`() = runTest {
        store.commit(version("a", null, 1))
        store.commit(version("b", "a", 2))
        runCatching { store.commit(version("a", "b", 3)) }
        assertEquals("b", store.head()!!.id)
        assertEquals("""{"v":"a"}""", store.get("a")!!.json)
    }

    @Test
    fun `pruning keeps at most 200 and never the head or its last 50 ancestors`() = runTest {
        // v0 (oldest) .. v198 in one chain.
        var parent: String? = null
        repeat(DefinitionVersionStore.MAX_VERSIONS - 1) { i ->
            store.commit(version("v$i", parent, i.toLong()))
            parent = "v$i"
        }
        // Undo back to v10, then branch: x is the 200th version, y the 201st.
        assertTrue(store.moveHead("v10"))
        store.commit(version("x", "v10", 1_000L))
        store.commit(version("y", "x", 1_001L))

        assertEquals(DefinitionVersionStore.MAX_VERSIONS, database.definitionDao().count())
        assertEquals("y", store.head()!!.id)
        // v0..v10 are the oldest rows but ancestors of the head, so they survive; the oldest
        // unprotected row (v11, on the abandoned branch) is the one pruned.
        (0..10).forEach { assertNotNull("v$it pruned", store.get("v$it")) }
        assertNull(store.get("v11"))
        assertNotNull(store.get("v12"))
    }

    @Test
    fun `pruning removes the oldest unprotected versions first`() = runTest {
        var parent: String? = null
        repeat(DefinitionVersionStore.MAX_VERSIONS + 5) { i ->
            store.commit(version("v$i", parent, i.toLong()))
            parent = "v$i"
        }
        assertEquals(DefinitionVersionStore.MAX_VERSIONS, database.definitionDao().count())
        (0 until 5).forEach { assertNull(store.get("v$it")) }
        assertNotNull(store.get("v5"))
    }
}
