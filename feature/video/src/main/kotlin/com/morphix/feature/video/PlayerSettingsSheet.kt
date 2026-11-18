package com.morphix.feature.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.CaptionTrack
import com.morphix.core.model.PlaybackInfo

private enum class SettingsPage { Main, Quality, Speed, Captions, Playback, Sleep }

/**
 * The player's settings, laid out like YouTube's: a list of rows with the current value on the
 * right, each opening its own list of choices with a tick on the current one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSettingsSheet(
    playback: PlaybackInfo,
    hasCaptions: Boolean,
    onDismiss: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetQuality: (Int?) -> Unit,
    onSelectCaption: (String?) -> Unit,
    onSetLooping: (Boolean) -> Unit,
    onSetAudioOnly: (Boolean) -> Unit = {},
    onToggleDownload: () -> Unit = {},
    sleep: com.morphix.media.SleepTimer.State = com.morphix.media.SleepTimer.State(),
    onStartSleep: (Int) -> Unit = {},
    onStartCloseAppSleep: (Int) -> Unit = {},
    onStartEndOfItemSleep: () -> Unit = {},
    onCancelSleep: () -> Unit = {}
) {
    var page by remember { mutableStateOf(SettingsPage.Main) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val captions = remember(playback.captionTracks) { sortedCaptions(playback.captionTracks) }
    val selectedCaption = captions.firstOrNull { it.url == playback.selectedCaptionUrl }
    val playbackValue = listOfNotNull(
        if (playback.isLooping) "Loop" else null,
        if (playback.audioOnly) "Audio only" else null,
        sleep.label?.let { "Sleep: $it" }
    ).joinToString(" · ").ifEmpty { "Defaults" }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp)
        ) {
            when (page) {
                SettingsPage.Main -> {
                    SettingsRow(
                        icon = Icons.Filled.Tune,
                        title = "Quality",
                        value = playback.selectedQualityHeight?.let { "${it}p" } ?: "Auto",
                        onClick = { page = SettingsPage.Quality }
                    )
                    SettingsRow(
                        icon = Icons.Filled.SlowMotionVideo,
                        title = "Playback speed",
                        value = if (playback.speed == 1f) "Normal" else Formatters.formatSpeed(playback.speed),
                        onClick = { page = SettingsPage.Speed }
                    )
                    if (hasCaptions && captions.isNotEmpty()) {
                        SettingsRow(
                            icon = Icons.Filled.ClosedCaption,
                            title = "Captions",
                            value = selectedCaption?.let(::captionLabel) ?: "Off",
                            onClick = { page = SettingsPage.Captions }
                        )
                    }
                    SettingsRow(
                        icon = Icons.Filled.Tune,
                        title = "Playback",
                        value = playbackValue,
                        onClick = { page = SettingsPage.Playback }
                    )
                    if (playback.canDownload || playback.isDownloaded) {
                        SettingsRow(
                            icon = if (playback.isDownloaded) Icons.Filled.Check else Icons.Filled.Add,
                            title = if (playback.isDownloaded) "Downloaded" else "Download",
                            value = if (playback.isDownloaded) {
                                "Saved for offline"
                            } else {
                                playback.selectedQualityHeight?.let { "${it}p" } ?: "Best"
                            },
                            onClick = onToggleDownload
                        )
                    }
                }

                SettingsPage.Playback -> {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                        IconButton(onClick = { page = SettingsPage.Main }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                        Text("Playback", style = MaterialTheme.typography.titleMedium)
                    }
                    ToggleRow(
                        icon = Icons.Filled.Repeat,
                        title = "Loop video",
                        checked = playback.isLooping,
                        onCheckedChange = onSetLooping
                    )
                    ToggleRow(
                        icon = Icons.Filled.Tune,
                        title = "Audio only",
                        checked = playback.audioOnly,
                        onCheckedChange = onSetAudioOnly
                    )
                    SettingsRow(
                        icon = Icons.Filled.Tune,
                        title = "Sleep timer",
                        value = sleep.label ?: "Off",
                        onClick = { page = SettingsPage.Sleep }
                    )
                }

                SettingsPage.Quality -> ChoicePage(
                    title = "Quality",
                    onBack = { page = SettingsPage.Main },
                    choices = listOf<Pair<String, Int?>>("Auto" to null) +
                        playback.availableQualityHeights.map { "${it}p" to it },
                    isSelected = { it == playback.selectedQualityHeight },
                    onChoose = {
                        onSetQuality(it)
                        onDismiss()
                    }
                )

                SettingsPage.Speed -> ChoicePage(
                    title = "Playback speed",
                    onBack = { page = SettingsPage.Main },
                    choices = SPEEDS.map { (if (it == 1f) "Normal" else Formatters.formatSpeed(it)) to it },
                    isSelected = { it == playback.speed },
                    onChoose = {
                        onSetSpeed(it)
                        onDismiss()
                    }
                )

                SettingsPage.Captions -> ChoicePage(
                    title = "Captions",
                    onBack = { page = SettingsPage.Main },
                    choices = listOf<Pair<String, String?>>("Turn off captions" to null) +
                        captions.map { captionLabel(it) to it.url },
                    isSelected = { it == playback.selectedCaptionUrl },
                    onChoose = {
                        onSelectCaption(it)
                        onDismiss()
                    }
                )

                SettingsPage.Sleep -> ChoicePage(
                    title = "Sleep timer",
                    onBack = { page = SettingsPage.Playback },
                    choices = listOf("Off" to 0, "End of this video" to -1) +
                        listOf(5, 10, 15, 30, 45, 60).map { "$it minutes" to it } +
                        listOf("Close app · 15 min" to -2, "Close app · 30 min" to -3, "Close app · 60 min" to -4),
                    isSelected = { minutes ->
                        when (minutes) {
                            0 -> !sleep.active
                            -1 -> sleep.mode == com.morphix.media.SleepTimer.Mode.EndOfItem
                            -2 -> sleep.mode == com.morphix.media.SleepTimer.Mode.CloseApp && sleep.minutes == 15
                            -3 -> sleep.mode == com.morphix.media.SleepTimer.Mode.CloseApp && sleep.minutes == 30
                            -4 -> sleep.mode == com.morphix.media.SleepTimer.Mode.CloseApp && sleep.minutes == 60
                            else -> sleep.mode == com.morphix.media.SleepTimer.Mode.Countdown && sleep.minutes == minutes
                        }
                    },
                    onChoose = { minutes ->
                        when (minutes) {
                            0 -> onCancelSleep()
                            -1 -> onStartEndOfItemSleep()
                            -2 -> onStartCloseAppSleep(15)
                            -3 -> onStartCloseAppSleep(30)
                            -4 -> onStartCloseAppSleep(60)
                            else -> onStartSleep(minutes)
                        }
                        onDismiss()
                    }
                )
            }
        }
    }
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp).weight(1f, fill = false)
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ToggleRow(icon: ImageVector, title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> ChoicePage(
    title: String,
    onBack: () -> Unit,
    choices: List<Pair<String, T>>,
    isSelected: (T) -> Boolean,
    onChoose: (T) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
        items(choices) { (label, value) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onChoose(value) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(24.dp)) {
                    if (isSelected(value)) Icon(Icons.Filled.Check, contentDescription = "Selected")
                }
                Spacer(Modifier.width(20.dp))
                Text(label, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Human-made tracks first, then auto-generated ones, each alphabetical; duplicates dropped. */
internal fun sortedCaptions(tracks: List<CaptionTrack>): List<CaptionTrack> =
    tracks.distinctBy { it.url }.sortedWith(compareBy<CaptionTrack> { it.isAutoGenerated }.thenBy { captionLabel(it) })

/** "German (auto-generated)": the language named in the phone's language, as YouTube does. */
internal fun captionLabel(track: CaptionTrack): String {
    val name = java.util.Locale.forLanguageTag(track.languageCode)
        .getDisplayName(java.util.Locale.getDefault())
        .takeIf { it.isNotBlank() && it != track.languageCode }
        ?.replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) }
        ?: track.label
    return if (track.isAutoGenerated) "$name (auto-generated)" else name
}
