package com.morphix.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.model.PlaybackInfo
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Presentation options for [MiniPlayerBar]. */
@Immutable
data class MiniPlayerProps(
    val showThumbnail: Boolean = true,
    val showChannelName: Boolean = true,
    val showClose: Boolean = true,
    val height: Dp = 56.dp,
    val showProgress: Boolean = true,
    val dismissBySwipe: Boolean = true,
    val thumbnailWidth: Dp = 88.dp,
    val swipeDismissFraction: Float = 0.35f,
)

/**
 * Persistent bar that lights up while a video keeps playing outside the video screen.
 *
 * It renders [info] only: playback lives in the media session, so this composable never touches a
 * player. Tap expands, the buttons report play/pause and close, and a horizontal swipe past
 * [MiniPlayerProps.swipeDismissFraction] of the width dismisses it.
 */
@Composable
fun MiniPlayerBar(
    props: MiniPlayerProps,
    info: PlaybackInfo,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!info.hasVideo) return

    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var widthPx by remember { mutableIntStateOf(0) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val dismissThreshold = widthPx * props.swipeDismissFraction
    val progress = if (info.durationMs > 0L) {
        (info.positionMs.toFloat() / info.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .graphicsLayer { translationX = offsetX.value }
            .pointerInput(props.dismissBySwipe, props.swipeDismissFraction, widthPx) {
                if (!props.dismissBySwipe) return@pointerInput
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            val limit = widthPx.toFloat()
                            offsetX.snapTo((offsetX.value + dragAmount).coerceIn(-limit, limit))
                        }
                    },
                    onDragEnd = {
                        val travelled = offsetX.value
                        scope.launch {
                            if (dismissThreshold > 0f && abs(travelled) >= dismissThreshold) {
                                val exit = if (travelled < 0f) -widthPx.toFloat() else widthPx.toFloat()
                                offsetX.animateTo(exit, tween(durationMillis = 160))
                                currentOnDismiss()
                                offsetX.snapTo(0f)
                            } else {
                                offsetX.animateTo(0f, spring())
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { offsetX.animateTo(0f, spring()) }
                    },
                )
            }
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onExpand),
    ) {
        if (props.showProgress) {
            ProgressTrack(progress = progress)
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(props.height).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (props.showThumbnail) {
                val thumbnailSizePx = with(LocalDensity.current) { props.thumbnailWidth.roundToPx() }
                MorphixAsyncImage(
                    url = info.thumbnailUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .width(props.thumbnailWidth)
                        .fillMaxHeight()
                        .padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(6.dp)),
                    targetSizePx = thumbnailSizePx,
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = info.title.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val channelName = info.channelName
                if (props.showChannelName && !channelName.isNullOrBlank()) {
                    Text(
                        text = channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (info.isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(horizontal = 12.dp).size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                IconButton(onClick = onPlayPause) {
                    if (info.isPlaying) {
                        PauseGlyph()
                    } else {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Play",
                        )
                    }
                }
            }
            if (props.showClose) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close mini player",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgressTrack(progress: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(com.morphix.core.designsystem.LocalThemeTokens.current.accent),
            )
        }
    }
}

/**
 * Two bars standing in for the "pause" glyph, which the trimmed icon set used by this module does
 * not ship. The accessible label lives here so the surrounding [IconButton] stays silent.
 */
@Composable
private fun PauseGlyph(
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) {
    Row(
        modifier = modifier.size(20.dp).semantics { contentDescription = "Pause" },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PauseBar(color)
        Box(modifier = Modifier.width(4.dp))
        PauseBar(color)
    }
}

@Composable
private fun PauseBar(color: Color) {
    Box(
        modifier = Modifier
            .width(5.dp)
            .height(14.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(color),
    )
}
