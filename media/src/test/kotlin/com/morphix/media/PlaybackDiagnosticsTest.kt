package com.morphix.media

import com.morphix.core.model.PlaybackFailure
import com.morphix.core.model.PlaybackFailure.Kind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackDiagnosticsTest {

    private fun failure(kind: Kind = Kind.Network) = PlaybackFailure(kind, "technical detail")

    @Test
    fun `keeps the newest failures first and caps the list`() {
        val diagnostics = PlaybackDiagnostics(maxEntries = 3)
        (1..5).forEach { diagnostics.record("v$it", failure(), atMs = it.toLong()) }

        val recent = diagnostics.recent()
        assertEquals(listOf("v5", "v4", "v3"), recent.map { it.videoId })
        assertEquals(3, recent.size)
    }

    @Test
    fun `the text names the kind, the video and the detail`() {
        val diagnostics = PlaybackDiagnostics()
        diagnostics.record("v1", PlaybackFailure(Kind.RefusedStream, "code 2004: bad status"), atMs = 0)
        val text = diagnostics.asText()
        assertTrue(text.contains("RefusedStream"))
        assertTrue(text.contains("video=v1"))
        assertTrue(text.contains("code 2004"))
    }

    @Test
    fun `an empty log says so and clear removes entries`() {
        val diagnostics = PlaybackDiagnostics()
        assertTrue(diagnostics.asText().contains("No playback failures"))
        diagnostics.record("v1", failure())
        diagnostics.clear()
        assertTrue(diagnostics.recent().isEmpty())
        assertFalse(diagnostics.asText().contains("v1"))
    }

    @Test
    fun `the limit applies to recent as well`() {
        val diagnostics = PlaybackDiagnostics()
        (1..10).forEach { diagnostics.record(null, failure(), atMs = it.toLong()) }
        assertEquals(5, diagnostics.recent(limit = 5).size)
    }
}
