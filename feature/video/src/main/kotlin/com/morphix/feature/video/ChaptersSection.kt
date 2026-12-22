package com.morphix.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.model.Chapter

/**
 * The video's chapters, in order. The one playback is in is marked. Tapping a row seeks there.
 * Hidden when the video has fewer than two chapters. A done chapter shows a tick.
 */
@Composable
fun ChaptersSection(
    chapters: List<Chapter>,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    doneStarts: Set<Long> = emptySet(),
    onSaveChapter: ((Chapter) -> Unit)? = null,
    onSaveAll: (() -> Unit)? = null,
) {
    if (chapters.size < 2) return
    val current = chapterAt(chapters, positionMs)
    Column(modifier = modifier.fillMaxWidth().testTag("chapters-section")) {
        SectionHeader(
            title = "Chapters",
            actionLabel = if (onSaveAll != null) "Save all chapters" else null,
            onAction = onSaveAll,
        )
        chapters.forEach { chapter ->
            val active = chapter.startMs == current?.startMs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSeekTo(chapter.startMs) }
                    .background(
                        if (active) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    )
                    .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                    .testTag(if (active) "chapter-current" else "chapter-${chapter.startMs}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatTimestamp((chapter.startMs / 1_000L).toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.width(72.dp),
                )
                Text(
                    text = chapter.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                )
                if (chapter.startMs in doneStarts) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = "Done",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp).testTag("chapter-done-${chapter.startMs}"),
                    )
                }
                if (onSaveChapter != null) {
                    ChapterSaveMenu(onSave = { onSaveChapter(chapter) })
                }
            }
        }
    }
}

@Composable
private fun ChapterSaveMenu(onSave: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
        Icon(Icons.Filled.MoreVert, contentDescription = "Chapter actions")
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Save to collection") },
                onClick = {
                    open = false
                    onSave()
                },
            )
        }
    }
}
