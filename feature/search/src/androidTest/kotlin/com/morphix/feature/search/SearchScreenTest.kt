package com.morphix.feature.search

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.VideoItem
import org.junit.Rule
import org.junit.Test

class SearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun resultsShowChannelsAndVideos() {
        compose.setContent {
            MorphixTheme {
                SearchContent(
                    state = SearchUiState(
                        query = "newpipe",
                        submittedQuery = "newpipe",
                        hasSearched = true,
                        results = listOf(
                            SearchResultItem.Channel(
                                ChannelSummary(
                                    id = "UC1",
                                    url = "https://youtube.com/@newpipe",
                                    name = "NewPipe",
                                    subscriberCount = 12_000,
                                ),
                            ),
                            SearchResultItem.Video(
                                VideoItem(
                                    id = "abc12345678",
                                    url = "https://youtube.com/watch?v=abc12345678",
                                    title = "NewPipe explained",
                                    channelName = "NewPipe",
                                    durationSec = 300,
                                    viewCount = 50_000,
                                ),
                            ),
                        ),
                    ),
                    text = "newpipe",
                    onTextChange = {},
                    onClear = {},
                    onSubmit = {},
                    onFilterSelect = {},
                    onSuggestionSelect = {},
                    onRecentSelect = {},
                    onRecentRemove = {},
                    onRecentClear = {},
                    onRetry = {},
                    onLoadMore = {},
                    onVideoClick = {},
                    onChannelClick = {},
                )
            }
        }

        compose.onAllNodesWithText("Channels").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("Videos").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("NewPipe").onFirst().assertIsDisplayed()
        compose.onNodeWithText("NewPipe explained").assertIsDisplayed()
    }
}
