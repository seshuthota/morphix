package com.morphix.media

import com.morphix.core.model.VideoItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackQueueTest {
    private fun video(id: String, title: String = "") = VideoItem(id = id, url = "u/$id", title = title)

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
}
