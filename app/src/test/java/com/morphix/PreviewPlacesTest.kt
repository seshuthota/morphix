package com.morphix

import androidx.navigation3.runtime.NavKey
import com.morphix.navigation.DynamicDestination
import com.morphix.navigation.SettingsDestination
import com.morphix.runtime.definition.ChangedPlaces
import com.morphix.runtime.definition.ChangedScreen
import com.morphix.runtime.definition.defaultExperience
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPlacesTest {
    private val home = ChangedScreen("home", "Home")
    private val library = ChangedScreen("library", "Library")
    private val rust = ChangedScreen("rust", "Rust", added = true)
    private val channel = ChangedScreen("channel", "Channel", opensAlone = false)

    @Test
    fun `a preview opens on the new screen, else stays where the change shows`() {
        assertEquals(rust, ChangedPlaces(listOf(rust, home)).firstToOpen("home"))
        assertNull(ChangedPlaces(listOf(home, library)).firstToOpen("library"))
        assertEquals(home, ChangedPlaces(listOf(home, library)).firstToOpen(null))
        assertNull(ChangedPlaces(listOf(channel)).firstToOpen("home"))
    }

    @Test
    fun `leaving a preview drops the pages of screens only it had, and never a tab's root`() {
        val stack = mutableListOf<NavKey>(
            DynamicDestination("gone_root"),
            DynamicDestination("rust"),
            SettingsDestination,
            DynamicDestination("library"),
        )
        stack.dropMissingScreens(defaultExperience())
        assertEquals(listOf(DynamicDestination("gone_root"), SettingsDestination, DynamicDestination("library")), stack)
    }

    @Test
    fun `a page is left once, however often back is tapped, and a tab's root stays`() {
        val library = DynamicDestination("library")
        val stack = mutableListOf<NavKey>(library, SettingsDestination)
        repeat(3) { stack.leave(SettingsDestination) }
        stack.leave(library)
        assertEquals(listOf<NavKey>(library), stack)
    }

    @Test
    fun `the hint covers only what cannot be seen from here`() {
        assertNull(ChangedPlaces(listOf(home)).hint("home", onVideoPage = false, changesData = false))
        assertTrue(ChangedPlaces(listOf(channel)).hint("home", false, false)!!.contains("Channel"))
        assertNull(ChangedPlaces(videoPage = true).hint(null, onVideoPage = true, changesData = false))
        assertTrue(ChangedPlaces(background = true).hint("home", false, false)!!.startsWith("Nothing to see yet"))
    }
}
