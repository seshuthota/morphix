package com.morphix.media

import androidx.media3.common.Player
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.StreamDetails
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {

    private class FakeController : PlaybackController {
        var pauses = 0
        override val playback: StateFlow<PlaybackInfo> = MutableStateFlow(PlaybackInfo(isPlaying = true))
        override val player: StateFlow<Player?> = MutableStateFlow(null)
        override suspend fun play(videoId: String, startPositionMs: Long, audioOnly: Boolean, details: StreamDetails?) = Unit
        override fun togglePlayPause() = Unit
        override fun play() = Unit
        override fun pause() {
            pauses++
        }
        override fun seekTo(positionMs: Long) = Unit
        override fun seekBy(deltaMs: Long) = Unit
        override fun setSpeed(speed: Float) = Unit
        override suspend fun setQuality(height: Int?) = Unit
        override suspend fun setCaptionsEnabled(enabled: Boolean) = Unit
        override fun stop() = Unit
    }

    @Test
    fun `counts down and pauses at zero`() = runTest {
        val controller = FakeController()
        val timer = SleepTimer(controller, this, tickMs = 1_000L)
        timer.start(1)
        runCurrent()
        assertEquals(60_000L, timer.state.value.remainingMs)
        assertEquals("1:00", timer.state.value.label)

        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(30_000L, timer.state.value.remainingMs)
        assertEquals("0:30", timer.state.value.label)

        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(1, controller.pauses)
        assertFalse(timer.state.value.active)
        assertNull(timer.state.value.label)
    }

    @Test
    fun `cancel stops the countdown without pausing`() = runTest {
        val controller = FakeController()
        val timer = SleepTimer(controller, this, tickMs = 1_000L)
        timer.start(5)
        runCurrent()
        assertTrue(timer.state.value.active)

        timer.cancel()
        advanceTimeBy(10 * 60_000L)
        runCurrent()
        assertEquals(0, controller.pauses)
        assertFalse(timer.state.value.active)
    }

    @Test
    fun `end of video is armed and consumed once`() = runTest {
        val controller = FakeController()
        val timer = SleepTimer(controller, this, tickMs = 1_000L)
        timer.startEndOfItem()
        assertTrue(timer.state.value.active)
        assertEquals("End of video", timer.state.value.label)
        assertTrue(timer.shouldStopAtEnd())

        timer.endOfItemReached()
        assertFalse(timer.state.value.active)
        assertFalse(timer.shouldStopAtEnd())
        assertEquals(0, controller.pauses)
    }

    @Test
    fun `a countdown is not an end-of-video timer, and cancel clears either mode`() = runTest {
        val controller = FakeController()
        val timer = SleepTimer(controller, this, tickMs = 1_000L)
        timer.start(5)
        runCurrent()
        assertFalse(timer.shouldStopAtEnd())

        timer.startEndOfItem()
        assertTrue(timer.shouldStopAtEnd())
        timer.cancel()
        assertFalse(timer.state.value.active)
        assertFalse(timer.shouldStopAtEnd())
        assertEquals(0, controller.pauses)
    }

    @Test
    fun `a new duration replaces the old countdown`() = runTest {
        val controller = FakeController()
        val timer = SleepTimer(controller, this, tickMs = 1_000L)
        timer.start(1)
        runCurrent()
        advanceTimeBy(30_000)
        runCurrent()

        timer.start(5)
        runCurrent()
        assertEquals(5, timer.state.value.minutes)
        assertEquals(300_000L, timer.state.value.remainingMs)

        advanceTimeBy(60_001)
        runCurrent()
        assertEquals(0, controller.pauses)
        assertTrue(timer.state.value.active)
    }
}
