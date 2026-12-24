package com.morphix.feature.video

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.Chapter
import com.morphix.core.model.PlaybackInfo
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** How far (dp) an up or down swipe must travel to enter or leave fullscreen. */
private const val FULLSCREEN_SWIPE_DP = 48

private enum class DragMode { None, Seek, Minimize, Fullscreen, Ignored }

/**
 * The video surface and its controls, shaped like YouTube's: an even dim over the video with a
 * collapse chevron and thin captions and settings icons on top; previous, play and next in the
 * centre; the times, the chapter and fullscreen at the bottom; and a red progress bar on the video's
 * bottom edge that stays as a thin line while the controls are hidden. Dragging sideways seeks; a
 * vertical drag does nothing (volume is the phone's own buttons).
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerSection(
    playback: PlaybackInfo,
    hasCaptions: Boolean,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetQuality: (Int?) -> Unit,
    onToggleCaptions: (Boolean) -> Unit,
    /** Picks an audio track by id (several-language videos). */
    onSetAudioTrack: (String?) -> Unit = {},
    onRetry: () -> Unit,
    /** Copies the recent playback failures; null hides the button. */
    onCopyDiagnostics: (() -> Unit)? = null,
    player: Player?,
    modifier: Modifier = Modifier,
    doubleTapSeekSec: Int = 10,
    nextTitle: String? = null,
    onPlayNext: (() -> Unit)? = null,
    onEnterPip: (() -> Unit)? = null,
    /** Chapter starts, in order; they split the seek bar and name the pill beside the time. */
    chapters: List<Chapter> = emptyList(),
    /** Pictures shown while seeking; null shows the time alone. */
    previews: com.morphix.core.model.SeekPreviews? = null,
    /** Opens the chapter list; null leaves the chapter pill as a label. */
    onChaptersClick: (() -> Unit)? = null,
    /** False in picture-in-picture: the video only, with no controls or gesture hints. */
    showControls: Boolean = true,
    /** Picks a caption track by url; null turns captions off. */
    onSelectCaption: (String?) -> Unit = { onToggleCaptions(it != null) },
    onSetLooping: (Boolean) -> Unit = {},
    onSetAudioOnly: (Boolean) -> Unit = {},
    onToggleDownload: () -> Unit = {},
    sleep: com.morphix.media.SleepTimer.State = com.morphix.media.SleepTimer.State(),
    onStartSleep: (Int) -> Unit = {},
    onStartCloseAppSleep: (Int) -> Unit = {},
    onStartEndOfItemSleep: () -> Unit = {},
    onCancelSleep: () -> Unit = {},
    /** A downward drag on the video: how far it moved (px), then [onMinimizeDragEnd]. Null: no gesture. */
    onMinimizeDrag: ((Float) -> Unit)? = null,
    onMinimizeDragEnd: () -> Unit = {},
    /** Speed while a finger rests on the video; 0 turns the gesture off. */
    holdSpeed: Float = 2f,
    /** Applies [holdSpeed] while held; null goes back. */
    onHoldSpeed: (Float?) -> Unit = {},
    /** Jumps to the newest part of a live stream. */
    onSeekToLive: () -> Unit = {}
) {
    val minimizeDrag by rememberUpdatedState(onMinimizeDrag)
    val fullscreenState = rememberUpdatedState(fullscreen)
    val toggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val minimizeDragEnd by rememberUpdatedState(onMinimizeDragEnd)
    var controlsVisible by remember { mutableStateOf(true) }
    var settingsOpen by remember { mutableStateOf(false) }
    var seekPreview by remember { mutableStateOf<Long?>(null) }

    /** Where a finger on the seek bar is. */
    var barScrub by remember { mutableStateOf<Long?>(null) }
    var seekRipple by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var holding by remember { mutableStateOf(false) }
    val duration = playback.seekableMs
    // At the end there is nothing to watch behind the controls, so they stay.
    val controlsShown = controlsVisible || playback.isEnded
    val canHold by rememberUpdatedState(playback.isPlaying && !playback.isLive && holdSpeed > 0f)
    val holdTo by rememberUpdatedState(holdSpeed)
    val hold by rememberUpdatedState(onHoldSpeed)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val inlineModifier = if (configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
        Modifier.fillMaxWidth().height(with(density) { (containerHeightPx * 0.62f).toDp() })
    } else {
        Modifier.fillMaxWidth().aspectRatio(16f / 9f)
    }
    val positionState = rememberUpdatedState(playback.positionMs)
    val durationState = rememberUpdatedState(duration)
    val canSeek by rememberUpdatedState(playback.live?.canSeek != false)

    // Not while a finger is on the seek bar: hiding the controls would take the bar away from it.
    LaunchedEffect(playback.isPlaying, controlsVisible, playback.isEnded, barScrub != null) {
        if (controlsVisible && playback.isPlaying && !playback.isEnded && barScrub == null) {
            delay(3_000)
            controlsVisible = false
        }
    }
    LaunchedEffect(seekRipple) {
        if (seekRipple != null) {
            delay(650)
            seekRipple = null
        }
    }
    // The controls must appear when paused or ended, even if they had faded out.
    LaunchedEffect(playback.isPlaying, playback.isEnded) {
        if (!playback.isPlaying || playback.isEnded) controlsVisible = true
    }

    // Leaving the page (or turning fullscreen) mid-hold must not leave the speed up.
    DisposableEffect(Unit) { onDispose { if (holding) hold(null) } }

    DisposableEffect(fullscreen) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            if (fullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    Box(
        modifier = modifier
            .then(if (fullscreen) Modifier.fillMaxSize() else inlineModifier)
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setKeepContentOnPlayerReset(true)
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            update = { playerView -> playerView.player = player },
            onRelease = { playerView -> playerView.player = null },
            modifier = Modifier.fillMaxSize()
        )

        // Gestures. Taps toggle the controls; a double tap seeks; a sideways drag seeks. A downward
        // drag pulls the page into the mini player (as on YouTube); other vertical drags are left
        // alone. The seek bar and the buttons above consume their own gestures.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(doubleTapSeekSec) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        // Hold to speed up, let go to return, as on YouTube.
                        onLongPress = {
                            if (canHold) {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                holding = true
                                hold(holdTo)
                            }
                        },
                        onDoubleTap = { offset ->
                            val forward = offset.x >= size.width / 2f
                            val seconds = if (forward) doubleTapSeekSec else -doubleTapSeekSec
                            onSeekBy(seconds * 1_000L)
                            seekRipple = forward to doubleTapSeekSec
                        }
                    )
                }
                // The hold lasts until the finger lifts, however much it moves meanwhile.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (holding && event.changes.none { it.pressed }) {
                                holding = false
                                hold(null)
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    var mode = DragMode.None
                    var total = Offset.Zero
                    var startPosition = 0L
                    detectDragGestures(
                        onDragStart = {
                            mode = if (holding) DragMode.Ignored else DragMode.None
                            total = Offset.Zero
                            startPosition = positionState.value
                        },
                        onDrag = { change, amount ->
                            total += amount
                            if (mode == DragMode.None) {
                                val slop = viewConfiguration.touchSlop
                                if (abs(total.x) > slop || abs(total.y) > slop) {
                                    mode = when {
                                        abs(total.x) > abs(total.y) -> DragMode.Seek

                                        // Inline: down minimises, up goes fullscreen. Fullscreen: down leaves it.
                                        !fullscreenState.value && total.y > 0 && minimizeDrag != null -> DragMode.Minimize

                                        !fullscreenState.value && total.y < 0 -> DragMode.Fullscreen

                                        fullscreenState.value && total.y > 0 -> DragMode.Fullscreen

                                        else -> DragMode.Ignored
                                    }
                                    if (mode == DragMode.Minimize) minimizeDrag?.invoke(total.y)
                                }
                            } else if (mode == DragMode.Minimize) {
                                minimizeDrag?.invoke(amount.y)
                                change.consume()
                            } else if (mode == DragMode.Fullscreen) {
                                change.consume()
                            }
                            if (mode == DragMode.Seek) {
                                val length = durationState.value
                                if (length > 0 && canSeek) {
                                    val delta = (total.x / size.width * length).toLong()
                                    seekPreview = (startPosition + delta).coerceIn(0L, length)
                                }
                                change.consume()
                            }
                        },
                        onDragEnd = {
                            seekPreview?.let(onSeekTo)
                            seekPreview = null
                            if (mode == DragMode.Minimize) minimizeDragEnd()
                            if (mode == DragMode.Fullscreen && abs(total.y) > FULLSCREEN_SWIPE_DP.dp.toPx()) toggleFullscreen()
                            mode = DragMode.None
                        },
                        onDragCancel = {
                            seekPreview = null
                            if (mode == DragMode.Minimize) minimizeDragEnd()
                            mode = DragMode.None
                        }
                    )
                }
        )

        if (playback.audioOnly) {
            OverlayPill(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 12.dp)
            ) {
                Text("Audio only", color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }

        if (playback.isBuffering || (!playback.isReady && !playback.isEnded && playback.errorMessage == null)) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(40.dp),
                color = Color.White,
                strokeWidth = 3.dp
            )
        }

        if (showControls && controlsShown && !holding && playback.errorMessage == null) {
            // One even dim over the whole video, as on YouTube, rather than bands top and bottom.
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)))
            Column(modifier = Modifier.fillMaxSize()) {
                PlayerTopBar(
                    title = playback.title,
                    hasCaptions = hasCaptions,
                    captionsEnabled = playback.captionsEnabled,
                    fullscreen = fullscreen,
                    onBack = onBack,
                    onToggleCaptions = onToggleCaptions,
                    onOpenSettings = { settingsOpen = true }
                )
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (previews != null && (seekPreview ?: barScrub) != null) return@Box
                    // A finished video offers what comes next in the place of the buttons.
                    if (playback.isEnded) {
                        EndedCard(nextTitle = nextTitle, onReplay = onTogglePlayPause, onPlayNext = onPlayNext)
                        return@Box
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(if (fullscreen) 64.dp else 40.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // No previous video to go back to yet: shown dimmed, as YouTube does.
                        CenterButton(
                            icon = Icons.Filled.SkipPrevious,
                            description = "Previous video",
                            size = 44.dp,
                            iconSize = 26.dp,
                            enabled = false,
                            onClick = {}
                        )
                        CenterButton(
                            icon = if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            description = if (playback.isPlaying) "Pause" else "Play",
                            size = 58.dp,
                            iconSize = 38.dp,
                            onClick = onTogglePlayPause
                        )
                        CenterButton(
                            icon = Icons.Filled.SkipNext,
                            description = "Next video",
                            size = 44.dp,
                            iconSize = 26.dp,
                            enabled = onPlayNext != null,
                            onClick = { onPlayNext?.invoke() }
                        )
                    }
                }
                PlayerBottomBar(
                    playback = playback,
                    fullscreen = fullscreen,
                    doubleTapSeekSec = doubleTapSeekSec,
                    onSeekTo = onSeekTo,
                    onSeekBy = onSeekBy,
                    onToggleFullscreen = onToggleFullscreen,
                    onEnterPip = onEnterPip,
                    chapters = chapters,
                    onChaptersClick = onChaptersClick,
                    onSeekToLive = onSeekToLive,
                    onScrub = { barScrub = it },
                    labelScrub = previews == null
                )
            }
        } else if (showControls && !fullscreen && playback.errorMessage == null && duration > 0 && !playback.isLive) {
            // Controls hidden: a thin progress line along the bottom edge.
            val played = (playback.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            val accent = com.morphix.core.designsystem.LocalThemeTokens.current.accent
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp)) {
                drawRect(Color.White.copy(alpha = 0.25f))
                drawRect(accent, size = Size(size.width * played, size.height))
                drawSegments(playback.segments, duration, 0f, size.height)
            }
        }

        val seekingTo = seekPreview ?: barScrub
        val offer = playback.skipOffer
        if (showControls && offer != null && seekingTo == null && playback.errorMessage == null) {
            OverlayPill(
                onClick = { onSeekTo(offer.endMs) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = if (controlsShown || fullscreen) 64.dp else 16.dp)
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(segmentColor(offer.category)))
                Text(
                    text = "Skip ${com.morphix.core.model.SponsorSegments.label(offer.category)}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 6.dp)
                )
                Icon(
                    Icons.Filled.SkipNext,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(start = 2.dp).size(18.dp)
                )
            }
        }

        playback.errorMessage?.let { message ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.75f), MaterialTheme.shapes.medium)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(message, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Row {
                    Button(onClick = onRetry) { Text("Retry") }
                    if (onCopyDiagnostics != null) {
                        TextButton(onClick = onCopyDiagnostics) { Text("Copy log", color = Color.White) }
                    }
                }
            }
        }

        if (holding) {
            OverlayPill(modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp)) {
                Text("${Formatters.formatSpeed(holdSpeed)} speed", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }

        if (seekingTo != null && previews != null) {
            SeekPreviewCard(
                positionMs = seekingTo,
                durationMs = duration,
                previews = previews,
                chapters = chapters,
                large = fullscreen,
                modifier = Modifier.align(Alignment.BottomStart).padding(bottom = if (fullscreen) 108.dp else 74.dp)
            )
        } else {
            seekPreview?.let { SeekHint(positionMs = it, modifier = Modifier.align(Alignment.Center)) }
        }

        seekRipple?.let { (forward, seconds) ->
            Row(
                modifier = Modifier
                    .align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 24.dp)
                    .background(Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${if (forward) "+" else "-"}$seconds s",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }

    if (settingsOpen) {
        PlayerSettingsSheet(
            playback = playback,
            hasCaptions = hasCaptions,
            onDismiss = { settingsOpen = false },
            onSetSpeed = onSetSpeed,
            onSetQuality = onSetQuality,
            onSetAudioTrack = onSetAudioTrack,
            onSelectCaption = onSelectCaption,
            onSetLooping = onSetLooping,
            onSetAudioOnly = onSetAudioOnly,
            onToggleDownload = onToggleDownload,
            sleep = sleep,
            onStartSleep = onStartSleep,
            onStartCloseAppSleep = onStartCloseAppSleep,
            onStartEndOfItemSleep = onStartEndOfItemSleep,
            onCancelSleep = onCancelSleep
        )
    }
}

/** What a finished video shows: watch it again, or go on to the next one. */
@Composable
private fun EndedCard(nextTitle: String?, onReplay: () -> Unit, onPlayNext: (() -> Unit)?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
        if (onPlayNext != null && nextTitle != null) {
            Text(text = "Up next", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
            Text(
                text = nextTitle,
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.morphix.core.designsystem.component.PillButton(label = "Replay", onClick = onReplay, filled = false)
            if (onPlayNext != null) {
                com.morphix.core.designsystem.component.PillButton(label = "Play next", onClick = onPlayNext)
            }
        }
    }
}

/** "LIVE", bright at the newest part; behind it, how far, and a tap goes back to it. */
@Composable
private fun LiveBadge(live: com.morphix.core.model.LivePlayback, onSeekToLive: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = !live.atEdge, onClickLabel = "Go to live", onClick = onSeekToLive)
            .padding(vertical = 4.dp, horizontal = 2.dp)
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (live.atEdge) Color(0xFFFF0033) else Color(0xFFAAAAAA)))
        Text(
            text = if (live.atEdge) "LIVE" else "LIVE  -${Formatters.formatDurationMs(live.behindMs)}",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

@Composable
private fun PlayerTopBar(
    title: String?,
    hasCaptions: Boolean,
    captionsEnabled: Boolean,
    fullscreen: Boolean,
    onBack: () -> Unit,
    onToggleCaptions: (Boolean) -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (fullscreen) Modifier.statusBarsPadding().padding(horizontal = 16.dp) else Modifier)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = if (fullscreen) "Exit fullscreen" else "Minimise",
                tint = Color.White,
                modifier = Modifier.size(28.dp)
            )
        }
        // The title shows in fullscreen only; inline it is right below the video.
        if (fullscreen && !title.isNullOrBlank()) {
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp)
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (hasCaptions) {
            IconButton(onClick = { onToggleCaptions(!captionsEnabled) }) {
                Icon(
                    if (captionsEnabled) Icons.Filled.ClosedCaption else Icons.Outlined.ClosedCaption,
                    contentDescription = if (captionsEnabled) "Turn captions off" else "Turn captions on",
                    tint = Color.White,
                    modifier = Modifier.size(TOP_ICON)
                )
            }
        }
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Outlined.Settings, contentDescription = "Playback settings", tint = Color.White, modifier = Modifier.size(TOP_ICON))
        }
    }
}

@Composable
private fun PlayerBottomBar(
    playback: PlaybackInfo,
    fullscreen: Boolean,
    doubleTapSeekSec: Int,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: (() -> Unit)?,
    chapters: List<Chapter>,
    onChaptersClick: (() -> Unit)?,
    onSeekToLive: () -> Unit,
    onScrub: (Long?) -> Unit,
    labelScrub: Boolean
) {
    val duration = playback.durationMs
    val live = playback.live
    val current = chapters.lastOrNull { it.startMs <= playback.positionMs }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (fullscreen) Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp) else Modifier)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 4.dp)
        ) {
            if (live != null) {
                LiveBadge(live, onSeekToLive)
            } else {
                // "6:11 / 12:23": the position bright, the length a little dimmer.
                Text(
                    text = androidx.compose.ui.text.buildAnnotatedString {
                        // At the end the player can report a little more than the length.
                        val shown = if (duration > 0) playback.positionMs.coerceAtMost(duration) else playback.positionMs
                        append(Formatters.formatDurationMs(shown) ?: "0:00")
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(alpha = 0.7f)))
                        append(" / " + (Formatters.formatDurationMs(duration) ?: "--:--"))
                        pop()
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }
            // The chapter name and a chevron take the free space up to the buttons, then ellipsise.
            Box(modifier = Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
                if (current != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(CircleShape)
                            .then(if (onChaptersClick != null) Modifier.clickable(onClick = onChaptersClick) else Modifier)
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = current.title,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (onChaptersClick != null) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            if (fullscreen) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onSeekBy(-doubleTapSeekSec * 1_000L) },
                            onLongClick = {
                                if (chapters.isNotEmpty()) {
                                    onSeekTo(previousChapterTarget(chapters, playback.positionMs))
                                } else {
                                    onSeekBy(-doubleTapSeekSec * 1_000L)
                                }
                            }
                        )
                        .semantics {
                            contentDescription = "Back $doubleTapSeekSec seconds; hold for the previous chapter"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Replay10, contentDescription = null, tint = Color.White, modifier = Modifier.size(BOTTOM_ICON))
                }
                IconButton(onClick = { onSeekBy(doubleTapSeekSec * 1_000L) }) {
                    Icon(
                        Icons.Filled.Forward10,
                        contentDescription = "Forward $doubleTapSeekSec seconds",
                        tint = Color.White,
                        modifier = Modifier.size(BOTTOM_ICON)
                    )
                }
                if (onEnterPip != null) {
                    IconButton(onClick = onEnterPip) {
                        Icon(
                            Icons.Outlined.PictureInPictureAlt,
                            contentDescription = "Picture in picture",
                            tint = Color.White,
                            modifier = Modifier.size(BOTTOM_ICON)
                        )
                    }
                }
            }
            IconButton(onClick = onToggleFullscreen) {
                Icon(
                    imageVector = if (fullscreen) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                    contentDescription = if (fullscreen) "Exit fullscreen" else "Fullscreen",
                    tint = Color.White,
                    modifier = Modifier.size(BOTTOM_ICON)
                )
            }
        }
        if (live == null || live.canSeek) {
            PlayerSeekBar(
                playback = playback,
                onSeekTo = onSeekTo,
                chapters = chapters,
                onEdge = !fullscreen,
                onScrub = onScrub,
                labelScrub = labelScrub,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PlayerSeekBar(
    playback: PlaybackInfo,
    onSeekTo: (Long) -> Unit,
    chapters: List<Chapter> = emptyList(),
    /** Inline: the bar sits on the video's bottom edge, as on YouTube. */
    onEdge: Boolean = false,
    /** Where the finger is while it drags the bar; null when it lets go. */
    onScrub: (Long?) -> Unit = {},
    /** Shows the time above the bar while dragging. */
    labelScrub: Boolean = true,
    modifier: Modifier = Modifier
) {
    var scrub by remember { mutableStateOf<Long?>(null) }
    val duration = playback.seekableMs
    // Read inside the gesture: a live stream's length changes while a finger is on the bar.
    val currentDuration by rememberUpdatedState(duration)
    val report by rememberUpdatedState(onScrub)
    val seek by rememberUpdatedState(onSeekTo)
    val shown = scrub ?: playback.positionMs
    val played = if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val buffered = if (duration > 0) (playback.bufferedMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val playedColor = com.morphix.core.designsystem.LocalThemeTokens.current.accent
    Column(modifier) {
        if (scrub != null && labelScrub) {
            val chapter = chapterAt(chapters, shown)
            Text(
                text = listOfNotNull(Formatters.formatDurationMs(shown) ?: "0:00", chapter?.title).joinToString(" · "),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, bottom = 1.dp)
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (onEdge) 22.dp else 28.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (currentDuration <= 0) return@awaitEachGesture
                        fun moveTo(x: Float) {
                            val length = currentDuration
                            scrub = (x / size.width * length).toLong().coerceIn(0L, length)
                            report(scrub)
                        }
                        try {
                            moveTo(down.position.x)
                            down.consume()
                            var up = false
                            while (!up) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (change.changedToUpIgnoreConsumed()) {
                                    up = true
                                } else if (change.positionChanged()) {
                                    moveTo(change.position.x)
                                    change.consume()
                                }
                            }
                            scrub?.let { seek(it) }
                        } finally {
                            scrub = null
                            report(null)
                        }
                    }
                }
        ) {
            val barHeight = (if (scrub != null) 5.dp else 3.dp).toPx()
            val radius = if (onEdge) 0f else barHeight / 2f
            val centerY = if (onEdge) size.height - barHeight / 2f else size.height / 2f
            val top = centerY - barHeight / 2f
            drawRoundRect(
                color = Color.White.copy(alpha = 0.3f),
                topLeft = Offset(0f, top),
                size = Size(size.width, barHeight),
                cornerRadius = CornerRadius(radius)
            )
            if (buffered > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.5f),
                    topLeft = Offset(0f, top),
                    size = Size(size.width * buffered, barHeight),
                    cornerRadius = CornerRadius(radius)
                )
            }
            if (played > 0f) {
                drawRoundRect(
                    color = playedColor,
                    topLeft = Offset(0f, top),
                    size = Size(size.width * played, barHeight),
                    cornerRadius = CornerRadius(radius)
                )
            }
            drawSegments(playback.segments, duration, top, barHeight)
            // Chapter starts cut small gaps into the bar.
            if (duration > 0) {
                val gap = 2.dp.toPx()
                chapters.forEach { chapter ->
                    val start = chapter.startMs
                    if (start in 1 until duration) {
                        val x = size.width * start / duration
                        drawRect(Color.Black, topLeft = Offset(x - gap / 2f, top), size = Size(gap, barHeight))
                    }
                }
            }
            drawCircle(
                color = playedColor,
                radius = (if (scrub != null) 8.dp else 6.dp).toPx(),
                center = Offset(size.width * played, centerY)
            )
        }
    }
}

/**
 * SponsorBlock's colours per category, so the timeline reads like other SponsorBlock clients.
 * The model's guesses use the same colour, a little fainter.
 */
internal fun segmentColor(category: String): Color = when (category) {
    "sponsor" -> Color(0xFF00D400)
    "selfpromo" -> Color(0xFFFFFF00)
    "interaction" -> Color(0xFFCC00FF)
    "intro" -> Color(0xFF00FFFF)
    "outro" -> Color(0xFF0202ED)
    "preview" -> Color(0xFF008FD6)
    "music_offtopic" -> Color(0xFFFF9900)
    "filler" -> Color(0xFF7300FF)
    else -> Color(0xFFB0B0B0)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSegments(
    segments: List<com.morphix.core.model.SponsorSegment>,
    duration: Long,
    top: Float,
    height: Float
) {
    if (duration <= 0) return
    segments.forEach { segment ->
        val start = size.width * segment.startMs.coerceIn(0, duration) / duration
        val end = size.width * segment.endMs.coerceIn(0, duration) / duration
        if (end > start) {
            drawRect(
                segmentColor(segment.category).copy(alpha = if (segment.predicted) 0.7f else 1f),
                topLeft = Offset(start, top),
                size = Size(maxOf(end - start, 2f), height)
            )
        }
    }
}

/** A translucent dark pill for text over the video. */
@Composable
private fun OverlayPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** A centre control: a white icon on a faint dark circle; dimmed and inert when [enabled] is false. */
@Composable
private fun CenterButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(size)
            .background(Color.Black.copy(alpha = 0.28f), CircleShape)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color.White.copy(alpha = if (enabled) 1f else 0.4f),
            modifier = Modifier.size(iconSize)
        )
    }
}

private val TOP_ICON = 24.dp
private val BOTTOM_ICON = 22.dp

@Composable
private fun SeekHint(positionMs: Long, modifier: Modifier = Modifier) {
    Text(
        text = Formatters.formatDurationMs(positionMs) ?: "0:00",
        color = Color.White,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.medium)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    )
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
