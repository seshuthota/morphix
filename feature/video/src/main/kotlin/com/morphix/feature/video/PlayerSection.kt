package com.morphix.feature.video

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.PlaybackInfo
import kotlinx.coroutines.delay
import android.content.res.Configuration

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
    player: Player?,
    modifier: Modifier = Modifier,
    doubleTapSeekSec: Int = 10,
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var scrubPosition by remember { mutableStateOf<Long?>(null) }
    var seekHint by remember { mutableStateOf<String?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    var qualityMenu by remember { mutableStateOf(false) }
    val duration = playback.durationMs
    val position = scrubPosition ?: playback.positionMs
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val inlineModifier = if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        Modifier
            .fillMaxWidth()
            .height(with(density) { (containerHeightPx * 0.62f).toDp() })
    } else {
        Modifier.aspectRatio(16f / 9f)
    }

    LaunchedEffect(playback.isPlaying, controlsVisible) {
        if (controlsVisible && playback.isPlaying) {
            delay(3_000)
            controlsVisible = false
        }
    }
    LaunchedEffect(seekHint) {
        if (seekHint != null) {
            delay(600)
            seekHint = null
        }
    }

    Box(
        modifier = modifier
            .then(if (fullscreen) Modifier.fillMaxSize() else inlineModifier)
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setKeepContentOnPlayerReset(true)
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            update = { view -> view.player = player },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(doubleTapSeekSec) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            val seekBy = if (offset.x < size.width / 2f) {
                                -doubleTapSeekSec * 1_000L
                            } else {
                                doubleTapSeekSec * 1_000L
                            }
                            onSeekBy(seekBy)
                            seekHint = if (seekBy > 0) "+$doubleTapSeekSec seconds" else "-$doubleTapSeekSec seconds"
                        },
                    )
                },
        )

        if (playback.isBuffering || (!playback.isReady && playback.errorMessage == null)) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(40.dp),
                color = Color.White,
                strokeWidth = 3.dp,
            )
        }

        seekHint?.let { hint ->
            Text(
                text = hint,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        if (controlsVisible) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White,
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (playback.errorMessage == null) {
                        IconButton(
                            onClick = {
                                if (playback.isEnded) onSeekTo(0)
                                onTogglePlayPause()
                            },
                            modifier = Modifier
                                .size(64.dp)
                                .background(Color.Black.copy(alpha = 0.45f), MaterialTheme.shapes.large),
                        ) {
                            Icon(
                                imageVector = if (playback.isPlaying && !playback.isEnded) {
                                    Icons.Filled.Pause
                                } else {
                                    Icons.Filled.PlayArrow
                                },
                                contentDescription = if (playback.isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                    }
                }

                playback.errorMessage?.let { message ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.7f))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onRetry) { Text("Retry") }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)),
                            ),
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = Formatters.formatDurationMs(position) ?: "0:00",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Slider(
                            value = position.coerceIn(0, duration.coerceAtLeast(1)).toFloat(),
                            onValueChange = { scrubPosition = it.toLong() },
                            onValueChangeFinished = {
                                scrubPosition?.let(onSeekTo)
                                scrubPosition = null
                            },
                            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                            enabled = duration > 0,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        Text(
                            text = Formatters.formatDurationMs(duration) ?: "--:--",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }

                    LinearProgressIndicator(
                        progress = {
                            if (duration > 0) {
                                (playback.bufferedMs.toFloat() / duration).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                        },
                        color = Color.White.copy(alpha = 0.45f),
                        trackColor = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(onClick = { onSeekBy(-doubleTapSeekSec * 1_000L) }) {
                            Icon(Icons.Filled.Replay10, contentDescription = "Back $doubleTapSeekSec seconds", tint = Color.White)
                        }
                        IconButton(onClick = { onSeekBy(doubleTapSeekSec * 1_000L) }) {
                            Icon(Icons.Filled.Forward10, contentDescription = "Forward $doubleTapSeekSec seconds", tint = Color.White)
                        }
                        Box {
                            IconButton(onClick = { speedMenu = true }) {
                                Text(
                                    Formatters.formatSpeed(playback.speed),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                                SPEEDS.forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text(Formatters.formatSpeed(speed)) },
                                        onClick = {
                                            speedMenu = false
                                            onSetSpeed(speed)
                                        },
                                    )
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = { qualityMenu = true }) {
                                Text(
                                    playback.selectedQualityHeight?.let { "${it}p" } ?: "Auto",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            DropdownMenu(
                                expanded = qualityMenu,
                                onDismissRequest = { qualityMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Auto") },
                                    onClick = {
                                        qualityMenu = false
                                        onSetQuality(null)
                                    },
                                )
                                playback.availableQualityHeights.forEach { height ->
                                    DropdownMenuItem(
                                        text = { Text("${height}p") },
                                        onClick = {
                                            qualityMenu = false
                                            onSetQuality(height)
                                        },
                                    )
                                }
                            }
                        }
                        if (hasCaptions) {
                            IconButton(onClick = { onToggleCaptions(!playback.captionsEnabled) }) {
                                Icon(
                                    Icons.Filled.ClosedCaption,
                                    contentDescription = if (playback.captionsEnabled) {
                                        "Turn captions off"
                                    } else {
                                        "Turn captions on"
                                    },
                                    tint = if (playback.captionsEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    },
                                )
                            }
                        }
                        IconButton(onClick = onToggleFullscreen) {
                            Icon(
                                imageVector = if (fullscreen) {
                                    Icons.Filled.FullscreenExit
                                } else {
                                    Icons.Filled.Fullscreen
                                },
                                contentDescription = if (fullscreen) "Exit fullscreen" else "Fullscreen",
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
