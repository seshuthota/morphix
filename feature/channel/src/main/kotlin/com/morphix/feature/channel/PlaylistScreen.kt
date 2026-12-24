package com.morphix.feature.channel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.PillButton
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.designsystem.component.VideoItemMenu
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.PlaylistSummary
import com.morphix.core.model.VideoItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** A YouTube playlist: what it is, its videos in order, and Play all, Shuffle and Save. */
@Composable
fun PlaylistScreen(
    playlistId: String,
    onBack: () -> Unit,
    onVideoClick: (videoId: String) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    /** Plays these videos in this order. */
    onPlayAll: (List<VideoItem>) -> Unit,
    /** Keeps the playlist as a collection. */
    onSave: (PlaylistSummary, List<VideoItem>) -> Unit,
    modifier: Modifier = Modifier,
    /** Entries for a video's ⋮ menu (queue, collection); empty hides the menu. */
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>> = { emptyList() },
    viewModel: PlaylistViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(playlistId) { viewModel.load(playlistId) }
    PlaylistContent(
        state = state,
        onBack = onBack,
        onVideoClick = onVideoClick,
        onChannelClick = onChannelClick,
        onPlayAll = { viewModel.collect { _, videos -> onPlayAll(videos) } },
        onShuffle = { viewModel.collect { _, videos -> onPlayAll(videos.shuffled()) } },
        onSave = { viewModel.collect(onSave) },
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        modifier = modifier,
        videoMenu = videoMenu,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistContent(
    state: PlaylistUiState,
    onBack: () -> Unit,
    onVideoClick: (videoId: String) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>> = { emptyList() },
) {
    val listState = rememberLazyListState()
    LaunchedEffect(listState, state.videos.size, state.hasMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= state.videos.size - 3 }
            .collect { onLoadMore() }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Playlist") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.isLoading -> LoadingState(Modifier.fillMaxSize())

                state.playlist == null -> ErrorState(
                    error = state.error ?: com.morphix.core.model.SourceError.Unknown(),
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxSize(),
                )

                else -> LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "header", contentType = "header") {
                        PlaylistHeader(state.playlist, state, onChannelClick, onPlayAll, onShuffle, onSave)
                    }
                    if (state.videos.isEmpty()) {
                        item(key = "empty", contentType = "empty") {
                            EmptyState(title = "No videos", message = "This playlist has no videos that can be shown.")
                        }
                    }
                    items(state.videos, key = { it.id }, contentType = { "video" }) { video ->
                        VideoCard(
                            props = VideoCardProps(style = CardStyle.Compact),
                            video = video,
                            onClick = { onVideoClick(video.id) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            menu = videoMenu(video.id).takeIf { it.isNotEmpty() }?.let { entries -> { VideoItemMenu(entries) } },
                        )
                    }
                    if (state.isLoadingMore) {
                        item(key = "loading_more", contentType = "loading") { LoadingState() }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    playlist: PlaylistSummary,
    state: PlaylistUiState,
    onChannelClick: (String) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        MorphixAsyncImage(
            url = playlist.thumbnailUrl,
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)),
        )
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 12.dp),
        )
        val channelUrl = playlist.channelUrl
        playlist.channelName?.let { name ->
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .then(if (channelUrl != null) Modifier.clickable { onChannelClick(channelUrl) } else Modifier)
                    .padding(vertical = 4.dp),
            )
        }
        playlist.videoCount?.let { count ->
            Text(
                text = "${Formatters.formatExactCount(count)} ${if (count == 1L) "video" else "videos"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        playlist.description?.let { text ->
            var expanded by rememberSaveable(playlist.id) { mutableStateOf(false) }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp).clickable { expanded = !expanded },
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 10.dp),
        ) {
            val ready = state.videos.isNotEmpty() && !state.isCollecting
            PillButton(label = "Play all", onClick = onPlayAll, enabled = ready)
            PillButton(label = "Shuffle", onClick = onShuffle, filled = false, enabled = ready)
            PillButton(label = "Save", onClick = onSave, filled = false, enabled = ready)
            if (state.isCollecting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}
