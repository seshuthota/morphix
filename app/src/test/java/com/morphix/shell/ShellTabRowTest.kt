package com.morphix.shell

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.morphix.OwnFeedActions
import com.morphix.ShellTabRow
import com.morphix.TopPlace
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.NavLabels
import com.morphix.runtime.definition.NavTab
import com.morphix.runtime.definition.OwnFeed
import com.morphix.runtime.definition.TabIcon
import com.morphix.runtime.definition.defaultExperience
import com.morphix.topPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xhdpi")
class ShellTabRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val experience = defaultExperience().let { e ->
        e.copy(navigation = e.navigation.copy(tabs = e.navigation.tabs + NavTab("ai", "ai_feed", "AI research", TabIcon.Explore)))
    }
    private val places = topPlaces(experience, experience.navigation.tabs.first(), DefaultIds.HOME)

    @Test
    fun `the row holds the tabs, then what else the start screen has`() {
        assertEquals(
            listOf("Home", "Subscriptions", "Library", "AI research", "Music", "Live", "Gaming"),
            places.map { it.label },
        )
        assertEquals(DefaultIds.HOME_TAB, places.first().section)
        assertNull("another screen's inner tabs stay on that screen", places[2].section)
        assertEquals(places.size, places.map { it.key }.toSet().size)
        val library = experience.navigation.tabs.first { it.id == "library" }
        assertEquals("AI research", topPlaces(experience, library, DefaultIds.LIBRARY)[3].label)
    }

    @Test
    fun `a tap opens a place, and the open one is scrolled into view`() {
        var open by mutableStateOf(places.first())
        var asked = 0
        compose.setContent {
            MorphixTheme {
                ShellTabRow(places, open.key, NavLabels.Always, { open = it }, { asked++ }, rememberScrollState())
            }
        }
        compose.onNodeWithTag("nav-tab:home").assertIsSelected()
        compose.onNodeWithTag("nav-tab:${places.last().key}").assertIsNotDisplayed()
        compose.onNodeWithTag("add-feed").performClick()
        assertEquals(1, asked)

        compose.runOnIdle { open = places.last() }
        compose.waitForIdle()
        compose.onNodeWithText("Gaming").assertIsDisplayed()
        compose.onNodeWithTag("nav-tab:${places.last().key}").assertIsSelected()

        compose.onNodeWithTag("nav-tab:library").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Library", open.label) }
    }

    @Test
    fun `icons alone still name themselves, and a place without an icon keeps its name`() {
        val few: List<TopPlace> = listOf(places.first(), places.last())
        compose.setContent {
            MorphixTheme { ShellTabRow(few, "home", NavLabels.Never, {}, null, rememberScrollState()) }
        }
        compose.onNodeWithContentDescription("Home").assertIsDisplayed()
        compose.onNodeWithText("Home").assertDoesNotExist()
        compose.onNodeWithText("Gaming").assertIsDisplayed()
        compose.onNodeWithTag("add-feed").assertDoesNotExist()
    }

    @Test
    fun `a feed offers Remove only where the layout can do without it`() {
        val done = mutableListOf<String>()
        var needed by mutableStateOf(false)
        compose.setContent {
            MorphixTheme {
                OwnFeedActions(OwnFeed("AI", "ai_feed", "ai_feed", null), { done += "change" }, {}, { done += "remove" }.takeIf { !needed })
            }
        }
        compose.onNodeWithTag("feed-rename").assertIsDisplayed()
        compose.onNodeWithTag("feed-change").performClick()
        compose.onNodeWithTag("feed-remove").performClick()
        compose.runOnIdle {
            assertEquals(listOf("change", "remove"), done)
            needed = true
        }
        compose.onNodeWithTag("feed-remove").assertDoesNotExist()
    }
}
