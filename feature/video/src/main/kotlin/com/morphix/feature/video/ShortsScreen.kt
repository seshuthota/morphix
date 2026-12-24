package com.morphix.feature.video

import android.content.pm.ActivityInfo
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ModeComment
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.morphix.core.designsystem.component.ChannelAvatar
import com.morphix.core.designsystem.component.LocalVideoLikes
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.SourceError
import com.morphix.core.model.VideoPreviews

/** Shorts, one to a screen: swipe up for the next. Each repeats until it is swiped away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortsScreen(
    /** The Shorts of the list it was opened from, [startId] among them. */
    videoIds: List<String>,
    startId: String,
    onBack: () -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onAddToCollection: (videoId: String) -> Unit,
    modifier: Modifier = Modifier,
    showLikeCounts: Boolean = true,
    viewModel: VideoViewModel = hiltViewModel(),
    feed: ShortsViewModel = hiltViewModel(),
) {
    remember(feed) { feed.open(videoIds) }
    val ids by feed.ids.collectAsStateWithLifecycle()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val pager = rememberPagerState(initialPage = ids.indexOf(startId).coerceAtLeast(0)) { ids.size }
    val currentId = ids.getOrNull(pager.currentPage) ?: return
    var commentsOpen by remember { mutableStateOf(false) }
    val inPip = rememberInPictureInPicture()
    val playback = state.playback
    val isPlaying = playback.videoId == currentId && playback.isPlaying

    LaunchedEffect(currentId) {
        commentsOpen = false
        viewModel.loadShort(currentId)
    }
    LaunchedEffect(isPlaying, playback.isLooping) {
        if (isPlaying && !playback.isLooping) viewModel.setLooping(true)
    }
    val nextId = ids.getOrNull(pager.currentPage + 1)
    LaunchedEffect(isPlaying, nextId) {
        if (isPlaying && nextId != null) viewModel.prepareNext(nextId)
    }
    val channelUrl = state.details?.video?.takeIf { it.id == currentId }?.channelUrl
    LaunchedEffect(pager.currentPage, channelUrl, ids.size) { feed.showing(pager.currentPage, channelUrl) }
    DisposableEffect(viewModel) { onDispose { viewModel.leaveShorts() } }

    val activity = LocalContext.current.findActivity()
    // Android colours the bars for the theme again when the window changes, as after picture-in-picture.
    DisposableEffect(activity, LocalConfiguration.current) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val darkStatusIcons = bars?.isAppearanceLightStatusBars == true
        val darkNavigationIcons = bars?.isAppearanceLightNavigationBars == true
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        // The bright strip Android puts behind the three buttons in the light theme.
        val strip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && window?.isNavigationBarContrastEnforced == true
        if (strip) window?.isNavigationBarContrastEnforced = false
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            bars?.isAppearanceLightStatusBars = darkStatusIcons
            bars?.isAppearanceLightNavigationBars = darkNavigationIcons
            if (strip) window?.isNavigationBarContrastEnforced = true
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // The page is black whatever the theme, so what is on it takes the dark colours.
    MaterialTheme(colorScheme = darkColorScheme(), typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        Box(modifier.fillMaxSize().background(Color.Black).testTag("shorts")) {
            VerticalPager(state = pager, key = { ids.getOrElse(it) { "" } }, modifier = Modifier.fillMaxSize()) { index ->
                val id = ids.getOrNull(index) ?: return@VerticalPager
                ShortPage(
                    videoId = id,
                    // Only the Short on screen has the player and its details; its neighbours are pictures.
                    state = state.takeIf { id == currentId },
                    // The picture-in-picture window has its own surface; the player draws on one at a time.
                    player = player.takeIf { !inPip },
                    showLikeCounts = showLikeCounts,
                    onTogglePlay = viewModel::togglePlayPause,
                    onRetry = viewModel::retryAll,
                    onChannelClick = onChannelClick,
                    onToggleSubscription = viewModel::toggleSubscription,
                    onComments = {
                        viewModel.showComments()
                        commentsOpen = true
                    },
                    onAddToCollection = { onAddToCollection(id) },
                )
            }
            IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
        }
    }

    if (commentsOpen) {
        ModalBottomSheet(onDismissRequest = { commentsOpen = false }) {
            Text(
                "Comments",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                commentsSection(
                    showLikeCounts = showLikeCounts,
                    state = state,
                    onRetry = viewModel::retryComments,
                    onLoadMore = viewModel::loadMoreComments,
                    onToggleExpanded = viewModel::toggleCommentExpanded,
                    onToggleReplies = viewModel::toggleReplies,
                    onLoadMoreReplies = viewModel::loadMoreReplies,
                    onTimestampClick = viewModel::seekToTimestamp,
                )
            }
        }
    }
}

@Composable
internal fun ShortPage(
    videoId: String,
    /** Null while another Short is on screen. */
    state: VideoUiState?,
    player: Player?,
    showLikeCounts: Boolean,
    onTogglePlay: () -> Unit,
    onRetry: () -> Unit,
    onChannelClick: (String) -> Unit,
    onToggleSubscription: () -> Unit,
    onComments: () -> Unit,
    onAddToCollection: () -> Unit,
) {
    val details = state?.details?.takeIf { it.video.id == videoId }
    val playback = state?.playback?.takeIf { it.videoId == videoId }
    val error = state?.error?.takeIf { details == null && !state.isLoading }
    val preview = remember(videoId) { VideoPreviews.get(videoId) }
    // Its picture covers the video until the video moves.
    var started by remember(videoId) { mutableStateOf(false) }
    if (playback == null) {
        started = false
    } else if (playback.isPlaying) {
        started = true
    }

    Box(Modifier.fillMaxSize()) {
        if (playback != null) VideoSurface(player = player, modifier = Modifier.fillMaxSize())
        if (!started) {
            MorphixAsyncImage(
                url = details?.video?.thumbnailUrl ?: preview?.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        val toggle by rememberUpdatedState(onTogglePlay)
        val playing = playback?.isPlaying == true
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(videoId) { detectTapGestures(onTap = { toggle() }) }
                .semantics {
                    contentDescription = if (playing) "Pause" else "Play"
                    onClick {
                        toggle()
                        true
                    }
                },
        )
        when {
            error != null -> ShortProblem(error, onRetry, Modifier.align(Alignment.Center))

            started && !playing && playback?.isBuffering == false -> Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(72.dp).background(Color(0x66000000), CircleShape).padding(12.dp),
            )

            state != null && !playing -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
                .navigationBarsPadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
                ShortInfo(
                    title = details?.video?.title ?: preview?.title.orEmpty(),
                    channelName = details?.video?.channelName ?: preview?.channelName,
                    avatarUrl = details?.uploaderAvatarUrl ?: details?.video?.channelAvatarUrl ?: preview?.channelAvatarUrl,
                    isSubscribed = state?.isSubscribed == true,
                    onChannelClick = details?.video?.channelUrl?.let { url -> { onChannelClick(url) } },
                    onToggleSubscription = onToggleSubscription.takeIf { details != null },
                    modifier = Modifier.weight(1f),
                )
                ShortActions(
                    videoId = videoId,
                    likeCount = details?.likeCount.takeIf { showLikeCounts },
                    onComments = onComments.takeIf { details != null },
                    onAddToCollection = onAddToCollection,
                )
            }
            val length = playback?.durationMs ?: 0L
            val done = if (length > 0) ((playback?.positionMs ?: 0L).toFloat() / length).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0x4DFFFFFF))) {
                Box(Modifier.fillMaxWidth(done).height(2.dp).background(Color.White))
            }
        }
    }
}

@Composable
private fun ShortProblem(error: SourceError, onRetry: () -> Unit, modifier: Modifier) {
    val reason = (error as? SourceError.ContentUnavailable)?.reason
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = when {
                reason != null -> reason
                error is SourceError.Network -> "No connection."
                else -> "This Short can't be played."
            },
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
private fun ShortInfo(
    title: String,
    channelName: String?,
    avatarUrl: String?,
    isSubscribed: Boolean,
    onChannelClick: (() -> Unit)?,
    /** Null until the details are here. */
    onToggleSubscription: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (channelName != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(if (onChannelClick != null) Modifier.clickable(onClick = onChannelClick) else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelAvatar(url = avatarUrl, name = channelName, size = 36.dp, modifier = Modifier.clip(CircleShape))
                    Text(
                        channelName,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                }
                if (onToggleSubscription != null) SubscribePill(isSubscribed = isSubscribed, onClick = onToggleSubscription)
            }
            Spacer(Modifier.height(10.dp))
        }
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ShortActions(videoId: String, likeCount: Long?, onComments: (() -> Unit)?, onAddToCollection: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LocalVideoLikes.current?.let { likes ->
            val liked = videoId in likes.ids
            ShortAction(
                icon = if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                description = if (liked) "Remove like" else "Like",
                label = Formatters.formatCount(likeCount) ?: "Like",
                onClick = { likes.set(videoId, !liked) },
            )
        }
        ShortAction(Icons.Outlined.ModeComment, "Comments", "Comments", onComments ?: {})
        ShortAction(Icons.Outlined.PlaylistAdd, "Save", "Save", onAddToCollection)
        ShortAction(Icons.Outlined.Share, "Share", "Share") { shareVideo(context, "https://www.youtube.com/shorts/$videoId") }
    }
}

@Composable
private fun ShortAction(icon: ImageVector, description: String, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Read out once: the label is enough unless it is a count.
        Icon(icon, contentDescription = description.takeIf { it != label }, tint = Color.White)
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
