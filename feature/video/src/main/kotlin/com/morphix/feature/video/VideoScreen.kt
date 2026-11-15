package com.morphix.feature.video

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.CommentRow
import com.morphix.core.designsystem.component.CommentRowProps
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.StreamDetails

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(
    videoId: String,
    startPositionMs: Long,
    onBack: () -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onVideoClick: (videoId: String) -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Order/visibility and player defaults from the Experience Definition. */
    videoScreen: com.morphix.runtime.definition.VideoScreenSpec = com.morphix.runtime.definition.VideoScreenSpec(),
    onAddToCollection: ((videoId: String) -> Unit)? = null,
    viewModel: VideoViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val nextVideo = state.details?.related?.firstOrNull()
    val playNext: (() -> Unit)? = nextVideo?.let { next -> { onVideoClick(next.id) } }
    val enterPip: (() -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        {
            context.findActivity()?.enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build(),
            )
        }
    } else {
        null
    }

    DisposableEffect(fullscreen) {
        val activity = context.findActivity()
        activity?.requestedOrientation = if (fullscreen) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    LaunchedEffect(videoId, startPositionMs) { viewModel.load(videoId, startPositionMs) }
    // The definition's default speed applies when a video opens, and when the definition changes.
    LaunchedEffect(state.details, videoScreen.player.defaultSpeed) {
        if (state.details != null) viewModel.setSpeed(videoScreen.player.defaultSpeed)
    }
    val sections = remember(videoScreen.sections) {
        videoScreen.sections.map {
            when (it) {
                com.morphix.runtime.definition.VideoSection.Player -> VideoSectionId.Player
                com.morphix.runtime.definition.VideoSection.Info -> VideoSectionId.VideoInfo
                com.morphix.runtime.definition.VideoSection.Description -> VideoSectionId.Description
                com.morphix.runtime.definition.VideoSection.Comments -> VideoSectionId.Comments
                com.morphix.runtime.definition.VideoSection.Related -> VideoSectionId.Related
            }
        }
    }

    BackHandler(enabled = fullscreen) {
        fullscreen = false
        onFullscreenChange(false)
    }

    if (fullscreen) {
        PlayerSection(
            playback = state.playback,
            hasCaptions = state.playback.hasCaptions,
            fullscreen = true,
            onToggleFullscreen = {
                fullscreen = false
                onFullscreenChange(false)
            },
            onBack = onBack,
            onTogglePlayPause = viewModel::togglePlayPause,
            onSeekTo = viewModel::seekTo,
            onSeekBy = viewModel::seekBy,
            onSetSpeed = viewModel::setSpeed,
            onSetQuality = viewModel::setQuality,
            onToggleCaptions = viewModel::setCaptionsEnabled,
            onRetry = viewModel::retryPlayback,
            player = player,
            modifier = modifier.fillMaxSize(),
            doubleTapSeekSec = videoScreen.player.doubleTapSeekSec,
            nextTitle = nextVideo?.title,
            onPlayNext = playNext,
            onEnterPip = enterPip,
        )
        return
    }

    Scaffold(modifier = modifier) { padding ->
        when {
            state.isLoading && state.details == null -> LoadingState(
                Modifier.fillMaxSize().padding(padding),
            )

            state.details == null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                TopAppBar(
                    title = { Text("Video") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                )
                ErrorState(
                    error = state.error ?: com.morphix.core.model.SourceError.Unknown(),
                    onRetry = viewModel::retryAll,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            else -> {
                val details = state.details!!
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    sections.forEach { section ->
                        when (section) {
                            VideoSectionId.Player -> item(key = "player", contentType = "player") {
                                PlayerSection(
                                    playback = state.playback,
                                    hasCaptions = state.playback.hasCaptions,
                                    fullscreen = false,
                                    onToggleFullscreen = {
                                        fullscreen = true
                                        onFullscreenChange(true)
                                    },
                                    onBack = onBack,
                                    onTogglePlayPause = viewModel::togglePlayPause,
                                    onSeekTo = viewModel::seekTo,
                                    onSeekBy = viewModel::seekBy,
                                    onSetSpeed = viewModel::setSpeed,
                                    onSetQuality = viewModel::setQuality,
                                    onToggleCaptions = viewModel::setCaptionsEnabled,
                                    onRetry = viewModel::retryPlayback,
                                    player = player,
                                    modifier = Modifier.fillMaxWidth(),
                                    doubleTapSeekSec = videoScreen.player.doubleTapSeekSec,
                                    nextTitle = nextVideo?.title,
                                    onPlayNext = playNext,
                                    onEnterPip = enterPip,
                                )
                            }

                            VideoSectionId.VideoInfo -> item(key = "info", contentType = "info") {
                                VideoInfoSection(
                                    details = details,
                                    isSubscribed = state.isSubscribed,
                                    onChannelClick = onChannelClick,
                                    onToggleSubscription = viewModel::toggleSubscription,
                                    onAddToCollection = onAddToCollection?.let { add -> { add(details.video.id) } },
                                )
                            }

                            VideoSectionId.Description -> item(
                                key = "description",
                                contentType = "description",
                            ) {
                                DescriptionSection(
                                    description = details.description,
                                    expanded = state.descriptionExpanded,
                                    onToggleExpanded = viewModel::toggleDescription,
                                    onTimestampClick = viewModel::seekToTimestamp,
                                )
                            }

                            VideoSectionId.Comments -> {
                                item(key = "comments_header", contentType = "header") {
                                    SectionHeader(title = "Comments")
                                }
                                commentsSection(
                                    state = state,
                                    onRetry = viewModel::retryComments,
                                    onLoadMore = viewModel::loadMoreComments,
                                    onToggleExpanded = viewModel::toggleCommentExpanded,
                                    onToggleReplies = viewModel::toggleReplies,
                                    onLoadMoreReplies = viewModel::loadMoreReplies,
                                    onTimestampClick = viewModel::seekToTimestamp,
                                )
                            }

                            VideoSectionId.Related -> {
                                if (details.related.isNotEmpty()) {
                                    item(key = "related_header", contentType = "header") {
                                        SectionHeader(title = "Related videos")
                                    }
                                    items(
                                        items = details.related,
                                        key = { "related_${it.id}" },
                                        contentType = { "related" },
                                    ) { related ->
                                        VideoCard(
                                            props = VideoCardProps(style = com.morphix.core.designsystem.component.CardStyle.Compact),
                                            video = related,
                                            onClick = { onVideoClick(related.id) },
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.commentsSection(
    state: VideoUiState,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleExpanded: (String) -> Unit,
    onToggleReplies: (String) -> Unit,
    onLoadMoreReplies: (String) -> Unit,
    onTimestampClick: (Int) -> Unit,
) {
    when {
        state.commentsLoading && state.comments.isEmpty() -> item(key = "comments_loading") {
            LoadingState()
        }

        state.commentsError != null && state.comments.isEmpty() -> item(key = "comments_error") {
            ErrorState(
                error = state.commentsError!!,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        state.comments.isEmpty() -> item(key = "comments_empty") {
            Text(
                text = "Comments are disabled or there are none.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        else -> {
            items(
                items = state.comments,
                key = { "comment_${it.id}" },
                contentType = { "comment" },
            ) { comment ->
                val replies = state.replies[comment.id]
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CommentRow(
                        props = CommentRowProps(
                            expanded = comment.id in state.expandedComments,
                        ),
                        comment = comment,
                        onToggleExpanded = { onToggleExpanded(comment.id) },
                        onRepliesClick = if (comment.replyCount > 0) {
                            { onToggleReplies(comment.id) }
                        } else {
                            null
                        },
                        onTimestampClick = onTimestampClick,
                    )
                    if (replies != null && replies.expanded) {
                        RepliesBlock(
                            state = replies,
                            onLoadMore = { onLoadMoreReplies(comment.id) },
                            onTimestampClick = onTimestampClick,
                        )
                    }
                }
            }
            if (state.commentsHasMore) {
                item(key = "comments_more") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        TextButton(onClick = onLoadMore) { Text("Load more comments") }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepliesBlock(
    state: RepliesUiState,
    onLoadMore: () -> Unit,
    onTimestampClick: (Int) -> Unit,
) {
    Column(modifier = Modifier.padding(start = 44.dp)) {
        state.items.forEach { reply ->
            CommentRow(
                props = CommentRowProps(showReplies = false, textMaxLines = 6),
                comment = reply,
                onTimestampClick = onTimestampClick,
            )
        }
        if (state.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.padding(8.dp),
                strokeWidth = 2.dp,
            )
        }
        if (state.error != null) {
            TextButton(onClick = onLoadMore) { Text("Retry replies") }
        }
        if (state.hasMore && !state.isLoading) {
            TextButton(onClick = onLoadMore) { Text("Load more replies") }
        }
    }
}

@Composable
internal fun VideoInfoSection(
    details: StreamDetails,
    isSubscribed: Boolean,
    onChannelClick: (String) -> Unit,
    onToggleSubscription: () -> Unit,
    onAddToCollection: (() -> Unit)? = null,
) {
    val video = details.video
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text(text = video.title, style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(4.dp))
        val meta = buildList {
            Formatters.formatViews(video.viewCount)?.let(::add)
            Formatters.formatRelativeTime(video.uploadedAt, video.uploadDateText)?.let(::add)
            details.likeCount?.let { add("${Formatters.formatCount(it)} likes") }
        }.joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        val channel = ChannelSummary(
            id = video.channelId ?: video.channelUrl.orEmpty(),
            url = video.channelUrl.orEmpty(),
            name = video.channelName ?: "Channel",
            avatarUrl = details.uploaderAvatarUrl ?: video.channelAvatarUrl,
            subscriberCount = details.subscriberCount,
        )
        com.morphix.core.designsystem.component.ChannelRow(
            props = com.morphix.core.designsystem.component.ChannelRowProps(
                showSubscribeButton = true,
                isSubscribed = isSubscribed,
                showSubscriberCount = true,
            ),
            channel = channel,
            onClick = { channel.url.takeIf { it.isNotBlank() }?.let(onChannelClick) },
            onSubscribeClick = onToggleSubscription,
        )
        VideoActions(videoUrl = video.url, onAddToCollection = onAddToCollection)
    }
}

@Composable
private fun VideoActions(videoUrl: String, onAddToCollection: (() -> Unit)?) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var more by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = { shareVideo(context, videoUrl) },
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Share")
        }
        if (onAddToCollection != null) {
            FilledTonalButton(
                onClick = onAddToCollection,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save")
            }
        }
        Box {
            IconButton(onClick = { more = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
            }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                DropdownMenuItem(
                    text = { Text("Open in YouTube") },
                    leadingIcon = { Icon(Icons.Filled.OpenInNew, contentDescription = null) },
                    onClick = {
                        more = false
                        openInYouTube(context, videoUrl)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Copy link") },
                    onClick = {
                        more = false
                        clipboard.setText(AnnotatedString(videoUrl))
                        Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}

private fun shareVideo(context: Context, videoUrl: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, videoUrl)
    }
    context.startActivity(Intent.createChooser(send, "Share video"))
}

private fun openInYouTube(context: Context, videoUrl: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(videoUrl))) }
        .onFailure { Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show() }
}
