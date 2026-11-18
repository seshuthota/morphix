package com.morphix.media

import com.morphix.core.model.PlaybackFailure

/**
 * Decides whether a playback failure should be retried. A refused stream or a network drop is
 * often transient, so it is re-resolved after a short pause, at most [maxAttempts] times for the
 * same video; a format or decoder failure is not retried because it would fail the same way.
 * A successful ready, a new video or an explicit play resets the count.
 */
class PlaybackRecoveryPolicy(private val maxAttempts: Int = 3, private val debounceMs: Long = 1_500L) {
    sealed interface Decision {
        data class Retry(val waitMs: Long, val attempt: Int) : Decision

        data class Stop(val failure: PlaybackFailure) : Decision
    }

    private var videoId: String? = null
    private var attempts = 0

    /** Forgets the attempts for [videoId], or for everything when it is null. */
    @Synchronized
    fun reset(videoId: String? = null) {
        if (videoId == null || videoId == this.videoId) {
            this.videoId = null
            attempts = 0
        }
    }

    @Synchronized
    fun onFailure(videoId: String, failure: PlaybackFailure): Decision {
        if (videoId != this.videoId) {
            this.videoId = videoId
            attempts = 0
        }
        if (!failure.retryable || attempts >= maxAttempts) return Decision.Stop(failure)
        attempts++
        return Decision.Retry(waitMs = debounceMs, attempt = attempts)
    }
}
