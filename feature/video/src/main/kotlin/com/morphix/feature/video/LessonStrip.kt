package com.morphix.feature.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.data.local.LessonPath

/**
 * Where this video sits in its course and what comes next; a tap lists every lesson. Under it the
 * user says how the lesson went: known already ([onDone]) or not understood ([onNotUnderstood]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LessonStrip(
    path: LessonPath,
    videoId: String,
    onOpen: (videoId: String) -> Unit,
    modifier: Modifier = Modifier,
    onDone: ((Boolean) -> Unit)? = null,
    onNotUnderstood: (() -> Unit)? = null,
) {
    var listOpen by rememberSaveable(videoId) { mutableStateOf(false) }
    val at = path.indexOf(videoId)
    val next = path.after(videoId)
    val done = path.lessons.getOrNull(at)?.done == true
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable(onClickLabel = "Show all lessons") { listOpen = true }
                    .padding(start = 12.dp, top = 6.dp, bottom = 6.dp)
                    .testTag("lesson-strip"),
            ) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(
                        "${path.title} · Lesson ${at + 1} of ${path.lessons.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        next?.let { "Next: ${it.title}" } ?: "This is the last lesson",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (next != null) {
                    IconButton(onClick = { onOpen(next.videoId) }, modifier = Modifier.testTag("lesson-next")) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Next lesson")
                    }
                }
            }
            if (onDone != null || onNotUnderstood != null) {
                Row(Modifier.padding(bottom = 4.dp)) {
                    onDone?.let {
                        TextButton(onClick = { it(!done) }, modifier = Modifier.testTag("lesson-known")) {
                            Text(if (done) "Mark as not done" else "I know this")
                        }
                    }
                    onNotUnderstood?.let {
                        TextButton(onClick = it, modifier = Modifier.testTag("lesson-not-understood")) { Text("I didn't get it") }
                    }
                }
            }
        }
    }
    if (listOpen) {
        ModalBottomSheet(
            onDismissRequest = { listOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            LessonList(
                path,
                videoId,
                onOpen = { id ->
                    listOpen = false
                    if (id != videoId) onOpen(id)
                },
                modifier = Modifier.fillMaxHeight(0.72f),
            )
        }
    }
}

/** Every lesson under its topic, opened at the one playing. */
@Composable
fun LessonList(path: LessonPath, videoId: String, onOpen: (videoId: String) -> Unit, modifier: Modifier = Modifier) {
    // Topics in the order their first lesson comes, as on the path's own screen.
    val topics = remember(path) { path.lessons.groupBy { it.topic }.toList() }
    val here = remember(path, videoId) {
        var row = 0
        topics.forEach { (topic, lessons) ->
            if (topic != null) row++
            val inside = lessons.indexOfFirst { it.videoId == videoId }
            // One row above, so the topic's heading or the lesson before is in sight.
            if (inside >= 0) return@remember (row + inside - 1).coerceAtLeast(0)
            row += lessons.size
        }
        0
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = here)
    Column(modifier.fillMaxWidth()) {
        Text(path.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        Text(
            "${path.lessons.count { it.done }} of ${path.lessons.size} done",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.testTag("lesson-list")) {
            topics.forEachIndexed { number, (topic, lessons) ->
                if (topic != null) {
                    item(key = "topic:$topic") {
                        Text(
                            "${number + 1}. $topic",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                }
                lessons.forEach { lesson ->
                    item(key = lesson.videoId) { LessonRow(lesson, playing = lesson.videoId == videoId) { onOpen(lesson.videoId) } }
                }
            }
        }
    }
}

@Composable
private fun LessonRow(lesson: LessonPath.Lesson, playing: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("lesson:${lesson.videoId}"),
    ) {
        val (icon, says) = when {
            playing -> Icons.Filled.PlayArrow to "This lesson"
            lesson.done -> Icons.Filled.CheckCircle to "Done"
            else -> Icons.Outlined.RadioButtonUnchecked to "Not done"
        }
        Icon(
            icon,
            contentDescription = says,
            tint = if (playing || lesson.done) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            lesson.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        lesson.durationSec?.let {
            Text(formatTimestamp(it.toInt()), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}
