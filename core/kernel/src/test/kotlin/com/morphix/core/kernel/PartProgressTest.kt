package com.morphix.core.kernel

import com.morphix.core.api.AppEvent
import com.morphix.core.model.PlaybackInfo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PartProgressTest {

    @Test
    fun `playing a part marks only that part, and a seek does not`() = runTest {
        val history = FakeHistoryRepository()
        val collections = FakeCollectionRepository()
        collections.create("Lessons", "course", null, "c1", null)
        collections.create("Also", "course", null, "c2", null)
        collections.addPart("c1", "v1", 0, 10_000, "Intro")
        collections.addPart("c1", "v1", 10_000, 20_000, "Next")
        collections.addPart("c2", "v1", 0, 10_000, "Intro")
        collections.addPart("c1", "v1", 20_000, null, "Moment")
        val events = mutableListOf<AppEvent>()
        var clock = 0L
        val progress = PartProgress(history, collections, pauseHistory = { false }, emit = { events += it }, now = { clock })

        suspend fun sample(position: Long, advance: Long, skips: List<Pair<Long, Long>> = emptyList()) {
            clock += advance
            progress.onSample(PlaybackInfo(videoId = "v1", positionMs = position, isPlaying = true), skips)
        }

        sample(0, 0)
        sample(60_000, 50)
        assertTrue(history.spans["v1"].orEmpty().isEmpty())
        assertNull(collections.partDone["c1" to "v1@0"])
        assertTrue(events.isEmpty())

        sample(0, 0)
        sample(2_000, 2_000)
        sample(4_000, 2_000)
        sample(6_000, 2_000)
        sample(8_000, 2_000)
        sample(9_000, 1_000)
        assertNull(collections.partDone["c1" to "v1@10000"])
        assertTrue(events.isEmpty())

        sample(10_000, 1_000)
        assertEquals(1L, collections.partDone["c1" to "v1@0"])
        assertEquals(1L, collections.partDone["c2" to "v1@0"])
        assertNull(collections.partDone["c1" to "v1@10000"])
        assertNull(collections.partDone["c1" to "v1@20000"])
        assertEquals(2, events.filterIsInstance<AppEvent.PartFinished>().size)
        assertEquals(setOf("c1", "c2"), events.filterIsInstance<AppEvent.PartFinished>().map { it.collectionId }.toSet())

        val again = events.size
        sample(11_000, 1_000)
        assertEquals(again, events.size)

        sample(0, 100)
        sample(10_000, 10_000)
        assertEquals(again + 2, events.size)
    }

    @Test
    fun `a sponsor skip counts and leaving finishes a done part`() = runTest {
        val history = FakeHistoryRepository()
        val collections = FakeCollectionRepository()
        collections.create("Lessons", null, null, "c1", null)
        collections.addPart("c1", "v1", 0, 10_000, "Intro")
        val events = mutableListOf<AppEvent>()
        var clock = 0L
        val progress = PartProgress(history, collections, pauseHistory = { false }, emit = { events += it }, now = { clock })
        progress.onSample(PlaybackInfo(videoId = "v1", positionMs = 0, isPlaying = true))
        clock += 100
        progress.onSample(
            PlaybackInfo(videoId = "v1", positionMs = 8_000, isPlaying = true),
            skips = listOf(0L to 8_000L),
        )
        clock += 1_200
        progress.onSample(PlaybackInfo(videoId = "v1", positionMs = 9_200, isPlaying = true))
        assertEquals(1L, collections.partDone["c1" to "v1@0"])
        assertTrue(events.isEmpty())
        progress.onLeft("v1")
        assertEquals(1, events.filterIsInstance<AppEvent.PartFinished>().size)
    }

    @Test
    fun `paused history stores nothing`() = runTest {
        val history = FakeHistoryRepository()
        val collections = FakeCollectionRepository()
        collections.create("Lessons", null, null, "c1", null)
        collections.addPart("c1", "v1", 0, 10_000, "Intro")
        var clock = 0L
        val progress = PartProgress(
            history,
            collections,
            pauseHistory = { true },
            emit = {},
            now = { clock },
        )
        progress.onSample(PlaybackInfo(videoId = "v1", positionMs = 0, isPlaying = true))
        clock += 3_000
        progress.onSample(PlaybackInfo(videoId = "v1", positionMs = 3_000, isPlaying = true))
        assertTrue(history.spans.isEmpty())
        assertNull(collections.partDone["c1" to "v1@0"])
    }
}
