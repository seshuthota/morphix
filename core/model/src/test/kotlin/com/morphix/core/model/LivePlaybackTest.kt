package com.morphix.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LivePlaybackTest {
    @Test
    fun `a few seconds behind the newest part is live, a minute is not`() {
        assertTrue(LivePlayback(windowMs = 30_000, behindMs = 5_000).atEdge)
        assertFalse(LivePlayback(windowMs = 3_600_000, behindMs = 60_000).atEdge)
    }

    @Test
    fun `only a stream that keeps minutes gets a seek bar`() {
        assertFalse(LivePlayback(windowMs = 30_000).canSeek)
        assertTrue(LivePlayback(windowMs = 3_600_000).canSeek)
    }

    @Test
    fun `the seek bar covers the window of a stream and the length of a video`() {
        assertEquals(3_600_000, PlaybackInfo(live = LivePlayback(windowMs = 3_600_000)).seekableMs)
        assertEquals(90_000, PlaybackInfo(durationMs = 90_000).seekableMs)
    }

    @Test
    fun `an unavailable video says why`() {
        val reason = "This live stream recording is not available."
        val failure = PlaybackFailure.from(SourceError.ContentUnavailable(reason))
        assertEquals(reason, failure.userMessage)
        assertFalse(failure.retryable)
        assertEquals("This video isn't available on YouTube.", PlaybackFailure.from(SourceError.ContentUnavailable()).userMessage)
    }
}
