package com.morphix.media

import com.morphix.core.model.VideoItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackQueueTest {
    private fun video(id: String, title: String = "") = VideoItem(id = id, url = "u/$id", title = title)

    private class FakeQueueStore(initial: List<VideoItem> = emptyList()) : QueueStore {
        private var items = initial
        val saved = mutableListOf<List<VideoItem>>()
        override fun load() = items
        override fun save(items: List<VideoItem>) {
            this.items = items
            saved += items
        }
    }

    @Test
    fun `move reorders, clamps the index and is saved`() {
        val store = FakeQueueStore()
        val queue = PlaybackQueue(store)
        listOf("a", "b", "c", "d").forEach { queue.add(video(it)) }

        assertTrue(queue.move("d", 0))
        assertEquals(listOf("d", "a", "b", "c"), queue.items.value.map { it.id })
        assertTrue(queue.move("a", 99))
        assertEquals(listOf("d", "b", "c", "a"), queue.items.value.map { it.id })
        assertTrue(queue.move("b", -3))
        assertEquals(listOf("b", "d", "c", "a"), queue.items.value.map { it.id })
        assertEquals(listOf("b", "d", "c", "a"), store.saved.last().map { it.id })

        val saves = store.saved.size
        assertFalse(queue.move("zz", 0))
        assertTrue(queue.move("b", 0))
        assertEquals(saves, store.saved.size, "a missing video or a no-op move writes nothing")
    }

    @Test
    fun `holds each video once and polls in order`() {
        val queue = PlaybackQueue()
        assertTrue(queue.add(video("a")))
        assertTrue(queue.add(video("b")))
        assertFalse(queue.add(video("a")))
        queue.playNext(video("b"))
        assertEquals(listOf("b", "a"), queue.items.value.map { it.id })

        queue.update(video("a", title = "Title A"))
        assertEquals("Title A", queue.items.value.last().title)

        assertEquals("b", queue.poll()?.id)
        assertEquals("a", queue.poll()?.id)
        assertNull(queue.poll())
    }

    @Test
    fun `a saved queue comes back and every change is written`() {
        val store = FakeQueueStore(listOf(video("x"), video("y")))
        val queue = PlaybackQueue(store)
        assertEquals(listOf("x", "y"), queue.items.value.map { it.id })

        queue.playNext(video("z"))
        assertEquals(listOf("z", "x", "y"), store.saved.last().map { it.id })

        assertEquals("z", queue.poll()?.id)
        assertEquals(listOf("x", "y"), store.saved.last().map { it.id })

        queue.clear()
        assertTrue(store.saved.last().isEmpty())
    }

    @Test
    fun `a saved queue with duplicate ids is cleaned on load`() {
        val queue = PlaybackQueue(FakeQueueStore(listOf(video("a"), video("a"), video("b"))))
        assertEquals(listOf("a", "b"), queue.items.value.map { it.id })
    }

    @Test
    fun `a list put first keeps its order and takes along what was queued already`() {
        val queue = PlaybackQueue()
        listOf("x", "b").forEach { queue.add(video(it)) }
        queue.putFirst(listOf(video("a"), video("b"), video("a")))
        assertEquals(listOf("a", "b", "x"), queue.items.value.map { it.id })
    }
}
