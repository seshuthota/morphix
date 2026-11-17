package com.morphix.playback

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morphix.core.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrefsQueueStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = PrefsQueueStore(context)

    private fun video(id: String) = VideoItem(
        id = id,
        url = "https://youtube.com/watch?v=$id",
        title = "Video $id",
        channelName = "Channel",
        thumbnailUrl = "https://img/$id.jpg",
        durationSec = 120,
    )

    @Test
    fun `a queue of two or more round-trips with its metadata`() {
        store.save(listOf(video("a"), video("b")))
        val loaded = PrefsQueueStore(context).load()
        assertEquals(listOf("a", "b"), loaded.map { it.id })
        assertEquals("Video a", loaded.first().title)
        assertEquals("Channel", loaded.first().channelName)
        assertEquals(120L, loaded.first().durationSec)
    }

    @Test
    fun `one item is not persisted`() {
        store.save(listOf(video("a")))
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `saving an empty queue clears what was stored`() {
        store.save(listOf(video("a"), video("b")))
        store.save(emptyList())
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `corrupt or incomplete storage is ignored, not a crash`() {
        context.getSharedPreferences("playback_queue", Context.MODE_PRIVATE)
            .edit().putString("items", "{not json").apply()
        assertTrue(store.load().isEmpty())

        context.getSharedPreferences("playback_queue", Context.MODE_PRIVATE)
            .edit().putString("items", """[{"id":"","url":"u","title":"T"},{"id":"ok","url":"u","title":"T"}]""").apply()
        assertEquals(listOf("ok"), store.load().map { it.id })
    }
}
