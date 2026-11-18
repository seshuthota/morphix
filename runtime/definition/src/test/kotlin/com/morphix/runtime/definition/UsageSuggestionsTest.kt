package com.morphix.runtime.definition

import com.morphix.core.api.Sources
import com.morphix.core.api.UsageLog
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test

class UsageSuggestionsTest {
    private val today = 20_400L
    private val home = defaultExperience()

    /** A week of opening Home every day, watching from For you and never from Continue watching. */
    private fun week(searches: Map<String, List<Long>> = emptyMap()): UsageLog {
        val days = (today - 6..today).toList()
        return UsageLog(
            shownDays = mapOf(DefaultIds.CONTINUE_LIST to days, DefaultIds.FOR_YOU_LIST to days),
            clickDays = mapOf(DefaultIds.FOR_YOU_LIST to days.flatMap { listOf(it, it) }),
            searches = searches,
        )
    }

    @Test
    fun `after a simulated week it offers to remove the section never opened, and applies only on confirm`() {
        val suggestions = UsageSuggestions.compute(home, week(), today)
        val remove = suggestions.single()
        assertEquals("remove:${DefaultIds.CONTINUE_SECTION}", remove.id)
        assertTrue(remove.reason.contains("7 of the last 14 days"), remove.reason)

        // Computing changed nothing; the user's confirm is the apply.
        assertTrue(home.findNode(DefaultIds.CONTINUE_SECTION) != null)
        val applied = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(home, remove.patch)).experience
        assertNull(applied.findNode(DefaultIds.CONTINUE_SECTION))
        assertTrue(applied.findNode(DefaultIds.FOR_YOU_LIST) != null)
        assertTrue(UsageSuggestions.compute(applied, week(), today).isEmpty(), "nothing left to suggest")
    }

    @Test
    fun `a repeated search becomes a Home shelf`() {
        val log = week(searches = mapOf("rust tutorial" to listOf(today - 5, today - 3, today - 3)))
        val shelf = UsageSuggestions.compute(home, log, today).single { it.id.startsWith("search:") }
        assertEquals("search:rust_tutorial", shelf.id)
        val applied = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(home, shelf.patch)).experience
        val source = applied.dataSources.getValue("search_rust_tutorial")
        assertEquals(Sources.SEARCH, source.source)
        assertEquals(JsonPrimitive("rust tutorial"), source.params["text"])
        val tab = applied.findNode(DefaultIds.HOME_TAB)!!.second as Node.Container
        assertEquals("search_rust_tutorial_section", tab.children.first().id)
        assertTrue(UsageSuggestions.compute(applied, log, today).none { it.id == shelf.id }, "an existing shelf is not offered again")
    }

    @Test
    fun `too little usage, taps, old days and a recent Not now suggest nothing`() {
        val few = (today - 3..today).toList()
        assertTrue(UsageSuggestions.compute(home, UsageLog(shownDays = mapOf(DefaultIds.CONTINUE_LIST to few)), today).isEmpty())
        val tapped = week().copy(clickDays = mapOf(DefaultIds.CONTINUE_LIST to listOf(today - 2)))
        assertTrue(UsageSuggestions.compute(home, tapped, today).none { it.id.contains(DefaultIds.CONTINUE_SECTION) })
        val old = UsageLog(shownDays = mapOf(DefaultIds.CONTINUE_LIST to (today - 40..today - 20).toList()))
        assertTrue(UsageSuggestions.compute(home, old, today).isEmpty())
        val oneDaySearches = UsageLog(searches = mapOf("chess" to listOf(today, today, today)))
        assertTrue(UsageSuggestions.compute(home, oneDaySearches, today).isEmpty(), "one busy day is not a habit")

        val snoozed = week().copy(dismissed = mapOf("remove:${DefaultIds.CONTINUE_SECTION}" to today - 3))
        assertTrue(UsageSuggestions.compute(home, snoozed, today).isEmpty())
        val expired = week().copy(dismissed = mapOf("remove:${DefaultIds.CONTINUE_SECTION}" to today - UsageSuggestions.SNOOZE_DAYS))
        assertEquals(1, UsageSuggestions.compute(home, expired, today).size)
    }

    @Test
    fun `search slugs are id safe`() {
        assertEquals("c_tutorial", UsageSuggestions.slug("C++ tutorial!"))
        assertNull(UsageSuggestions.slug("日本語"))
    }
}
