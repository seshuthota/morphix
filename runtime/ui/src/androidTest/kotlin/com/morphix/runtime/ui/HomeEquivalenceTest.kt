package com.morphix.runtime.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morphix.core.api.Row
import com.morphix.core.api.WatchState
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.engine.ScreenSnapshot
import com.morphix.runtime.engine.SourceState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The Phase 2 `HomeScreenTest`, ported to the renderer and the default definition. Same
 * assertions: Continue watching, Latest, a tap opens the video, the empty state points to import.
 */
class HomeEquivalenceTest {
    @get:Rule
    val compose = createComposeRule()

    private val home = defaultExperience().screen(DefaultIds.HOME)!!

    @Test
    fun feedAndContinueWatchingRender() {
        var opened: String? = null
        val fresh = Row.Video(
            id = "abc12345678",
            url = "https://youtube.com/watch?v=abc12345678",
            title = "A fresh upload",
            channelName = "Test Channel",
            durationSec = 120,
            viewCount = 1_000,
        )
        val resume = Row.Video(
            id = "resume12345",
            url = "https://youtube.com/watch?v=resume12345",
            title = "Resume me",
            channelName = "Test Channel",
            durationSec = 600,
            positionMs = 120_000,
            watchState = WatchState.InProgress,
        )
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot = ScreenSnapshot(
                        loaded = true,
                        screen = home,
                        sources = mapOf(
                            DefaultIds.FOR_YOU_LIST to SourceState(listOf(fresh), hasLoaded = true),
                            DefaultIds.CONTINUE_LIST to SourceState(listOf(resume), hasLoaded = true),
                        ),
                    ),
                    actions = RenderActions(onItemClick = { _, row -> opened = (row as Row.Video).id }),
                    onRefresh = {},
                    onLoadMore = {},
                )
            }
        }

        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithText("Latest").assertIsDisplayed()
        compose.onNodeWithText("A fresh upload").assertIsDisplayed()
        compose.onNodeWithText("Resume me").assertIsDisplayed()
        compose.onNodeWithText("A fresh upload").performClick()
        assertEquals("abc12345678", opened)
    }

    @Test
    fun emptyStatePointsToImport() {
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot = ScreenSnapshot(
                        loaded = true,
                        screen = home,
                        sources = mapOf(
                            DefaultIds.FOR_YOU_LIST to SourceState(hasLoaded = true),
                            DefaultIds.CONTINUE_LIST to SourceState(hasLoaded = true),
                        ),
                    ),
                    actions = RenderActions(),
                    onRefresh = {},
                    onLoadMore = {},
                )
            }
        }
        compose.onNodeWithText("Nothing here yet").assertIsDisplayed()
        compose.onNodeWithText("Import subscriptions").assertIsDisplayed()
    }
}
