package com.morphix.media

import java.util.Locale
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "Stop playing in N minutes" or "stop at the end of this video." One timer for the app; the
 * countdown pauses whatever is playing when it expires, and the end-of-video mode makes the kernel
 * skip queue/autoplay after the current item. It keeps working after the video screen is closed.
 *
 * The close-app countdown stops playback and asks the app to finish; the UI collects
 * [closeRequests].
 */
@Singleton
class SleepTimer(
    private val controller: PlaybackController,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val tickMs: Long = 1_000L
) {
    enum class Mode { Off, Countdown, EndOfItem, CloseApp }

    data class State(
        val mode: Mode = Mode.Off,
        /** The chosen duration for [Mode.Countdown]. */
        val minutes: Int? = null,
        val remainingMs: Long = 0L
    ) {
        val active: Boolean get() = mode != Mode.Off

        /** `m:ss` for a countdown, a fixed label for the other modes, null when off. */
        val label: String?
            get() = when (mode) {
                Mode.Off -> null
                Mode.EndOfItem -> "End of video"
                Mode.CloseApp -> "Close app · ${countdownLabel(remainingMs)}"
                Mode.Countdown -> countdownLabel(remainingMs)
            }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    private val _closeRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Fires when a close-app countdown reaches zero. The activity finishes when it collects. */
    val closeRequests: SharedFlow<Unit> = _closeRequests.asSharedFlow()

    /** Starts (or replaces) a countdown. At zero it pauses playback and turns itself off. */
    @Synchronized
    fun start(minutes: Int) = startCountdown(minutes, Mode.Countdown)

    /** Stops playback and asks the app to finish at zero. */
    @Synchronized
    fun startCloseApp(minutes: Int) = startCountdown(minutes, Mode.CloseApp)

    private fun startCountdown(minutes: Int, mode: Mode) {
        if (minutes <= 0) {
            cancel()
            return
        }
        job?.cancel()
        val total = minutes * 60_000L
        _state.value = State(mode, minutes, total)
        job = scope.launch {
            var remaining = total
            while (remaining > 0) {
                delay(tickMs)
                remaining = (remaining - tickMs).coerceAtLeast(0)
                _state.value = State(mode, minutes, remaining)
            }
            if (mode == Mode.CloseApp) {
                controller.stop()
                _closeRequests.tryEmit(Unit)
            } else {
                controller.pause()
            }
            _state.value = State()
        }
    }

    /** Stops after the current video instead of letting the queue or autoplay continue. */
    @Synchronized
    fun startEndOfItem() {
        job?.cancel()
        job = null
        _state.value = State(Mode.EndOfItem)
    }

    /** True while the kernel should not start another video after this one. */
    fun shouldStopAtEnd(): Boolean = _state.value.mode == Mode.EndOfItem

    /** The kernel calls this once the current video has ended and no continuation was started. */
    @Synchronized
    fun endOfItemReached() {
        if (_state.value.mode == Mode.EndOfItem) _state.value = State()
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        job = null
        _state.value = State()
    }
}

private fun countdownLabel(remainingMs: Long): String {
    val total = ((remainingMs + 999) / 1_000).toInt()
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}
