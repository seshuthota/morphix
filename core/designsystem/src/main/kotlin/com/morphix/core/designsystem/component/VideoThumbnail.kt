package com.morphix.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.text.VideoUiText
import com.morphix.core.model.VideoItem

/**
 * Thumbnail with its media badges.
 *
 * The caller sizes the box (aspect ratio or fixed width); this composable only clips, paints the
 * neutral placeholder and positions the duration / live / Shorts badges.
 */
@Composable
internal fun VideoThumbnail(
    video: VideoItem,
    props: VideoCardProps,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(if (props.style == CardStyle.Feed && !props.inset) 0.dp else props.cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        com.morphix.core.designsystem.image.MorphixAsyncImage(
            url = video.thumbnailUrl,
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
        )
        LocalCardProgress.current?.takeIf { it > 0f }?.let { progress ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(MediaScrim),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(3.dp)
                        .background(LocalThemeTokens.current.accent)
                        .testTag("video_progress"),
                )
            }
        }
        if (video.isShort) {
            MediaBadge(
                text = "Shorts",
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                containerColor = MediaScrim,
                contentColor = MediaScrimContent,
            )
        }
        val part = LocalPartCard.current
        if (part?.done == true) {
            MediaBadge(
                text = "Done",
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).testTag("part-done"),
                containerColor = MediaScrim,
                contentColor = MediaScrimContent,
            )
        }
        if (video.isLive) {
            MediaBadge(
                text = "LIVE",
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            )
        } else if (props.showDuration) {
            val duration = part?.badge ?: VideoUiText.durationLabel(video)
            duration?.let {
                MediaBadge(
                    text = it,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    containerColor = MediaScrim,
                    contentColor = MediaScrimContent,
                )
            }
        }
    }
}

/**
 * Text drawn on top of media. Photo and video overlays are the one place where theme colors
 * cannot work: the backdrop is the image, not the surface, so a fixed scrim/white pair is used.
 */
internal val MediaScrim = Color(0xCC000000)
internal val MediaScrimContent = Color.White

@Composable
private fun MediaBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(containerColor)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, lineHeight = 13.sp),
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
        )
    }
}
