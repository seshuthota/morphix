package com.morphix.feature.video

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.provider.Settings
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.VolumeUp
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
import com.morphix.core.model.PlaybackInfo
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private enum class DragMode { None, Seek, Volume, Brightness }

private sealed interface GestureOverlay {
    data class Seek(val positionMs: Long) : GestureOverlay
    data class Volume(val level: Int, val max: Int) : GestureOverlay
    data class Brightness(val value: Float) : GestureOverlay
}

/**
 * The video surface and its controls. The layout follows the familiar player shape: a top gradient
 * with back, title, captions and settings; centre play and next; a thin progress bar with the times;
 * and a bottom row for seek, picture-in-picture and fullscreen. Dragging horizontally seeks;
 * dragging vertically on the left changes brightness and on the right changes volume. The system
 * volume and the window brightness are the only device state touched, and the brightness is
 * window-local.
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
    onCancelSleep: () -> Unit = {}
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var settingsOpen by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf<GestureOverlay?>(null) }
    var seekRipple by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    val duration = playback.durationMs
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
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

    LaunchedEffect(playback.isPlaying, controlsVisible, playback.isEnded) {
        if (controlsVisible && playback.isPlaying && !playback.isEnded) {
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

        // Gestures. Taps toggle the controls; a double tap seeks; a drag seeks or changes
        // brightness/volume. The seek bar and the buttons above consume their own gestures.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(doubleTapSeekSec) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            val forward = offset.x >= size.width / 2f
                            val seconds = if (forward) doubleTapSeekSec else -doubleTapSeekSec
                            onSeekBy(seconds * 1_000L)
                            seekRipple = forward to doubleTapSeekSec
                        }
                    )
                }
                .pointerInput(Unit) {
                    var mode = DragMode.None
                    var total = Offset.Zero
                    var start = Offset.Zero
                    var startPosition = 0L
                    var startVolume = 0
                    var maxVolume = 1
                    var startBrightness = 1f
                    detectDragGestures(
                        onDragStart = { offset ->
                            mode = DragMode.None
                            total = Offset.Zero
                            start = offset
                            startPosition = positionState.value
                            maxVolume = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
                            startVolume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                            startBrightness = windowBrightness(context, activity)
                        },
                        onDrag = { change, amount ->
                            total += amount
                            if (mode == DragMode.None) {
                                val slop = viewConfiguration.touchSlop
                                if (abs(total.x) > slop || abs(total.y) > slop) {
                                    mode = if (abs(total.x) > abs(total.y)) {
                                        DragMode.Seek
                                    } else if (start.x < size.width / 2f) {
                                        DragMode.Brightness
                                    } else {
                                        DragMode.Volume
                                    }
                                }
                            }
                            when (mode) {
                                DragMode.Seek -> {
                                    val length = durationState.value
                                    if (length > 0) {
                                        val delta = (total.x / size.width * length).toLong()
                                        val target = (startPosition + delta).coerceIn(0L, length)
                                        overlay = GestureOverlay.Seek(target)
                                    }
                                }

                                DragMode.Volume -> {
                                    val delta = (-total.y / size.height * maxVolume).roundToInt()
                                    val target = (startVolume + delta).coerceIn(0, maxVolume)
                                    audio?.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                    overlay = GestureOverlay.Volume(target, maxVolume)
                                }

                                DragMode.Brightness -> {
                                    val target = (startBrightness - total.y / size.height).coerceIn(0.05f, 1f)
                                    setWindowBrightness(activity, target)
                                    overlay = GestureOverlay.Brightness(target)
                                }

                                DragMode.None -> Unit
                            }
                            if (mode != DragMode.None) change.consume()
                        },
                        onDragEnd = {
                            (overlay as? GestureOverlay.Seek)?.let { onSeekTo(it.positionMs) }
                            overlay = null
                            mode = DragMode.None
                        },
                        onDragCancel = {
                            overlay = null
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

        if (playback.isBuffering || (!playback.isReady && playback.errorMessage == null)) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(40.dp),
                color = Color.White,
                strokeWidth = 3.dp
            )
        }

        if (showControls && controlsVisible && playback.errorMessage == null) {
            Column(modifier = Modifier.fillMaxSize()) {
                PlayerTopBar(
                    title = playback.title,
                    channelName = playback.channelName,
                    hasCaptions = hasCaptions,
                    captionsEnabled = playback.captionsEnabled,
                    fullscreen = fullscreen,
                    onBack = onBack,
                    onToggleCaptions = onToggleCaptions,
                    onOpenSettings = { settingsOpen = true }
                )
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircleButton(
                            icon = if (playback.isPlaying && !playback.isEnded) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            description = if (playback.isPlaying) "Pause" else "Play",
                            size = 64.dp,
                            onClick = {
                                if (playback.isEnded) onSeekTo(0)
                                onTogglePlayPause()
                            }
                        )
                        if (onPlayNext != null) {
                            CircleButton(
                                icon = Icons.Filled.SkipNext,
                                description = "Next video",
                                size = 52.dp,
                                onClick = onPlayNext
                            )
                        }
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
                    onChaptersClick = onChaptersClick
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

        if (showControls && playback.isEnded && playback.errorMessage == null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f), MaterialTheme.shapes.large)
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Up next",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = nextTitle ?: playback.title.orEmpty(),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = {
                        onSeekTo(0)
                        onTogglePlayPause()
                    }) { Text("Replay") }
                    if (onPlayNext != null) {
                        TextButton(onClick = onPlayNext) { Text("Play next") }
                    }
                }
            }
        }

        overlay?.let { current ->
            GestureHint(
                overlay = current,
                modifier = Modifier.align(Alignment.Center)
            )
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

@Composable
private fun PlayerTopBar(
    title: String?,
    channelName: String?,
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
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.82f), Color.Transparent)
                )
            )
            .then(if (fullscreen) Modifier.statusBarsPadding() else Modifier)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
        }
        Column(modifier = Modifier.weight(1f)) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!channelName.isNullOrBlank()) {
                Text(
                    text = channelName,
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (hasCaptions) {
            IconButton(onClick = { onToggleCaptions(!captionsEnabled) }) {
                Icon(
                    Icons.Filled.ClosedCaption,
                    contentDescription = if (captionsEnabled) "Turn captions off" else "Turn captions on",
                    tint = if (captionsEnabled) com.morphix.core.designsystem.LocalThemeTokens.current.accent else Color.White
                )
            }
        }
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Filled.Settings, contentDescription = "Playback settings", tint = Color.White)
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
    onChaptersClick: (() -> Unit)?
) {
    val duration = playback.durationMs
    val current = chapters.lastOrNull { it.startSec * 1_000L <= playback.positionMs }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                )
            )
            .then(if (fullscreen) Modifier.navigationBarsPadding() else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A dark pill with "position / length", then the current chapter, as on YouTube.
            OverlayPill {
                Text(
                    text = (Formatters.formatDurationMs(playback.positionMs) ?: "0:00") + " / " +
                        (Formatters.formatDurationMs(duration) ?: "--:--"),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
            }
            // The chapter pill takes the free space up to the buttons, then ellipsises.
            Box(modifier = Modifier.weight(1f).padding(start = 6.dp, end = 4.dp)) {
                if (current != null) {
                    OverlayPill(onClick = onChaptersClick) {
                        Text(
                            text = current.label,
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (onChaptersClick != null) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            if (fullscreen) {
                Box(
                    Modifier
                        .size(48.dp)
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
                    Icon(Icons.Filled.Replay10, contentDescription = null, tint = Color.White)
                }
                IconButton(onClick = { onSeekBy(doubleTapSeekSec * 1_000L) }) {
                    Icon(Icons.Filled.Forward10, contentDescription = "Forward $doubleTapSeekSec seconds", tint = Color.White)
                }
            }
            if (onEnterPip != null) {
                IconButton(onClick = onEnterPip) {
                    Icon(Icons.Filled.PictureInPictureAlt, contentDescription = "Picture in picture", tint = Color.White)
                }
            }
            IconButton(onClick = onToggleFullscreen) {
                Icon(
                    imageVector = if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = if (fullscreen) "Exit fullscreen" else "Fullscreen",
                    tint = Color.White
                )
            }
        }
        PlayerSeekBar(
            playback = playback,
            onSeekTo = onSeekTo,
            chapters = chapters,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PlayerSeekBar(
    playback: PlaybackInfo,
    onSeekTo: (Long) -> Unit,
    chapters: List<Chapter> = emptyList(),
    modifier: Modifier = Modifier
) {
    var scrub by remember { mutableStateOf<Long?>(null) }
    val duration = playback.durationMs
    val shown = scrub ?: playback.positionMs
    val played = if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val buffered = if (duration > 0) (playback.bufferedMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val playedColor = com.morphix.core.designsystem.LocalThemeTokens.current.accent
    Column(modifier) {
        if (scrub != null) {
            val chapter = chapterAt(chapters, shown)
            Text(
                text = listOfNotNull(Formatters.formatDurationMs(shown) ?: "0:00", chapter?.label).joinToString(" · "),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 2.dp, bottom = 1.dp)
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(duration) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (duration <= 0) return@awaitEachGesture
                        fun targetFor(x: Float): Long = (x / size.width * duration).toLong().coerceIn(0L, duration)
                        scrub = targetFor(down.position.x)
                        down.consume()
                        var up = false
                        while (!up) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.changedToUpIgnoreConsumed()) {
                                up = true
                            } else if (change.positionChanged()) {
                                scrub = targetFor(change.position.x)
                                change.consume()
                            }
                        }
                        scrub?.let(onSeekTo)
                        scrub = null
                    }
                }
        ) {
            val barHeight = 3.dp.toPx()
            val radius = barHeight / 2f
            val top = size.height / 2f - barHeight / 2f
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
            // Chapter starts cut small gaps into the bar.
            if (duration > 0) {
                val gap = 2.dp.toPx()
                chapters.forEach { chapter ->
                    val start = chapter.startSec * 1_000L
                    if (start in 1 until duration) {
                        val x = size.width * start / duration
                        drawRect(Color.Black, topLeft = Offset(x - gap / 2f, top), size = Size(gap, barHeight))
                    }
                }
            }
            drawCircle(
                color = playedColor,
                radius = 6.dp.toPx(),
                center = Offset(size.width * played, size.height / 2f)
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

@Composable
private fun CircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(size)
            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color.White,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

@Composable
private fun GestureHint(overlay: GestureOverlay, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.7f), MaterialTheme.shapes.medium)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (overlay) {
            is GestureOverlay.Seek -> {
                Text(
                    text = Formatters.formatDurationMs(overlay.positionMs) ?: "0:00",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            is GestureOverlay.Volume -> {
                Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${overlay.level * 100 / overlay.max.coerceAtLeast(1)}%",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            is GestureOverlay.Brightness -> {
                Icon(Icons.Filled.Brightness6, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(overlay.value * 100).roundToInt()}%",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun windowBrightness(context: Context, activity: Activity?): Float {
    val window = activity?.window ?: return 1f
    val current = window.attributes.screenBrightness
    if (current >= 0f) return current
    return Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
}

private fun setWindowBrightness(activity: Activity?, value: Float) {
    val window = activity?.window ?: return
    val attributes = window.attributes
    attributes.screenBrightness = value.coerceIn(0.05f, 1f)
    window.attributes = attributes
}

internal val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
