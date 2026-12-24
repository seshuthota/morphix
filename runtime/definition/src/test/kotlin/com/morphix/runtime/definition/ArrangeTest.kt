package com.morphix.runtime.definition

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ArrangeTest {
    private val experience = defaultExperience()

    private fun Experience.with(edit: ArrangeEdit?): Experience =
        assertIs<PatchResult.Applied>(DefinitionPipeline.apply(this, Patch(assertNotNull(edit).ops))).experience

    private fun Experience.titles(group: Int, screen: String = DefaultIds.HOME) =
        Arrange.groups(this, screen, DefaultIds.HOME_TAB)[group].sections.map { it.title }

    @Test
    fun `a tabs screen offers the shown tab's sections and the tabs`() {
        assertEquals(listOf("Continue watching", "For you"), experience.titles(0))
        assertEquals(listOf("Home", "Music", "Live", "Gaming"), experience.titles(1))
        assertEquals(listOf(false, true), Arrange.groups(experience, DefaultIds.HOME).map { it.isTabs })
    }

    @Test
    fun `an endless list stays last`() {
        val (watching, forYou) = Arrange.groups(experience, DefaultIds.HOME)[0].sections
        assertNull(watching.down)
        assertNull(forYou.up)
        assertTrue(forYou.staysLast)
        assertFalse(watching.staysLast)
    }

    @Test
    fun `moving takes one step in either direction and is reversible`() {
        val music = Arrange.groups(experience, DefaultIds.HOME)[1].sections[1]
        val down = experience.with(music.down)
        assertEquals(listOf("Home", "Live", "Music", "Gaming"), down.titles(1))
        assertEquals(experience, down.with(Arrange.groups(down, DefaultIds.HOME)[1].sections[2].up))
        assertEquals(listOf("Music", "Home", "Live", "Gaming"), experience.with(music.up).titles(1))
    }

    @Test
    fun `removing stops where the layout would break`() {
        var now = experience
        repeat(10) { now = Arrange.groups(now, DefaultIds.HOME).last { it.isTabs }.sections.last().remove?.let { now.with(it) } ?: now }
        assertEquals(2, now.titles(1).size)
        assertTrue(Arrange.groups(now, DefaultIds.HOME).last().sections.all { it.remove == null })
    }

    @Test
    fun `card style belongs to the section that holds the list, not to a carousel or an outer tab`() {
        val (body, tabs) = Arrange.groups(experience, DefaultIds.HOME)
        assertTrue(body.sections[0].cardStyles.isEmpty())
        assertEquals("feed", body.sections[1].cardStyle)
        assertTrue(tabs.sections[0].cardStyles.isEmpty())
        val compact = experience.with(body.sections[1].cardStyles.single { it.name == "compact" }.edit)
        assertEquals("compact", Arrange.groups(compact, DefaultIds.HOME)[0].sections[1].cardStyle)
    }

    @Test
    fun `renaming refuses blank, long and unchanged names`() {
        assertEquals(
            listOf("Continue watching", "Mine"),
            experience.with(Arrange.rename(experience, DefaultIds.FOR_YOU_SECTION, " Mine ")).titles(0),
        )
        listOf("  ", "For you", "x".repeat(61)).forEach { assertNull(Arrange.rename(experience, DefaultIds.FOR_YOU_SECTION, it)) }
    }

    @Test
    fun `every edit offered on every stock screen applies`() {
        experience.screens.forEach { screen ->
            Arrange.groups(experience, screen.id).flatMap { it.sections }.forEach { section ->
                (
                    listOfNotNull(section.up, section.down, section.remove) + section.cardStyles.map {
                        it.edit
                    }
                    ).forEach { experience.with(it) }
            }
        }
    }
}
