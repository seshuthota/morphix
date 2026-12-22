package com.morphix.data.youtube

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class ChartPlaylistsTest {
    @Test
    fun `music follows the country and falls back to the global chart`() {
        val global = ChartPlaylists.music(null)
        assertNotEquals(global, ChartPlaylists.music("IN"))
        assertEquals(ChartPlaylists.music("IN"), ChartPlaylists.music("in"))
        assertEquals(global, ChartPlaylists.music("AQ"))
    }
}
