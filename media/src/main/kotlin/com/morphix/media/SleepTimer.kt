package com.morphix.media

import java.util.Locale
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "Stop playing in N minutes." One timer for the app; it pauses whatever is playing when it
 * expires, so it keeps working after the video screen is closed. Only the countdown mode exists;
 * "pause at the end of this video" and "close the app" are not wired yet.
 */
@Singleton
class SleepTimer(
    private val controller: PlaybackController,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val tickMs: Long = 1_000L
) {
    data class State(
        /** The chosen duration, or null when the timer is off. */
        val minutes: Int? = null,
        val remainingMs: Long = 0L
    ) {
        val active: Boolean get() = minutes != null

        /** `m:ss` for the UI, or null when off. */
        val label: String?
            get() = if (!active) {
                null
            } else {
                val total = ((remainingMs + 999) / 1_000).toInt()
                String.format(Locale.US, "%d:%02d", total / 60, total % 60)
            }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /** Starts (or replaces) a countdown. At zero it pauses playback and turns itself off. */
    @Synchronized
    fun start(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        job?.cancel()
        val total = minutes * 60_000L
        _state.value = State(minutes, total)
        job = scope.launch {
            var remaining = total
            while (remaining > 0) {
                delay(tickMs)
                remaining = (remaining - tickMs).coerceAtLeast(0)
                _state.value = State(minutes, remaining)
            }
            controller.pause()
            _state.value = State()
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        job = null
        _state.value = State()
    }
}
