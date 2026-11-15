package com.morphix.data.local.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.data.local.db.MorphixDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CollectionNextVideoTest {
    private lateinit var database: MorphixDatabase
    private lateinit var repository: CollectionRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, MorphixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = CollectionRepositoryImpl(database, database.collectionDao(), database.videoDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `next item follows the order and never wraps around`() = runTest {
        val id = repository.create(name = "Track", type = null, parentId = null, id = "c1", position = null)
        repository.addItem(id, "v1", null)
        repository.addItem(id, "v2", null)
        repository.addItem(id, "v3", null)

        assertEquals("v2", repository.nextVideoId(id, "v1"))
        assertEquals("v3", repository.nextVideoId(id, "v2"))
        assertNull("the last item has no next", repository.nextVideoId(id, "v3"))
        assertEquals("a video outside the collection starts it", "v1", repository.nextVideoId(id, "other"))
        assertEquals("v1", repository.nextVideoId(id, null))
        assertNull(repository.nextVideoId("missing", "v1"))
    }
}
