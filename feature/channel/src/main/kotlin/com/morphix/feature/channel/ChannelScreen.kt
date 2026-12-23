package com.morphix.feature.channel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.ChannelHeader
import com.morphix.core.designsystem.component.ChannelHeaderProps
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.model.ChannelSummary
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@Composable
fun ChannelScreen(
    channelUrl: String,
    onBack: () -> Unit,
    onVideoClick: (videoId: String) -> Unit,
    modifier: Modifier = Modifier,
    /** Entries for a video's ⋮ menu (queue, collection); empty hides the menu. */
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>> = { emptyList() },
    /** Opens the folder picker for this channel; null hides the button. */
    onAddToFolder: ((ChannelSummary) -> Unit)? = null,
    viewModel: ChannelViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(channelUrl) { viewModel.load(channelUrl) }

    ChannelContent(
        state = state,
        onBack = onBack,
        onVideoClick = onVideoClick,
        onToggleSubscription = viewModel::toggleSubscription,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        modifier = modifier,
        videoMenu = videoMenu,
        onAddToFolder = onAddToFolder,
    )
}

@Composable
internal fun ChannelContent(
    state: ChannelUiState,
    onBack: () -> Unit,
    onVideoClick: (videoId: String) -> Unit,
    onToggleSubscription: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    /** Entries for a video's ⋮ menu (queue, collection); empty hides the menu. */
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>> = { emptyList() },
    /** Opens the folder picker for this channel; null hides the button. */
    onAddToFolder: ((ChannelSummary) -> Unit)? = null,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(listState, state.videos.size, state.hasMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= state.videos.size - 3 }
            .collect { onLoadMore() }
    }

    Scaffold(modifier = modifier) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.isLoading -> LoadingState(Modifier.fillMaxSize())

                state.error != null && state.channel == null -> ErrorState(
                    error = state.error,
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxSize(),
                )

                state.channel != null -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    item(key = "header", contentType = "header") {
                        ChannelHeader(
                            props = ChannelHeaderProps(),
                            channel = state.channel,
                            isSubscribed = state.isSubscribed,
                            onSubscribeClick = onToggleSubscription,
                            onBack = onBack,
                            onAddToFolder = onAddToFolder?.let { add -> { add(state.channel) } },
                        )
                    }
                    items(state.videos, key = { it.id }, contentType = { "video" }) { video ->
                        VideoCard(
                            props = VideoCardProps(),
                            video = video,
                            onClick = { onVideoClick(video.id) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            menu = videoMenu(video.id).takeIf { it.isNotEmpty() }?.let { entries ->
                                { com.morphix.core.designsystem.component.VideoItemMenu(entries) }
                            },
                        )
                    }
                    if (state.isLoadingMore) {
                        item(key = "loading_more", contentType = "loading") {
                            LoadingState()
                        }
                    }
                }
            }
        }
    }
}
