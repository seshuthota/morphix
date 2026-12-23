package com.morphix.core.kernel

import com.morphix.core.api.AppEvent
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.coveredMs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `watch time is the user's own time, not video length`() = runTest {
        val history = FakeHistoryRepository()
        var clock = 1_800_000_000_000L
        var paused = false
        val progress = PartProgress(history, FakeCollectionRepository(), pauseHistory = { paused }, emit = {}, now = { clock })
        fun total() = history.watchTime.values.sum()

        suspend fun sample(
            position: Long,
            after: Long,
            speed: Float = 1f,
            playing: Boolean = true,
            skips: List<Pair<Long, Long>> = emptyList(),
        ) {
            clock += after
            progress.onSample(PlaybackInfo(videoId = "v1", positionMs = position, isPlaying = playing, speed = speed), skips)
        }
        sample(0, 0, 2f)
        // 40 s of video at 2x take 20 s.
        repeat(20) { sample((it + 1) * 2_000L, 1_000, 2f) }
        assertEquals(20_000L, total())
        // A seek adds nothing, a skipped sponsor only what was played around it.
        sample(100_000, 500)
        sample(131_000, 1_000, skips = listOf(100_500L to 130_500L))
        sample(132_000, 1_000, playing = false)
        assertEquals(22_000L, total())
        // Standing still adds nothing, and what is left over is written when the video is left.
        sample(132_000, 60_000)
        sample(135_000, 3_000)
        progress.onLeft("v1")
        assertEquals(25_000L, total())
        paused = true
        sample(135_000, 0)
        sample(150_000, 15_000)
        progress.onLeft("v1")
        assertEquals(25_000L, total())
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

    private val collections = FakeCollectionRepository()
    private val history = FakeHistoryRepository()
    private val events = mutableListOf<AppEvent>()
    private var clock = 0L
    private var paused = false
    private val progress = PartProgress(history, collections, { paused }, { events += it }, { clock })

    /** Five lessons of a minute each. */
    private suspend fun lessons() {
        collections.create("Lessons", "course", null, "c1", null)
        for (i in 0L..4L) collections.addPart("c1", "v1", i * 60_000, (i + 1) * 60_000, "Lesson $i")
    }

    private suspend fun sample(position: Long, advance: Long, playing: Boolean = true, ended: Boolean = false) {
        clock += advance
        progress.onSample(PlaybackInfo(videoId = "v1", positionMs = position, isPlaying = playing, isEnded = ended))
    }

    /** Plays from the last position in half-second steps, as the player reports them. */
    private suspend fun play(from: Long, to: Long) {
        sample(from, 0)
        for (position in from + 500..to step 500) sample(position, 500)
    }

    private fun finished() = events.filterIsInstance<AppEvent.PartFinished>().map { it.itemId }

    private fun done(start: Long) = collections.partDone["c1" to "v1@$start"] != null

    @Test
    fun `opening a later lesson does not finish the ones done before`() = runTest {
        lessons()
        for (i in 0L..2L) collections.setPartDone("c1", "v1@${i * 60_000}", true)
        play(240_000, 244_000)
        progress.onLeft("v1")
        assertEquals(emptyList<String>(), finished())
    }

    @Test
    fun `leaving does not finish a lesson done before that was not played to its end`() = runTest {
        lessons()
        collections.setPartDone("c1", "v1@240000", true)
        collections.setPartDone("c1", "v1@0", true)
        play(0, 2_000)
        progress.onLeft("v1")
        assertEquals(emptyList<String>(), finished())
    }

    @Test
    fun `a lesson done earlier finishes again when its end is reached`() = runTest {
        lessons()
        collections.setPartDone("c1", "v1@0", true)
        play(55_000, 62_000)
        assertEquals(listOf("v1@0"), finished())
    }

    @Test
    fun `time played while history is paused is never counted`() = runTest {
        lessons()
        play(0, 500)
        paused = true
        for (i in 1..120) sample(500L + i * 500, 500)
        paused = false
        play(61_000, 63_000)
        assertFalse(done(0))
        assertTrue(coveredMs(history.spans["v1"].orEmpty(), 0, 60_000) <= 500L)
    }

    @Test
    fun `a seek after a long pause is not play`() = runTest {
        lessons()
        play(0, 500)
        sample(500, 100, playing = false)
        sample(60_500, 600_000)
        sample(61_000, 500)
        assertFalse(done(0))
        // The same when the pause itself was never reported.
        sample(121_000, 600_000)
        assertFalse(done(60_000))
    }

    @Test
    fun `an unticked lesson stays unticked until it is played again`() = runTest {
        lessons()
        play(0, 61_000)
        assertTrue(done(0))
        progress.mark(collections.findEntry("c1", "v1@0")!!, done = false)
        play(120_000, 122_000)
        play(0, 5_000)
        assertFalse(done(0))
        play(5_000, 60_000)
        assertTrue(done(0))
    }

    @Test
    fun `only the lesson being played is written`() = runTest {
        lessons()
        play(0, 61_000)
        // The seek writes the second already played of lesson 2; after that only lesson 3 plays.
        sample(130_000, 0)
        collections.partWatched.clear()
        play(130_000, 134_000)
        assertEquals(setOf("c1" to "v1@120000"), collections.partWatched.keys)
    }

    @Test
    fun `a sponsor skipped across the end of a lesson finishes it`() = runTest {
        lessons()
        play(0, 57_000)
        clock += 500
        progress.onSample(PlaybackInfo(videoId = "v1", positionMs = 70_000, isPlaying = true), listOf(57_200L to 69_900L))
        assertEquals(listOf("v1@0"), finished())
    }

    @Test
    fun `the last lesson finishes once when the player ends before the length YouTube gave`() = runTest {
        lessons()
        play(240_000, 299_500)
        sample(299_700, 200)
        sample(299_700, 10, playing = false, ended = true)
        sample(299_700, 500, playing = false, ended = true)
        progress.onLeft("v1")
        assertEquals(listOf("v1@240000"), finished())
    }

    @Test
    fun `a lesson got done but skipped at the end finishes when the video is left`() = runTest {
        lessons()
        play(0, 56_000)
        sample(130_000, 100)
        assertEquals(emptyList<String>(), finished())
        progress.onLeft("v1")
        assertEquals(listOf("v1@0"), finished())
    }

    @Test
    fun `a lesson saved after half of it was watched shows that half`() = runTest {
        lessons()
        history.spans["v1"] = listOf(0L to 30_000L)
        progress.catchUp(collections.findEntry("c1", "v1@0")!!)
        assertEquals(30_000L, collections.partWatched["c1" to "v1@0"])
        assertFalse(done(0))
    }
}
