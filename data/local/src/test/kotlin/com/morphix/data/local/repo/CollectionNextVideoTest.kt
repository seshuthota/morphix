package com.morphix.data.local.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.core.model.ChannelSummary
import com.morphix.data.local.LessonPath
import com.morphix.data.local.db.CollectionItemEntity
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.WatchHistoryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `a lesson belongs to its course, even when it is saved elsewhere first`() = runTest {
        repository.create(name = "Favourites", id = "fav", position = 0)
        repository.addItem("fav", "v2", null)
        assertNull("a plain collection is no course", repository.lessonPath("v2").first())
        repository.create(name = "Rust", id = "rust-path", position = 1)
        listOf("v1" to "Basics", "v2" to "Basics", "v3" to "Traits").forEach { (id, topic) ->
            repository.addItem("rust-path", id, null)
            repository.setField("rust-path", id, LessonPath.TOPIC, topic)
        }
        database.historyDao().upsert(WatchHistoryEntity("v1", "One", null, null, null, 100, 100, 1, completedAt = 1))

        assertEquals("rust-path", repository.firstForVideo("v2")?.id)
        val path = repository.lessonPath("v2").first()!!
        assertEquals("Rust", path.title)
        assertEquals(listOf("Basics", "Basics", "Traits"), path.lessons.map { it.topic })
        assertEquals(listOf(true, false, false), path.lessons.map { it.done })
        assertEquals("v3", path.after("v2")?.videoId)
        assertNull(path.after("v3"))
        assertNull(path.after("other"))
        assertNull(repository.lessonPath("other").first())
    }

    @Test
    fun `likes are read newest first and never count as the playlist a video is in`() = runTest {
        repository.create(name = "Liked", id = "liked", position = 0)
        repository.addItem("liked", "v1", null)
        assertNull(repository.firstForVideo("v1"))
        repository.create(name = "Track", id = "c1", position = 1)
        repository.addItem("c1", "v1", null)
        assertEquals("c1", repository.firstForVideo("v1")?.id)

        assertEquals(setOf("v1"), repository.likedIds.first())
        assertEquals(listOf("v1"), repository.liked(10).map { it.video.id })
    }

    @Test
    fun `a part does not put its video in the collection`() = runTest {
        repository.create(name = "Moments", id = "moments", position = 0)
        database.collectionDao().insertItem(
            CollectionItemEntity(
                collectionId = "moments",
                itemId = "v1@15000",
                videoId = "v1",
                position = 0,
                addedAt = 1,
                startMs = 15_000,
                title = "At 0:15",
            ),
        )

        assertNull(repository.firstForVideo("v1"))
        assertFalse(repository.containsItem("moments", "v1"))
        assertEquals(emptySet<String>(), repository.containedVideoIds("moments", listOf("v1")))

        assertTrue(repository.addItem("moments", "v1", null))
        assertEquals("moments", repository.firstForVideo("v1")?.id)
        assertTrue(repository.containsItem("moments", "v1"))
        assertEquals(setOf("v1"), repository.containedVideoIds("moments", listOf("v1")))

        assertTrue(repository.moveItem("moments", "v1", 0))
        assertEquals(listOf("v1", "v1@15000"), database.collectionDao().items("moments").map { it.itemId })

        assertTrue(repository.addItem("moments", "v2", null))
        assertFalse("all or nothing", repository.arrange("moments", listOf("v2" to mapOf("topic" to "No"), "missing" to emptyMap())))
        assertEquals(emptyMap<String, String>(), repository.fields("moments", "v2"))
        assertTrue(repository.arrange("moments", listOf("v2" to mapOf("topic" to "Basics"))))
        assertEquals(listOf("v2", "v1", "v1@15000"), database.collectionDao().items("moments").map { it.itemId })
        assertEquals(mapOf("topic" to "Basics"), repository.fields("moments", "v2"))
        assertTrue(repository.removeItem("moments", "v2"))

        assertTrue(repository.removeItem("moments", "v1"))
        assertFalse(repository.containsItem("moments", "v1"))
        assertEquals(listOf("v1@15000"), database.collectionDao().items("moments").map { it.itemId })
    }

    @Test
    fun `two starts of one video are two items and the next video skips parts`() = runTest {
        val id = repository.create(name = "Lessons", id = "c1", position = 0)
        assertTrue(repository.addPart(id, "v1", 0, 60_000, "Intro"))
        assertFalse(repository.addPart(id, "v1", 0, 60_000, "Intro again"))
        assertTrue(repository.addPart(id, "v1", 60_000, null, "At 1:00"))
        assertTrue(repository.addItem(id, "v2", null))

        val items = database.collectionDao().items(id)
        assertEquals(listOf("v1@0", "v1@60000", "v2"), items.map { it.itemId })
        assertEquals(0L, items[0].startMs)
        assertEquals(60_000L, items[0].endMs)
        assertEquals("Intro", items[0].title)
        assertFalse(repository.containsItem(id, "v1"))
        assertTrue(repository.containsEntry(id, "v1@0"))
        assertNull(repository.firstForVideo("v1"))
        assertEquals("v2", repository.nextVideoId(id, "other"))

        assertTrue(repository.removeItem(id, "v1", "v1@60000"))
        assertTrue(repository.addItem(id, "v1", 0))
        assertEquals("v2", repository.nextVideoId(id, "v1"))
        assertTrue(repository.removeItem(id, "v1", "v1@0"))
        assertTrue(repository.containsItem(id, "v1"))
        assertFalse(repository.containsEntry(id, "v1@0"))
    }

    @Test
    fun `a folder keeps its channels in order and drops them when it is deleted`() = runTest {
        repository.create(name = "Tech", id = "tech", position = 0)
        val a = ChannelSummary(id = "UCa", url = "https://a", name = "A")
        assertTrue(repository.addChannel("tech", a))
        assertTrue(repository.addChannel("tech", a.copy(id = "UCb", name = "B")))
        assertFalse("already there", repository.addChannel("tech", a))
        assertFalse("no such collection", repository.addChannel("missing", a))
        assertEquals(listOf("UCa", "UCb"), repository.channels("tech").first().map { it.id })

        assertTrue(repository.removeChannel("tech", "UCa"))
        assertFalse(repository.removeChannel("tech", "UCa"))
        assertEquals(listOf("UCb"), repository.channels("tech").first().map { it.id })

        repository.delete("tech")
        assertEquals(emptyList<ChannelSummary>(), repository.channels("tech").first())
    }
}
