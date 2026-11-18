package com.morphix.media

import com.morphix.core.model.PlaybackFailure
import com.morphix.core.model.PlaybackFailure.Kind
import kotlin.test.assertIs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlaybackRecoveryPolicyTest {

    private fun failure(kind: Kind) = PlaybackFailure(kind, "technical")

    @Test
    fun `a network failure retries three times then stops`() {
        val policy = PlaybackRecoveryPolicy(maxAttempts = 3, debounceMs = 1_500)
        repeat(3) { index ->
            val decision = assertIs<PlaybackRecoveryPolicy.Decision.Retry>(
                policy.onFailure("v1", failure(Kind.Network))
            )
            assertEquals(index + 1, decision.attempt)
            assertEquals(1_500L, decision.waitMs)
        }
        val stopped = assertIs<PlaybackRecoveryPolicy.Decision.Stop>(policy.onFailure("v1", failure(Kind.Network)))
        assertEquals(Kind.Network, stopped.failure.kind)
    }

    @Test
    fun `a refused stream retries, a decoder failure does not`() {
        val policy = PlaybackRecoveryPolicy()
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v1", failure(Kind.RefusedStream)))
        assertIs<PlaybackRecoveryPolicy.Decision.Stop>(policy.onFailure("v1", failure(Kind.Decoder)))
        assertIs<PlaybackRecoveryPolicy.Decision.Stop>(policy.onFailure("v1", failure(Kind.UnsupportedFormat)))
        assertIs<PlaybackRecoveryPolicy.Decision.Stop>(policy.onFailure("v1", failure(Kind.NoStreams)))
    }

    @Test
    fun `a new video starts with a fresh count`() {
        val policy = PlaybackRecoveryPolicy(maxAttempts = 1)
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v1", failure(Kind.Network)))
        assertIs<PlaybackRecoveryPolicy.Decision.Stop>(policy.onFailure("v1", failure(Kind.Network)))
        // Another video is not punished for the first one's attempts.
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v2", failure(Kind.Network)))
    }

    @Test
    fun `a successful ready resets the count for that video`() {
        val policy = PlaybackRecoveryPolicy(maxAttempts = 1)
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v1", failure(Kind.Network)))
        policy.reset("v1")
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v1", failure(Kind.Network)))
    }

    @Test
    fun `reset with no id clears everything`() {
        val policy = PlaybackRecoveryPolicy(maxAttempts = 1)
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v1", failure(Kind.Network)))
        policy.reset()
        assertIs<PlaybackRecoveryPolicy.Decision.Retry>(policy.onFailure("v1", failure(Kind.Network)))
    }
}
