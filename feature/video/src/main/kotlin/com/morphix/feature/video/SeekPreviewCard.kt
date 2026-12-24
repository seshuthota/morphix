package com.morphix.feature.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.Chapter
import com.morphix.core.model.SeekPreviews

/** The picture at [positionMs] with its time and chapter, above the spot it stands for. */
@Composable
internal fun SeekPreviewCard(
    positionMs: Long,
    durationMs: Long,
    previews: SeekPreviews,
    chapters: List<Chapter>,
    large: Boolean,
    modifier: Modifier = Modifier
) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val width = if (large) 224.dp else 152.dp
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        // Follows the finger, and stops at the edges of the video.
        modifier = modifier
            .layout { measurable, constraints ->
                val card = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val margin = 12.dp.roundToPx()
                val last = (constraints.maxWidth - card.width - margin).coerceAtLeast(margin)
                val x = (constraints.maxWidth * fraction - card.width / 2f).toInt().coerceIn(margin, last)
                layout(constraints.maxWidth, card.height) { card.place(x, 0) }
            }
            .testTag("seek-preview")
    ) {
        PreviewFrame(
            frame = previews.frameAt(positionMs),
            previews = previews,
            modifier = Modifier
                .width(width)
                .aspectRatio(previews.aspectRatio)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black)
                .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
        )
        Text(
            text = listOfNotNull(Formatters.formatDurationMs(positionMs) ?: "0:00", chapterAt(chapters, positionMs)?.title)
                .joinToString(" · "),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 4.dp)
                .widthIn(max = width)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PreviewFrame(frame: SeekPreviews.Frame, previews: SeekPreviews, modifier: Modifier) {
    val context = LocalContext.current
    // Whole sheets, at their own size: the next picture is usually on the one already loaded.
    val request = remember(frame.sheetUrl) {
        ImageRequest.Builder(context).data(frame.sheetUrl).size(coil3.size.Size.ORIGINAL).crossfade(false).build()
    }
    val sheet = rememberAsyncImagePainter(request)
    Canvas(modifier) {
        val sheetSize = sheet.intrinsicSize
        if (!sheetSize.isSpecified) return@Canvas
        val scale = size.width / previews.frameWidth
        clipRect {
            translate(-frame.column * size.width, -frame.row * size.height) {
                with(sheet) { draw(Size(sheetSize.width * scale, sheetSize.height * scale)) }
            }
        }
    }
}
