package com.morphix.runtime.definition

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ChangedPlacesTest {
    private val before = defaultExperience()

    private fun after(patch: Patch): ChangedPlaces =
        ChangedPlaces.between(before, assertIs<PatchResult.Applied>(DefinitionPipeline.apply(before, patch)).experience)

    @Test
    fun `nothing changed, nothing to show`() {
        assertEquals(ChangedPlaces(), ChangedPlaces.between(before, before))
    }

    @Test
    fun `a component change names its screen`() {
        val places = after(DemoPatches.compactList)
        assertEquals(listOf(DefaultIds.HOME), places.screens.map { it.id })
        assertFalse(places.everywhere || places.videoPage || places.background)
    }

    @Test
    fun `a new data source query changes every screen that lists it`() {
        val source = before.dataSources.getValue(DefaultIds.FOR_YOU_SOURCE)
        val places = after(Patch(listOf(PatchOp.SetDataSource(DefaultIds.FOR_YOU_SOURCE, source.copy(limit = source.limit - 1)))))
        assertTrue(DefaultIds.HOME in places.screens.map { it.id })
        assertTrue(places.screens.none { it.added })
    }

    @Test
    fun `theme and rules show everywhere, the video page is its own place`() {
        assertTrue(after(DemoPatches.theme).everywhere)
        assertTrue(after(DemoPatches.hideShorts).everywhere)
        assertTrue(after(DemoPatches.slimVideoScreen).videoPage)
    }

    @Test
    fun `new screens come first and a channel page cannot be opened alone`() {
        val extra = Screen("extra", "Extra", Node.Container("extra_root", ContainerKind.Column))
        val changed = before.copy(screens = before.screens.map { it.copy(title = it.title + "!") } + extra)
        val screens = ChangedPlaces.between(before, changed).screens
        assertEquals("extra", screens.first().id)
        assertTrue(screens.first().added)
        assertFalse(screens.single { it.id == SearchAndChannel.CHANNEL }.opensAlone)
    }
}
