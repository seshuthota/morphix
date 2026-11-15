package com.morphix.feature.channel

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.VideoItem
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChannelScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun headerAndVideosRender() {
        var subscribed = false
        compose.setContent {
            MorphixTheme {
                ChannelContent(
                    state = ChannelUiState(
                        channel = ChannelSummary(
                            id = "UC1",
                            url = "https://youtube.com/channel/UC1",
                            name = "Marques Brownlee",
                            subscriberCount = 21_400_000,
                        ),
                        videos = listOf(
                            VideoItem(
                                id = "abc12345678",
                                url = "https://youtube.com/watch?v=abc12345678",
                                title = "A channel video",
                                channelName = "Marques Brownlee",
                                durationSec = 900,
                            ),
                        ),
                        isLoading = false,
                        isSubscribed = false,
                    ),
                    onBack = {},
                    onVideoClick = {},
                    onToggleSubscription = { subscribed = true },
                    onRetry = {},
                    onLoadMore = {},
                )
            }
        }

        compose.onAllNodesWithText("Marques Brownlee").onFirst().assertIsDisplayed()
        compose.onNodeWithText("21.4M subscribers").assertIsDisplayed()
        compose.onNodeWithText("A channel video").assertIsDisplayed()
        compose.onNodeWithText("Subscribe").performClick()
        assertTrue(subscribed)
    }
}
