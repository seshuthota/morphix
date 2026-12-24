package com.morphix.media

import com.morphix.core.model.CaptionTrack
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class CaptionReaderTest {
    private fun track(language: String, auto: Boolean = false) =
        CaptionTrack("https://example.com/$language-$auto", language, language, "text/vtt", auto)

    private fun picked(vararg tracks: CaptionTrack) = CaptionReader.spokenTrack(tracks.toList())

    @Test
    fun `the language that is spoken wins, written before automatic`() {
        assertEquals(track("en-GB"), picked(track("de"), track("en", auto = true), track("en-GB")))
        assertEquals(track("hi", auto = true), picked(track("en"), track("hi", auto = true)))
        assertEquals(track("en"), picked(track("de"), track("en")))
        assertEquals(track("de"), picked(track("de"), track("fr")))
        assertNull(picked())
    }
}
