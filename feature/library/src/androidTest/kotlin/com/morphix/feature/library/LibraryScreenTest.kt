package com.morphix.feature.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.Subscription
import org.junit.Rule
import org.junit.Test

class LibraryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun historyAndSubscriptionsRender() {
        compose.setContent {
            MorphixTheme {
                LibraryContent(
                    state = LibraryUiState(
                        history = listOf(
                            HistoryEntry(
                                videoId = "abc12345678",
                                title = "Watched video",
                                channelName = "Channel",
                                durationMs = 600_000,
                                positionMs = 120_000,
                            ),
                        ),
                        subscriptions = listOf(
                            Subscription(
                                channelId = "UC1",
                                url = "https://youtube.com/channel/UC1",
                                name = "Subscribed Channel",
                            ),
                        ),
                    ),
                    snackbar = SnackbarHostState(),
                    onImportClick = {},
                    onExportClick = {},
                    onOpenSettings = {},
                    onVideoClick = { _, _ -> },
                    onChannelClick = {},
                    onDeleteHistory = {},
                    onClearHistory = {},
                    onUnsubscribe = {},
                )
            }
        }

        compose.onNodeWithText("Watch history").assertIsDisplayed()
        compose.onNodeWithText("Watched video").assertIsDisplayed()
        compose.onNodeWithText("Subscriptions (1)").assertIsDisplayed()
        compose.onNodeWithText("Subscribed Channel").assertIsDisplayed()
        compose.onNodeWithText("Import").assertIsDisplayed()
    }
}
