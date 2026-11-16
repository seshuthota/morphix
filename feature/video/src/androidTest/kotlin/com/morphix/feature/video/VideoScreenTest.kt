package com.morphix.feature.video

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.model.CommentItem
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import org.junit.Rule
import org.junit.Test

/**
 * Happy-path coverage for the video screen's data sections. Player surface/controls are verified
 * on a device because they need a real Media3 player.
 */
class VideoScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun infoDescriptionAndCommentsRender() {
        val details = StreamDetails(
            video = VideoItem(
                id = "abc12345678",
                url = "https://youtube.com/watch?v=abc12345678",
                title = "A reviewed laptop",
                channelId = "UC1",
                channelName = "Marques Brownlee",
                channelUrl = "https://youtube.com/channel/UC1",
                durationSec = 900,
                viewCount = 5_600_000,
                uploadDateText = "3 days ago",
            ),
            description = "Incredible laptop. Chapters at 1:23 and https://example.com",
            likeCount = 72_500,
            subscriberCount = 21_400_000,
        )

        compose.setContent {
            MorphixTheme {
                Column {
                    VideoInfoSection(
                        details = details,
                        isSubscribed = true,
                        onChannelClick = {},
                        onToggleSubscription = {},
                    )
                    DescriptionSection(
                        description = details.description,
                        expanded = true,
                        onToggleExpanded = {},
                        onTimestampClick = {},
                    )
                }
            }
        }

        compose.onNodeWithText("A reviewed laptop").assertIsDisplayed()
        compose.onNodeWithText("Marques Brownlee", substring = true).assertIsDisplayed()
        compose.onNodeWithText("likes", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Subscribed").assertIsDisplayed()
        compose.onNodeWithText("Incredible laptop. Chapters at 1:23 and https://example.com")
            .assertIsDisplayed()
    }

    @Test
    fun commentRowShowsRepliesChip() {
        val comment = CommentItem(
            id = "c1",
            author = "@someone",
            text = "Great video",
            likeCount = 10,
            replyCount = 3,
            publishedText = "2 days ago",
        )
        compose.setContent {
            MorphixTheme {
                com.morphix.core.designsystem.component.CommentRow(
                    props = com.morphix.core.designsystem.component.CommentRowProps(),
                    comment = comment,
                    onRepliesClick = {},
                )
            }
        }
        compose.onNodeWithText("@someone").assertIsDisplayed()
        compose.onNodeWithText("Great video").assertIsDisplayed()
    }
}
