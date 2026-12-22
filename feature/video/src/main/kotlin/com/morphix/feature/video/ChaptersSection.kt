package com.morphix.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
 * Hidden when the video has fewer than two chapters. A tick for "done" comes with part progress.
 */
@Composable
fun ChaptersSection(
    chapters: List<Chapter>,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chapters.size < 2) return
    val current = chapterAt(chapters, positionMs)
    Column(modifier = modifier.fillMaxWidth().testTag("chapters-section")) {
        SectionHeader(title = "Chapters")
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
                    .padding(horizontal = 16.dp, vertical = 10.dp)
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
                )
            }
        }
    }
}
