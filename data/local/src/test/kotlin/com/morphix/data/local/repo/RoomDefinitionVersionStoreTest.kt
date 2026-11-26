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
    fun `undo moves the head one step back`() = runTest {
        store.commit(version("a", null, 1))
        store.commit(version("b", "a", 2))
        store.commit(version("c", "b", 3))
        val head = store.head()!!
        assertTrue(store.moveHead(head.parentId!!))
        assertEquals("b", store.head()!!.id)
        assertFalse(store.moveHead("missing"))
        assertEquals("b", store.head()!!.id)
        // A new commit after undo replaces the undone version.
        store.commit(version("d", "b", 4))
        assertEquals("d", store.head()!!.id)
        assertNull(store.get("c"))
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
    fun `only the current layout and the one before it are kept`() = runTest {
        var parent: String? = null
        repeat(10) { i ->
            store.commit(version("v$i", parent, i.toLong()))
            parent = "v$i"
        }
        assertEquals(DefinitionVersionStore.MAX_VERSIONS, database.definitionDao().count())
        assertEquals(listOf("v9", "v8"), store.list(10).map { it.id })
        assertEquals("v8", store.head()!!.parentId)
    }

    @Test
    fun `an install with a long history drops it at the next change`() = runTest {
        // Rows written before the cap, as an older build kept them.
        val dao = database.definitionDao()
        repeat(50) { i ->
            dao.insert(
                com.morphix.data.local.db.DefinitionVersionEntity(
                    "old$i", if (i == 0) null else "old${i - 1}", "{}", "manual", "s", null, i.toLong(),
                ),
            )
        }
        dao.setHead(com.morphix.data.local.db.DefinitionHeadEntity(versionId = "old49"))
        store.commit(version("new", "old49", 100))
        assertEquals(listOf("new", "old49"), store.list(10).map { it.id })
    }
}
