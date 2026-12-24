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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.CommentRow
import com.morphix.core.designsystem.component.CommentRowProps
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.LocalVideoLikes
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.StreamDetails
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(
    videoId: String,
    startPositionMs: Long? = null,
    endPositionMs: Long? = null,
    onBack: () -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onVideoClick: (videoId: String) -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Order/visibility and player defaults from the Experience Definition. */
    videoScreen: com.morphix.runtime.definition.VideoScreenSpec = com.morphix.runtime.definition.VideoScreenSpec(),
    onAddToCollection: ((videoId: String) -> Unit)? = null,
    /** Saves the playing moment into Moments and offers Undo. */
    onSaveMoment: (() -> Unit)? = null,
    /** Asks the Assistant about this video. */
    onAsk: (() -> Unit)? = null,
    /** Asks the Assistant for an easier video on what this lesson of a learning path teaches. */
    onNotUnderstood: ((lesson: String, path: String) -> Unit)? = null,
    /** Saves one chapter, or every chapter, into a collection the user picks. */
    onSaveChapters: ((List<ChapterSave>) -> Unit)? = null,
    /** "Play next" ([Boolean] true) or "Add to queue" for a related video; null hides the menu. */
    onQueue: ((videoId: String, next: Boolean) -> Unit)? = null,
    viewModel: VideoViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val sleep by viewModel.sleep.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val copyDiagnostics = { clipboard.setText(AnnotatedString(viewModel.playbackLog())) }
    val listState = rememberLazyListState()
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    // The queue comes before YouTube's first related video, as it does when a video ends.
    val queuedNext = queue.firstOrNull { it.id != videoId }
    // In a course the next lesson follows, not whatever YouTube puts beside this one.
    val lessonPath by viewModel.lessonPath.collectAsStateWithLifecycle()
    val course = lessonPath?.takeIf { it.indexOf(videoId) >= 0 }
    val nextLesson = course?.after(videoId)
    val related = state.details?.related?.firstOrNull()
    val nextTitle = queuedNext?.title ?: nextLesson?.title ?: related?.title
    val playQueued: (com.morphix.core.model.VideoItem) -> Unit = { item ->
        viewModel.removeFromQueue(item.id)
        onVideoClick(item.id)
    }
    val playNext: (() -> Unit)? = when {
        queuedNext != null -> {
            { playQueued(queuedNext) }
        }

        nextLesson != null -> {
            { onVideoClick(nextLesson.videoId) }
        }

        related != null -> {
            { onVideoClick(related.id) }
        }

        else -> null
    }
    val enterPip: (() -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        {
            context.findActivity()?.enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
            )
        }
    } else {
        null
    }

    DisposableEffect(fullscreen) {
        val activity = context.findActivity()
        // Fullscreen is landscape; the page itself is upright, as on YouTube, so leaving
        // fullscreen turns back to portrait even when the phone lies flat.
        activity?.requestedOrientation = if (fullscreen) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    LaunchedEffect(videoId, startPositionMs, endPositionMs) {
        viewModel.load(videoId, startPositionMs, endPositionMs)
    }
    val sections = remember(videoScreen.sections) {
        videoScreen.sections.map {
            when (it) {
                com.morphix.runtime.definition.VideoSection.Player -> VideoSectionId.Player
                com.morphix.runtime.definition.VideoSection.Info -> VideoSectionId.VideoInfo
                com.morphix.runtime.definition.VideoSection.Description -> VideoSectionId.Description
                com.morphix.runtime.definition.VideoSection.Chapters -> VideoSectionId.Chapters
                com.morphix.runtime.definition.VideoSection.Comments -> VideoSectionId.Comments
                com.morphix.runtime.definition.VideoSection.Related -> VideoSectionId.Related
            }
        }
    }

    // Filled when the stream is loaded: YouTube's chapters, or the description when it has none.
    val chapters = state.details?.chapters.orEmpty()
    val previews = state.details?.previews

    BackHandler(enabled = fullscreen) {
        fullscreen = false
        onFullscreenChange(false)
    }

    // In picture-in-picture the window is the video alone: no controls, no info below it.
    val inPip = rememberInPictureInPicture()
    if (fullscreen || inPip) {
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
            holdSpeed = videoScreen.player.holdSpeed,
            onHoldSpeed = viewModel::holdSpeed,
            onSeekToLive = viewModel::seekToLive,
            onSetQuality = viewModel::setQuality,
            onSetAudioTrack = viewModel::setAudioTrack,
            onToggleCaptions = viewModel::setCaptionsEnabled,
            onSelectCaption = viewModel::selectCaption,
            onSetLooping = viewModel::setLooping,
            onSetAudioOnly = viewModel::setAudioOnly,
            onToggleDownload = viewModel::toggleDownload,
            onRetry = viewModel::retryPlayback,
            onCopyDiagnostics = copyDiagnostics,
            player = player,
            modifier = modifier.fillMaxSize(),
            doubleTapSeekSec = videoScreen.player.doubleTapSeekSec,
            nextTitle = nextTitle,
            onPlayNext = playNext,
            onEnterPip = enterPip,
            chapters = chapters,
            previews = previews,
            sleep = sleep,
            onStartSleep = viewModel::startSleep,
            onStartCloseAppSleep = viewModel::startCloseAppSleep,
            onStartEndOfItemSleep = viewModel::startSleepAtEndOfVideo,
            onCancelSleep = viewModel::cancelSleep,
            showControls = !inPip
        )
        return
    }

    // Swipe down on the video, as on YouTube: only the video follows the finger, shrinking toward
    // the mini player's corner while the rest of the page fades away. Past a quarter of the way it
    // settles into that corner and the page closes into the mini player (the same as Back).
    val minimize = remember { androidx.compose.animation.core.Animatable(0f) }
    val dragScope = androidx.compose.runtime.rememberCoroutineScope()
    var pageSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize(1, 1)) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val navBottomPx = androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars.getBottom(density)
    val statusTopPx = androidx.compose.foundation.layout.WindowInsets.Companion.statusBars.getTop(density)
    // Where the mini player sits: bottom-right, above the system's bar, half the width (max 280dp).
    val atTop = MiniPlayerPlacement.atTop
    val onLeft = MiniPlayerPlacement.onLeft
    val target = remember(pageSize, navBottomPx, statusTopPx, density, atTop, onLeft) {
        with(density) {
            val width = pageSize.width.toFloat()
            val miniWidth = minOf(width * 0.5f, 280.dp.toPx())
            val scale = miniWidth / width
            val miniHeight = width * 9f / 16f * scale
            val x = if (onLeft) 12.dp.toPx() else width - 12.dp.toPx() - miniWidth
            val y = if (atTop) {
                12.dp.toPx()
            } else {
                pageSize.height - navBottomPx - 12.dp.toPx() - miniHeight - statusTopPx
            }
            MinimizeTarget(scale, x, y.coerceAtLeast(1f))
        }
    }
    val onMinimizeDrag: (Float) -> Unit = { delta ->
        // The finger's travel sets the pace, wherever the mini player sits (top or bottom).
        dragScope.launch { minimize.snapTo((minimize.value + delta / maxOf(target.y, pageSize.height * 0.4f)).coerceIn(0f, 1f)) }
    }
    val onMinimizeDragEnd: () -> Unit = {
        dragScope.launch {
            if (minimize.value > 0.25f) {
                minimize.animateTo(1f, androidx.compose.animation.core.tween(160))
                onBack()
            } else {
                minimize.animateTo(
                    0f,
                    androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
                )
            }
        }
    }
    val playerShrink = Modifier.graphicsLayer {
        val p = minimize.value
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
        val scale = 1f - (1f - target.scale) * p
        scaleX = scale
        scaleY = scale
        translationX = target.x * p
        translationY = target.y * p
        if (p > 0f) {
            shadowElevation = 8.dp.toPx() * p
            shape = androidx.compose.foundation.shape.RoundedCornerShape((12f * p).dp)
            clip = true
        }
    }
    val pageFade = Modifier.graphicsLayer { alpha = (1f - minimize.value * 4f).coerceIn(0f, 1f) }
    Scaffold(
        modifier = modifier.onSizeChanged { pageSize = it }
    ) { padding ->
        when {
            state.isLoading && state.details == null -> PendingVideoPage(
                preview = state.preview,
                onBack = onBack,
                modifier = Modifier.fillMaxSize().padding(padding)
            )

            state.details == null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                TopAppBar(
                    title = { Text("Video") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
                ErrorState(
                    error = state.error ?: com.morphix.core.model.SourceError.Unknown(),
                    onRetry = viewModel::retryAll,
                    modifier = Modifier.fillMaxSize()
                )
            }

            else -> {
                val details = state.details!!
                var commentsOpen by rememberSaveable(videoId) { mutableStateOf(false) }
                var descriptionOpen by rememberSaveable(videoId) { mutableStateOf(false) }
                // With the info block shown, the description lives behind its "more", as on
                // YouTube; without it, the description stays inline so it is not lost.
                val descriptionInSheet = VideoSectionId.VideoInfo in sections &&
                    VideoSectionId.Description in sections && details.description.isNotBlank()
                val chaptersIndex = chaptersListIndex(
                    sections = sections,
                    chapterCount = chapters.size,
                    descriptionInline = VideoSectionId.Description in sections && !descriptionInSheet,
                    queueSize = queue.size,
                    relatedSize = details.related.size,
                )
                val pageScope = rememberCoroutineScope()
                // The player stays pinned; everything else scrolls underneath it.
                Column(modifier = Modifier.fillMaxSize().padding(padding)) {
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
                        holdSpeed = videoScreen.player.holdSpeed,
                        onHoldSpeed = viewModel::holdSpeed,
                        onSeekToLive = viewModel::seekToLive,
                        onSetQuality = viewModel::setQuality,
                        onSetAudioTrack = viewModel::setAudioTrack,
                        onToggleCaptions = viewModel::setCaptionsEnabled,
                        onSelectCaption = viewModel::selectCaption,
                        onSetLooping = viewModel::setLooping,
                        onSetAudioOnly = viewModel::setAudioOnly,
                        onToggleDownload = viewModel::toggleDownload,
                        onRetry = viewModel::retryPlayback,
                        onCopyDiagnostics = copyDiagnostics,
                        player = player,
                        modifier = Modifier.fillMaxWidth().zIndex(1f).then(playerShrink),
                        doubleTapSeekSec = videoScreen.player.doubleTapSeekSec,
                        nextTitle = nextTitle,
                        onPlayNext = playNext,
                        onEnterPip = enterPip,
                        chapters = chapters,
                        previews = previews,
                        sleep = sleep,
                        onStartSleep = viewModel::startSleep,
                        onStartCloseAppSleep = viewModel::startCloseAppSleep,
                        onStartEndOfItemSleep = viewModel::startSleepAtEndOfVideo,
                        onCancelSleep = viewModel::cancelSleep,
                        onMinimizeDrag = onMinimizeDrag,
                        onMinimizeDragEnd = onMinimizeDragEnd,
                        onChaptersClick = when {
                            chaptersIndex != null -> {
                                { pageScope.launch { listState.animateScrollToItem(chaptersIndex) } }
                            }

                            descriptionInSheet -> {
                                { descriptionOpen = true }
                            }

                            else -> null
                        }
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f).then(pageFade),
                        contentPadding = PaddingValues(bottom = 32.dp)
                    ) {
                        sections.forEach { section ->
                            when (section) {
                                VideoSectionId.Player -> Unit

                                VideoSectionId.VideoInfo -> item(key = "info", contentType = "info") {
                                    VideoInfoSection(
                                        details = details,
                                        showLikeCounts = videoScreen.showLikeCounts,
                                        isSubscribed = state.isSubscribed,
                                        onChannelClick = onChannelClick,
                                        onToggleSubscription = viewModel::toggleSubscription,
                                        onAddToCollection = onAddToCollection?.let { add -> { add(details.video.id) } },
                                        onSaveMoment = onSaveMoment,
                                        onAsk = onAsk,
                                        onMore = if (descriptionInSheet) {
                                            { descriptionOpen = true }
                                        } else {
                                            null
                                        }
                                    )
                                    course?.let { path ->
                                        LessonStrip(
                                            path,
                                            videoId,
                                            onOpen = onVideoClick,
                                            onDone = { done ->
                                                val next = path.nextToDo(videoId).takeIf { done }
                                                viewModel.setLessonDone(done) { next?.let { onVideoClick(it.videoId) } }
                                            },
                                            onNotUnderstood = onNotUnderstood?.let { ask ->
                                                { ask(path.lessons[path.indexOf(videoId)].title, path.title) }
                                            },
                                        )
                                    }
                                }

                                VideoSectionId.Chapters -> if (chapters.size >= 2) {
                                    item(key = "chapters", contentType = "chapters") {
                                        ChaptersSection(
                                            chapters = chapters,
                                            positionMs = state.playback.positionMs,
                                            onSeekTo = viewModel::seekTo,
                                            doneStarts = state.doneChapterStarts,
                                            onSaveChapter = onSaveChapters?.let { save ->
                                                { chapter -> save(listOf(chapter.toSave(chapters, details.video.durationSec))) }
                                            },
                                            onSaveAll = onSaveChapters?.let { save ->
                                                { save(chapters.map { it.toSave(chapters, details.video.durationSec) }) }
                                            },
                                        )
                                    }
                                }

                                VideoSectionId.Description -> if (!descriptionInSheet) {
                                    item(
                                        key = "description",
                                        contentType = "description"
                                    ) {
                                        DescriptionSection(
                                            description = details.description,
                                            expanded = state.descriptionExpanded,
                                            onToggleExpanded = viewModel::toggleDescription,
                                            onTimestampClick = viewModel::seekToTimestamp
                                        )
                                    }
                                }

                                VideoSectionId.Comments -> item(key = "comments", contentType = "comments") {
                                    CommentsTeaser(
                                        state = state,
                                        onOpen = { commentsOpen = true },
                                        onRetry = viewModel::retryComments
                                    )
                                }

                                VideoSectionId.Related -> {
                                    if (queue.isNotEmpty()) {
                                        item(key = "queue_header", contentType = "queue_header") {
                                            QueueHeader(count = queue.size, onClear = viewModel::clearQueue)
                                        }
                                        items(
                                            items = queue,
                                            key = { "queue_${it.id}" },
                                            contentType = { "queue" }
                                        ) { queued ->
                                            QueuedVideoRow(
                                                video = queued,
                                                index = queue.indexOf(queued),
                                                count = queue.size,
                                                onClick = { playQueued(queued) },
                                                onRemove = { viewModel.removeFromQueue(queued.id) },
                                                onMove = { to -> viewModel.moveInQueue(queued.id, to) },
                                                modifier = Modifier.animateItem()
                                            )
                                        }
                                    }
                                    items(
                                        items = details.related,
                                        key = { "related_${it.id}" },
                                        contentType = { "related" }
                                    ) { related ->
                                        VideoCard(
                                            props = VideoCardProps(
                                                style = com.morphix.core.designsystem.component.CardStyle.Feed
                                            ),
                                            video = related,
                                            onClick = { onVideoClick(related.id) },
                                            modifier = Modifier.padding(bottom = 4.dp),
                                            menu = com.morphix.core.designsystem.component.videoMenuEntries(
                                                videoId = related.id,
                                                onQueue = onQueue,
                                                onAddToCollection = onAddToCollection,
                                                likes = LocalVideoLikes.current
                                            ).takeIf { it.isNotEmpty() }?.let { entries ->
                                                { com.morphix.core.designsystem.component.VideoItemMenu(entries) }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (descriptionOpen) {
                    ModalBottomSheet(
                        onDismissRequest = { descriptionOpen = false },
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ) {
                        Text(
                            text = "Description",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.72f),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            item(key = "description") {
                                DescriptionSection(
                                    description = details.description,
                                    expanded = true,
                                    onToggleExpanded = {},
                                    onTimestampClick = { seconds ->
                                        descriptionOpen = false
                                        viewModel.seekToTimestamp(seconds)
                                    }
                                )
                            }
                        }
                    }
                }
                if (commentsOpen) {
                    ModalBottomSheet(
                        onDismissRequest = { commentsOpen = false },
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ) {
                        Text(
                            text = "Comments",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.72f),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            commentsSection(
                                state = state,
                                showLikeCounts = videoScreen.showLikeCounts,
                                onRetry = viewModel::retryComments,
                                onLoadMore = viewModel::loadMoreComments,
                                onToggleExpanded = viewModel::toggleCommentExpanded,
                                onToggleReplies = viewModel::toggleReplies,
                                onLoadMoreReplies = viewModel::loadMoreReplies,
                                onTimestampClick = { seconds ->
                                    commentsOpen = false
                                    viewModel.seekToTimestamp(seconds)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The collapsed comments block: a heading and the first comment. Tapping it opens the full list in
 * a sheet, so related videos stay one scroll away instead of sitting under every comment.
 */
@Composable
private fun CommentsTeaser(state: VideoUiState, onOpen: () -> Unit, onRetry: () -> Unit) {
    val first = state.comments.firstOrNull()
    val failed = state.commentsError != null && first == null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = first != null || failed) { if (failed) onRetry() else onOpen() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("comments-teaser")
    ) {
        Text(text = "Comments", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        when {
            first != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                com.morphix.core.designsystem.component.ChannelAvatar(
                    url = first.avatarUrl,
                    name = first.author,
                    size = 28.dp,
                    modifier = Modifier.padding(end = 12.dp)
                )
                Text(
                    text = first.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Filled.UnfoldMore,
                    contentDescription = "Show comments",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp).size(18.dp)
                )
            }

            state.commentsLoading -> Text(
                text = "Loading comments…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            failed -> Text(
                text = "Couldn't load comments. Tap to retry.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            else -> Text(
                text = "Comments are disabled or there are none.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

internal fun androidx.compose.foundation.lazy.LazyListScope.commentsSection(
    showLikeCounts: Boolean,
    state: VideoUiState,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleExpanded: (String) -> Unit,
    onToggleReplies: (String) -> Unit,
    onLoadMoreReplies: (String) -> Unit,
    onTimestampClick: (Int) -> Unit
) {
    when {
        state.commentsLoading && state.comments.isEmpty() -> item(key = "comments_loading") {
            LoadingState()
        }

        state.commentsError != null && state.comments.isEmpty() -> item(key = "comments_error") {
            ErrorState(
                error = state.commentsError!!,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth()
            )
        }

        state.comments.isEmpty() -> item(key = "comments_empty") {
            Text(
                text = "Comments are disabled or there are none.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        else -> {
            items(
                items = state.comments,
                key = { "comment_${it.id}" },
                contentType = { "comment" }
            ) { comment ->
                val replies = state.replies[comment.id]
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CommentRow(
                        props = CommentRowProps(
                            expanded = comment.id in state.expandedComments,
                            showLikeCount = showLikeCounts
                        ),
                        comment = comment,
                        onToggleExpanded = { onToggleExpanded(comment.id) },
                        onRepliesClick = if (comment.replyCount > 0) {
                            { onToggleReplies(comment.id) }
                        } else {
                            null
                        },
                        onTimestampClick = onTimestampClick
                    )
                    if (replies != null && replies.expanded) {
                        RepliesBlock(
                            showLikeCounts = showLikeCounts,
                            state = replies,
                            onLoadMore = { onLoadMoreReplies(comment.id) },
                            onTimestampClick = onTimestampClick
                        )
                    }
                }
            }
            if (state.commentsHasMore) {
                item(key = "comments_more") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        TextButton(onClick = onLoadMore) { Text("Load more comments") }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepliesBlock(showLikeCounts: Boolean, state: RepliesUiState, onLoadMore: () -> Unit, onTimestampClick: (Int) -> Unit) {
    Column(modifier = Modifier.padding(start = 44.dp)) {
        state.items.forEach { reply ->
            CommentRow(
                props = CommentRowProps(showReplies = false, textMaxLines = 6, showLikeCount = showLikeCounts),
                comment = reply,
                onTimestampClick = onTimestampClick
            )
        }
        if (state.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.padding(8.dp),
                strokeWidth = 2.dp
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
    onSaveMoment: (() -> Unit)? = null,
    onAsk: (() -> Unit)? = null,
    /** Opens the description; null when the definition hides it, which also drops "more". */
    onMore: (() -> Unit)? = null,
    showLikeCounts: Boolean = true
) {
    val video = details.video
    val channelUrl = video.channelUrl?.takeIf { it.isNotBlank() }
    val openChannel = {
        channelUrl?.let(onChannelClick)
        Unit
    }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        // The title and the line under it open the description, as on YouTube.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onMore != null) Modifier.clickable(onClick = onMore) else Modifier)
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("video-title")
            )
            val meta = buildList {
                if (showLikeCounts) Formatters.formatCount(details.likeCount)?.let { add("$it likes") }
                Formatters.formatViews(video.viewCount)?.let(::add)
                Formatters.formatRelativeTime(video.uploadedAt, video.uploadDateText)?.let(::add)
            }
            val line = buildAnnotatedString {
                video.channelName?.let {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)) { append(it) }
                    append("  ")
                }
                append(meta.joinToString("  "))
                if (onMore != null) {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)) { append("  more") }
                }
            }
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            com.morphix.core.designsystem.component.ChannelAvatar(
                url = details.uploaderAvatarUrl ?: video.channelAvatarUrl,
                name = video.channelName ?: "Channel",
                size = 40.dp,
                modifier = Modifier.clip(CircleShape).clickable(onClick = openChannel)
            )
            Spacer(Modifier.width(12.dp))
            SubscribePill(isSubscribed = isSubscribed, onClick = onToggleSubscription)
            Spacer(Modifier.weight(1f))
            VideoActions(
                videoId = video.id,
                videoUrl = video.url,
                onAddToCollection = onAddToCollection,
                onSaveMoment = onSaveMoment,
                onAsk = onAsk,
            )
        }
    }
}

/** A filled pill in the foreground colour; once subscribed, a quiet grey one. */
@Composable
internal fun SubscribePill(isSubscribed: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (isSubscribed) colors.surfaceContainerHigh else colors.onSurface)
            .clickable(onClick = onClick)
            .height(36.dp)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (isSubscribed) "Subscribed" else "Subscribe",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (isSubscribed) colors.onSurface else colors.surface,
            maxLines = 1
        )
    }
}

/**
 * Icon-only actions, like the YouTube watch page. There is no account, so a like stays on the
 * phone; YouTube's own like count is in the line under the title.
 */
@Composable
private fun VideoActions(
    videoId: String,
    videoUrl: String,
    onAddToCollection: (() -> Unit)?,
    onSaveMoment: (() -> Unit)?,
    onAsk: (() -> Unit)?,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    LocalVideoLikes.current?.let { likes ->
        val liked = videoId in likes.ids
        IconButton(onClick = { likes.set(videoId, !liked) }, modifier = Modifier.testTag("like")) {
            Icon(
                if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                contentDescription = if (liked) "Remove like" else "Like"
            )
        }
    }
    IconButton(onClick = { shareVideo(context, videoUrl) }) {
        Icon(Icons.Outlined.Share, contentDescription = "Share")
    }
    if (onAddToCollection != null) {
        IconButton(onClick = onAddToCollection) {
            Icon(Icons.Outlined.PlaylistAdd, contentDescription = "Save")
        }
    }
    Box {
        IconButton(onClick = { menuOpen = true }) {
            Icon(Icons.Filled.MoreHoriz, contentDescription = "More actions")
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (onAsk != null) {
                DropdownMenuItem(
                    text = { Text("Ask about this video") },
                    onClick = {
                        menuOpen = false
                        onAsk()
                    },
                    modifier = Modifier.testTag("ask-video"),
                )
            }
            if (onSaveMoment != null) {
                DropdownMenuItem(
                    text = { Text("Save this moment") },
                    onClick = {
                        menuOpen = false
                        onSaveMoment()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Copy link") },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    clipboard.setText(AnnotatedString(videoUrl))
                    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                }
            )
            DropdownMenuItem(
                text = { Text("Open in YouTube") },
                leadingIcon = { Icon(Icons.Filled.OpenInNew, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    openInYouTube(context, videoUrl)
                }
            )
        }
    }
}

internal fun shareVideo(context: Context, videoUrl: String) {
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

/** Whether the activity is in picture-in-picture, updated as it enters and leaves. */
@Composable
fun rememberInPictureInPicture(): Boolean {
    val activity = LocalContext.current.findActivity() as? androidx.activity.ComponentActivity
    var inPip by remember(activity) {
        mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity?.isInPictureInPictureMode == true)
    }
    DisposableEffect(activity) {
        val listener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> {
            inPip = it.isInPictureInPictureMode
        }
        activity?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    return inPip
}

/** "Up next" above the related list while the queue has videos. */
@Composable
private fun QueueHeader(count: Int, onClear: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp)
            .testTag("queue-header"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (count == 1) "Up next · 1 video" else "Up next · $count videos",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        androidx.compose.material3.TextButton(onClick = onClear, modifier = Modifier.testTag("queue-clear")) {
            Text("Clear")
        }
    }
}

/**
 * One "Up next" video: swipe it sideways to remove it, or drag the handle to move it. The drag
 * moves the item one place each time it passes half a row, so the list reorders under the finger.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueuedVideoRow(
    video: com.morphix.core.model.VideoItem,
    index: Int,
    count: Int,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onMove: (toIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentIndex by androidx.compose.runtime.rememberUpdatedState(index)
    val dismiss = androidx.compose.material3.rememberSwipeToDismissBoxState()
    androidx.compose.runtime.LaunchedEffect(dismiss.currentValue) {
        if (dismiss.currentValue != androidx.compose.material3.SwipeToDismissBoxValue.Settled) onRemove()
    }
    var dragY by remember { mutableStateOf(0f) }
    var rowHeight by remember { mutableStateOf(1) }
    androidx.compose.material3.SwipeToDismissBox(
        state = dismiss,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text("Remove", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
        modifier = modifier
            .testTag("queue:${video.id}")
            .onSizeChanged { rowHeight = it.height.coerceAtLeast(1) }
            .zIndex(if (dragY != 0f) 1f else 0f)
            .graphicsLayer { translationY = dragY }
    ) {
        Row(
            modifier = Modifier.background(MaterialTheme.colorScheme.surface),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .testTag("queue-drag:${video.id}")
                    .pointerInput(video.id) {
                        detectDragGestures(
                            onDragEnd = { dragY = 0f },
                            onDragCancel = { dragY = 0f }
                        ) { change, amount ->
                            change.consume()
                            dragY += amount.y
                            val half = rowHeight / 2f
                            if (dragY > half && currentIndex < count - 1) {
                                onMove(currentIndex + 1)
                                dragY -= rowHeight
                            } else if (dragY < -half && currentIndex > 0) {
                                onMove(currentIndex - 1)
                                dragY += rowHeight
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.DragHandle,
                    contentDescription = "Drag to reorder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            VideoCard(
                props = VideoCardProps(style = com.morphix.core.designsystem.component.CardStyle.Compact),
                video = if (video.title.isBlank()) video.copy(title = "Loading…") else video,
                onClick = onClick,
                modifier = Modifier.weight(1f),
                menu = {
                    com.morphix.core.designsystem.component.VideoItemMenu(
                        entries = buildList {
                            if (index > 0) add("Move to top" to { onMove(0) })
                            add("Remove from queue" to onRemove)
                        }
                    )
                }
            )
        }
    }
}

/**
 * The video page before its details arrive: the card's thumbnail where the player will be, with a
 * small spinner, and the title and channel under it. No blank black screen.
 */
@Composable
private fun PendingVideoPage(
    preview: com.morphix.core.model.VideoPreviews.Preview?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(androidx.compose.ui.graphics.Color.Black)
        ) {
            com.morphix.core.designsystem.image.MorphixAsyncImage(
                url = preview?.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f)))
            CircularProgressIndicator(
                color = androidx.compose.ui.graphics.Color.White,
                strokeWidth = 3.dp,
                modifier = Modifier.align(Alignment.Center).size(40.dp)
            )
            IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) {
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Minimize",
                    tint = androidx.compose.ui.graphics.Color.White
                )
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            val title = preview?.title.orEmpty()
            if (title.isNotBlank()) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                PlaceholderBar(widthFraction = 0.9f)
                Spacer(Modifier.height(8.dp))
                PlaceholderBar(widthFraction = 0.6f)
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    preview?.channelAvatarUrl?.let {
                        com.morphix.core.designsystem.image.MorphixAsyncImage(
                            url = it,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                val channel = preview?.channelName.orEmpty()
                if (channel.isNotBlank()) {
                    Text(channel, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    PlaceholderBar(widthFraction = 0.4f)
                }
            }
        }
    }
}

@Composable
private fun PlaceholderBar(widthFraction: Float) {
    Box(
        Modifier
            .fillMaxWidth(widthFraction)
            .height(14.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}

/** Where the inline player ends up when the page is swiped into the mini player. */
private data class MinimizeTarget(val scale: Float, val x: Float, val y: Float)
