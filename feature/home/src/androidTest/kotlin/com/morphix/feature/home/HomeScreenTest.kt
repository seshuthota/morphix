package com.morphix.feature.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem
import org.junit.Rule
import org.junit.Test

class HomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun feedAndContinueWatchingRender() {
        var opened: String? = null
        compose.setContent {
            MorphixTheme {
                HomeContent(
                    state = HomeUiState(
                        feed = listOf(
                            VideoItem(
                                id = "abc12345678",
                                url = "https://youtube.com/watch?v=abc12345678",
                                title = "A fresh upload",
                                channelName = "Test Channel",
                                durationSec = 120,
                                viewCount = 1_000,
                            ),
                        ),
                        continueWatching = listOf(
                            HistoryEntry(
                                videoId = "resume12345",
                                title = "Resume me",
                                channelName = "Test Channel",
                                durationMs = 600_000,
                                positionMs = 120_000,
                            ),
                        ),
                        hasSubscriptions = true,
                        isInitialLoading = false,
                    ),
                    onRefresh = {},
                    onVideoClick = { id, _ -> opened = id },
                    onChannelClick = {},
                    onOpenLibrary = {},
                )
            }
        }

        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithText("Latest").assertIsDisplayed()
        compose.onNodeWithText("A fresh upload").assertIsDisplayed()
        compose.onNodeWithText("Resume me").assertIsDisplayed()
        compose.onNodeWithText("A fresh upload").performClick()
        assert(opened == "abc12345678")
    }

    @Test
    fun emptyStatePointsToImport() {
        compose.setContent {
            MorphixTheme {
                HomeContent(
                    state = HomeUiState(hasSubscriptions = false, isInitialLoading = false),
                    onRefresh = {},
                    onVideoClick = { _, _ -> },
                    onChannelClick = {},
                    onOpenLibrary = {},
                )
            }
        }
        compose.onNodeWithText("No subscriptions yet").assertIsDisplayed()
        compose.onNodeWithText("Import subscriptions").assertIsDisplayed()
    }
}
