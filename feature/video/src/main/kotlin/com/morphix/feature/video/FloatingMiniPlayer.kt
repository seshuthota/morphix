package com.morphix.feature.video

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.model.PlaybackInfo
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Where the mini player rests, kept for the whole session: top or bottom, left or right, and
 * whether it is tucked into that side so only a small tab shows.
 */
object MiniPlayerPlacement {
    var atTop by mutableStateOf(false)
    var onLeft by mutableStateOf(false)
    var tucked by mutableStateOf(false)
}

/**
 * The YouTube-style mini player: the playing video itself in a small floating window, with
 * play/pause and close on top of it. Tap opens the video screen. Drag it anywhere: it settles at
 * the top or bottom, whichever is nearer; flung sideways past a third of its width it tucks into
 * that side, leaving only a small arrow tab, and a tap on the tab brings it back. Only the close
 * button stops playback. Audio-only playback shows the thumbnail instead of the video.
 *
 * [modifier] is the area it moves in (the content area above the system's bar).
 */
@Composable
fun FloatingMiniPlayer(
    player: Player?,
    info: PlaybackInfo,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!info.hasVideo) return
    val placement = MiniPlayerPlacement
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val areaWidth = constraints.maxWidth.toFloat()
        val areaHeight = constraints.maxHeight.toFloat()
        val statusTop = WindowInsets.statusBars.getTop(density).toFloat()
        val margin = with(density) { 12.dp.toPx() }
        val playerWidth = minOf(areaWidth * 0.5f, with(density) { 280.dp.toPx() })
        val playerHeight = playerWidth * 9f / 16f
        val tabWidth = with(density) { 28.dp.toPx() }

        fun restingSpot(atTop: Boolean, onLeft: Boolean) = Offset(
            if (onLeft) margin else areaWidth - margin - playerWidth,
            if (atTop) statusTop + margin else areaHeight - margin - playerHeight
        )
        fun tuckedSpot(atTop: Boolean, onLeft: Boolean) = restingSpot(atTop, onLeft).copy(
            x = if (onLeft) -playerWidth else areaWidth
        )

        val scope = rememberCoroutineScope()
        val spot = remember { Animatable(restingSpot(placement.atTop, placement.onLeft), Offset.VectorConverter) }
        // Opening the video and coming back always shows the player, not the tab.
        LaunchedEffect(Unit) { placement.tucked = false }
        LaunchedEffect(areaWidth, areaHeight, placement.atTop, placement.onLeft, placement.tucked) {
            val to = if (placement.tucked) {
                tuckedSpot(placement.atTop, placement.onLeft)
            } else {
                restingSpot(placement.atTop, placement.onLeft)
            }
            spot.animateTo(to, spring(stiffness = Spring.StiffnessMediumLow))
        }

        fun settle() {
            val now = spot.value
            val rest = restingSpot(placement.atTop, placement.onLeft)
            val dx = now.x - rest.x
            val sideways = abs(dx) > playerWidth * 0.35f && abs(dx) > abs(now.y - rest.y) * 0.6f
            scope.launch {
                if (sideways) {
                    placement.onLeft = dx < 0
                    placement.atTop = now.y + playerHeight / 2 < areaHeight / 2
                    placement.tucked = true
                    spot.animateTo(tuckedSpot(placement.atTop, placement.onLeft), tween(180))
                } else {
                    placement.atTop = now.y + playerHeight / 2 < areaHeight / 2
                    spot.animateTo(restingSpot(placement.atTop, placement.onLeft), spring(stiffness = Spring.StiffnessMediumLow))
                }
            }
        }

        if (!placement.tucked || spot.isRunning) {
            MiniPlayerWindow(
                player = player,
                info = info,
                onExpand = onExpand,
                onPlayPause = onPlayPause,
                onClose = onClose,
                modifier = Modifier
                    .offset { IntOffset(spot.value.x.roundToInt(), spot.value.y.roundToInt()) }
                    .size(with(density) { playerWidth.toDp() }, with(density) { playerHeight.toDp() })
                    .pointerInput(areaWidth, areaHeight) {
                        detectDragGestures(
                            onDrag = { change, amount ->
                                change.consume()
                                scope.launch { spot.snapTo(spot.value + amount) }
                            },
                            onDragEnd = { settle() },
                            onDragCancel = { settle() },
                        )
                    }
            )
        }
        if (placement.tucked && !spot.isRunning) {
            // Only a tab with an arrow pointing back in; a tap (or a pull inward) restores it.
            val tabShape = if (placement.onLeft) {
                RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
            } else {
                RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            if (placement.onLeft) 0 else (areaWidth - tabWidth).roundToInt(),
                            spot.value.y.roundToInt()
                        )
                    }
                    .size(with(density) { tabWidth.toDp() }, with(density) { playerHeight.toDp() })
                    .shadow(6.dp, tabShape)
                    .clip(tabShape)
                    .background(Color(0xFF1F1F1F))
                    .pointerInput(placement.onLeft) {
                        detectHorizontalDragGestures { change, amount ->
                            change.consume()
                            if ((placement.onLeft && amount > 8f) || (!placement.onLeft && amount < -8f)) placement.tucked = false
                        }
                    }
                    .clickable { placement.tucked = false }
            ) {
                Icon(
                    imageVector = if (placement.onLeft) {
                        Icons.AutoMirrored.Filled.KeyboardArrowRight
                    } else {
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft
                    },
                    contentDescription = "Show mini player",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerWindow(
    player: Player?,
    info: PlaybackInfo,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val progress = if (info.durationMs > 0L) {
        (info.positionMs.toFloat() / info.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Box(
        modifier = modifier
            .shadow(8.dp, shape)
            .clip(shape)
            .background(Color.Black)
            .clickable(onClick = onExpand),
    ) {
        // A finished video has no frame to draw on a new surface: its thumbnail, not a black box.
        if (info.videoWidth > 0 && !info.isEnded) {
            VideoSurface(player = player, modifier = Modifier.fillMaxSize())
        } else {
            MorphixAsyncImage(
                url = info.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }

        // A soft shade along the top keeps the bare white icons readable on bright frames.
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.45f)
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)
                    )
                )
        )

        val buttonModifier = Modifier.padding(2.dp).size(36.dp)
        if (info.isBuffering && !info.isPlaying) {
            Box(buttonModifier.align(Alignment.TopStart), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            }
        } else {
            IconButton(onClick = onPlayPause, modifier = buttonModifier.align(Alignment.TopStart)) {
                Icon(
                    imageVector = when {
                        info.isEnded -> Icons.Filled.Replay
                        info.isPlaying -> Icons.Filled.Pause
                        else -> Icons.Filled.PlayArrow
                    },
                    contentDescription = when {
                        info.isEnded -> "Replay"
                        info.isPlaying -> "Pause"
                        else -> "Play"
                    },
                    tint = Color.White,
                )
            }
        }
        IconButton(onClick = onClose, modifier = buttonModifier.align(Alignment.TopEnd)) {
            Icon(Icons.Filled.Close, contentDescription = "Close mini player", tint = Color.White)
        }

        // A live stream has no length to be part-way through.
        if (!info.isLive) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White.copy(alpha = 0.3f)),
            ) {
                if (progress > 0f) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .height(3.dp)
                            .background(LocalThemeTokens.current.accent),
                    )
                }
            }
        }
    }
}

/** The video alone, filling the window: what picture-in-picture shows outside the video screen. */
@Composable
fun PictureInPictureVideo(player: Player?, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black)) {
        VideoSurface(player = player, modifier = Modifier.fillMaxSize())
    }
}

@Composable
internal fun VideoSurface(player: Player?, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setKeepContentOnPlayerReset(true)
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        update = { view -> view.player = player },
        onRelease = { view -> view.player = null },
        modifier = modifier,
    )
}
