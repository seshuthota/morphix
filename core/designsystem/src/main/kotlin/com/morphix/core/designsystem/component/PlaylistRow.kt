package com.morphix.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.PlaylistSummary

/** One playlist in a list. The band over the picture tells it apart from a video at a glance. */
@Composable
fun PlaylistRow(
    playlist: PlaylistSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showChannelName: Boolean = true,
    menu: (@Composable () -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .width(CompactThumbnailWidth)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(LocalThemeTokens.current.cornerRadius))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            MorphixAsyncImage(url = playlist.thumbnailUrl, contentDescription = null, modifier = Modifier.matchParentSize())
            Column(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(48.dp).background(MediaScrim),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.List,
                    contentDescription = "Playlist",
                    tint = MediaScrimContent,
                    modifier = Modifier.size(22.dp),
                )
                Formatters.formatCount(playlist.videoCount)?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MediaScrimContent, maxLines = 1)
                }
            }
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val videos = playlist.videoCount?.let { "${Formatters.formatExactCount(it)} ${if (it == 1L) "video" else "videos"}" }
            listOfNotNull(playlist.channelName.takeIf { showChannelName }, videos).forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        menu?.invoke()
    }
}
