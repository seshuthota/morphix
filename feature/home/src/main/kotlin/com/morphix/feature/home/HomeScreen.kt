package com.morphix.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onVideoClick: (videoId: String, startPositionMs: Long) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    HomeContent(
        state = state,
        onRefresh = viewModel::refresh,
        onLoadMore = viewModel::loadMore,
        onVideoClick = onVideoClick,
        onChannelClick = onChannelClick,
        onOpenLibrary = onOpenLibrary,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeContent(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onVideoClick: (videoId: String, startPositionMs: Long) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onOpenLibrary: () -> Unit,
    onLoadMore: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Morphix") },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh feed")
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                state.isInitialLoading -> LoadingState(Modifier.fillMaxSize())

                state.error != null && state.feed.isEmpty() -> ErrorState(
                    error = state.error,
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                )

                !state.hasSubscriptions -> EmptyState(
                    title = "No subscriptions yet",
                    message = "Import your subscriptions or subscribe from a channel page to build " +
                        "your feed.",
                    actionLabel = "Import subscriptions",
                    onAction = onOpenLibrary,
                    modifier = Modifier.fillMaxSize(),
                )

                state.feed.isEmpty() -> EmptyState(
                    title = "Nothing new",
                    message = "Your subscriptions have not posted recently. Pull to refresh.",
                    modifier = Modifier.fillMaxSize(),
                )

                else -> HomeSections(
                    state = state,
                    onLoadMore = onLoadMore,
                    onVideoClick = onVideoClick,
                    onChannelClick = onChannelClick,
                )
            }
        }
    }
}

@Composable
private fun HomeSections(
    state: HomeUiState,
    onLoadMore: () -> Unit,
    onVideoClick: (String, Long) -> Unit,
    onChannelClick: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(listState, state.canLoadMore, state.feed.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { lastVisible ->
                val total = listState.layoutInfo.totalItemsCount
                if (state.canLoadMore && total > 0 && lastVisible >= total - 3) {
                    onLoadMore()
                }
            }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        state.sections.forEach { section ->
            when (section) {
                HomeSectionId.ContinueWatching -> {
                    if (state.continueWatching.isNotEmpty()) {
                        item(key = "section_continue", contentType = "section") {
                            Column {
                                SectionHeader(title = "Continue watching")
                                ContinueWatchingRow(
                                    entries = state.continueWatching,
                                    onVideoClick = onVideoClick,
                                )
                            }
                        }
                    }
                }

                HomeSectionId.SubscriptionFeed -> {
                    item(key = "section_feed", contentType = "section") {
                        val updated = state.lastUpdated
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            SectionHeader(title = "Latest")
                            if (updated != null && state.error != null) {
                                Text(
                                    text = "Showing cached videos. Pull to retry.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                    items(
                        items = state.feed,
                        key = { it.id },
                        contentType = { "video" },
                    ) { video ->
                        FeedVideoCard(
                            video = video,
                            onClick = { onVideoClick(video.id, 0L) },
                            onChannelClick = video.channelUrl?.let { url ->
                                { onChannelClick(url) }
                            },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingRow(
    entries: List<HistoryEntry>,
    onVideoClick: (String, Long) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(entries, key = { it.videoId }, contentType = { "continue" }) { entry ->
            VideoCard(
                props = VideoCardProps(
                    style = CardStyle.Compact,
                    showUploadDate = false,
                ),
                video = entry.toVideoItem(),
                onClick = { onVideoClick(entry.videoId, entry.positionMs) },
                modifier = Modifier.width(320.dp),
            )
        }
    }
}

@Composable
private fun FeedVideoCard(
    video: VideoItem,
    onClick: () -> Unit,
    onChannelClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    VideoCard(
        props = VideoCardProps(style = CardStyle.Standard),
        video = video,
        onClick = onClick,
        onChannelClick = onChannelClick,
        modifier = modifier,
    )
}

private fun HistoryEntry.toVideoItem(): VideoItem = VideoItem(
    id = videoId,
    url = "https://www.youtube.com/watch?v=$videoId",
    title = title,
    channelName = channelName,
    channelUrl = channelUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationMs / 1000,
)
