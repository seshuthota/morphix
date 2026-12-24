package com.morphix.runtime.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morphix.core.api.Row
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.engine.ScreenSnapshot
import com.morphix.runtime.engine.SourceState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The Phase 2 Library screen, ported to the default definition. History, subscriptions and
 * collections are all reachable, and each one's tap reports the right row (the shell turns a
 * collection row into `navigate` with `collectionId`).
 */
class LibraryEquivalenceTest {
    @get:Rule
    val compose = createComposeRule()

    private val library = defaultExperience().screen(DefaultIds.LIBRARY)!!

    @Test
    fun historySubscriptionsAndCollectionsWork() {
        var opened: String? = null
        var selected by mutableStateOf<String?>(null)
        val history = Row.Video(
            id = "hist1",
            url = "https://youtube.com/watch?v=hist1",
            title = "Watched last week",
            channelName = "Test Channel",
        )
        val channel = Row.Channel(
            id = "UC1",
            url = "https://youtube.com/@one",
            name = "One channel",
        )
        val collection = Row.Collection(
            id = "c1",
            name = "Kotlin course",
            itemCount = 4,
            completedCount = 2,
        )
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot = ScreenSnapshot(
                        loaded = true,
                        screen = library,
                        sources = mapOf(
                            DefaultIds.LIBRARY_HISTORY_LIST to SourceState(listOf(history), hasLoaded = true),
                            DefaultIds.LIBRARY_CHANNELS to SourceState(listOf(channel), hasLoaded = true),
                            DefaultIds.LIBRARY_COLLECTIONS to SourceState(listOf(collection), hasLoaded = true),
                        ),
                        selectedTabId = selected,
                    ),
                    actions = RenderActions(
                        onItemClick = { _, row ->
                            opened = when (row) {
                                is Row.Video -> row.id
                                is Row.Channel -> row.id
                                is Row.Playlist -> row.id
                                is Row.Collection -> row.id
                                is Row.Day -> row.day.toString()
                            }
                        },
                        onSelectTab = { selected = it },
                    ),
                    onRefresh = {},
                    onLoadMore = {},
                )
            }
        }

        compose.onNodeWithTag("tab:${DefaultIds.LIBRARY_HISTORY_SECTION}").assertIsDisplayed()
        compose.onNodeWithText("Watched last week").assertIsDisplayed()
        compose.onNodeWithText("Watched last week").performClick()
        assertEquals("hist1", opened)

        compose.onNodeWithTag("tab:${DefaultIds.LIBRARY_SUBSCRIPTIONS_SECTION}").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("One channel").assertIsDisplayed()
        compose.onNodeWithText("One channel").performClick()
        assertEquals("UC1", opened)

        compose.onNodeWithTag("tab:${DefaultIds.LIBRARY_COLLECTIONS_SECTION}").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Kotlin course").assertIsDisplayed()
        compose.onNodeWithText("4 items · 2 watched").assertIsDisplayed()
        compose.onNodeWithText("Kotlin course").performClick()
        assertEquals("c1", opened)
    }
}
