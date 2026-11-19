package com.morphix.feature.video

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.model.PlaybackInfo
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * The YouTube-style mini player: the playing video itself in a small floating window, with
 * play/pause and close on top of it. Tap opens the video screen, a sideways swipe closes it.
 * Audio-only playback shows the thumbnail instead of the video.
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
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var widthPx by remember { mutableIntStateOf(0) }
    val currentOnClose by rememberUpdatedState(onClose)
    val shape = RoundedCornerShape(12.dp)
    val progress = if (info.durationMs > 0L) {
        (info.positionMs.toFloat() / info.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            .onSizeChanged { widthPx = it.width }
            .graphicsLayer {
                translationX = offsetX.value
                alpha = if (widthPx > 0) 1f - (abs(offsetX.value) / widthPx).coerceIn(0f, 0.8f) else 1f
            }
            .pointerInput(widthPx) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch { offsetX.snapTo(offsetX.value + dragAmount) }
                    },
                    onDragEnd = {
                        scope.launch {
                            val travelled = offsetX.value
                            if (widthPx > 0 && abs(travelled) >= widthPx * 0.35f) {
                                val exit = if (travelled < 0f) -widthPx * 1.5f else widthPx * 1.5f
                                offsetX.animateTo(exit, tween(durationMillis = 160))
                                currentOnClose()
                                offsetX.snapTo(0f)
                            } else {
                                offsetX.animateTo(0f, spring())
                            }
                        }
                    },
                    onDragCancel = { scope.launch { offsetX.animateTo(0f, spring()) } },
                )
            }
            .shadow(8.dp, shape)
            .clip(shape)
            .background(Color.Black)
            .clickable(onClick = onExpand),
    ) {
        if (info.videoWidth > 0) {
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
                    imageVector = if (info.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (info.isPlaying) "Pause" else "Play",
                    tint = Color.White,
                )
            }
        }
        IconButton(onClick = onClose, modifier = buttonModifier.align(Alignment.TopEnd)) {
            Icon(Icons.Filled.Close, contentDescription = "Close mini player", tint = Color.White)
        }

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

/** The video alone, filling the window: what picture-in-picture shows outside the video screen. */
@Composable
fun PictureInPictureVideo(player: Player?, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black)) {
        VideoSurface(player = player, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun VideoSurface(player: Player?, modifier: Modifier = Modifier) {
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
