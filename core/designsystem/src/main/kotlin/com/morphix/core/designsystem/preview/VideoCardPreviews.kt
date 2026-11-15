package com.morphix.core.designsystem.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps

private val previewModifier = Modifier.padding(16.dp)

@Preview(name = "VideoCard · Standard", widthDp = 360, heightDp = 320, showBackground = true)
@Composable
private fun VideoCardStandardPreview() {
    PreviewSurface {
        VideoCard(
            props = VideoCardProps(style = CardStyle.Standard),
            video = PreviewSamples.video,
            onClick = {},
            onChannelClick = {},
            modifier = previewModifier,
        )
    }
}

@Preview(name = "VideoCard · Compact", widthDp = 360, heightDp = 140, showBackground = true)
@Composable
private fun VideoCardCompactPreview() {
    PreviewSurface {
        VideoCard(
            props = VideoCardProps(style = CardStyle.Compact),
            video = PreviewSamples.video,
            onClick = {},
            onChannelClick = {},
            modifier = previewModifier,
        )
    }
}

@Preview(name = "VideoCard · Large", widthDp = 400, heightDp = 340, showBackground = true)
@Composable
private fun VideoCardLargePreview() {
    PreviewSurface {
        VideoCard(
            props = VideoCardProps(style = CardStyle.Large),
            video = PreviewSamples.video,
            onClick = {},
            onChannelClick = {},
            modifier = previewModifier,
        )
    }
}

@Preview(name = "VideoCard · Grid", widthDp = 190, heightDp = 260, showBackground = true)
@Composable
private fun VideoCardGridPreview() {
    PreviewSurface {
        VideoCard(
            props = VideoCardProps(style = CardStyle.Grid),
            video = PreviewSamples.video,
            onClick = {},
            onChannelClick = {},
            modifier = Modifier.padding(8.dp),
        )
    }
}

@Preview(name = "VideoCard · Title only", widthDp = 360, heightDp = 240, showBackground = true)
@Composable
private fun VideoCardMinimalPreview() {
    PreviewSurface {
        VideoCard(
            props = VideoCardProps(
                showDuration = false,
                showViews = false,
                showUploadDate = false,
                showChannelName = false,
                showChannelAvatar = false,
                titleMaxLines = 3,
            ),
            video = PreviewSamples.video,
            onClick = {},
            modifier = previewModifier,
        )
    }
}

@Preview(name = "VideoCard · Badges", widthDp = 360, heightDp = 260, showBackground = true)
@Composable
private fun VideoCardBadgesPreview() {
    PreviewSurface {
        Column(modifier = previewModifier) {
            VideoCard(
                props = VideoCardProps(style = CardStyle.Compact),
                video = PreviewSamples.shortVideo,
                onClick = {},
                modifier = Modifier.padding(bottom = 8.dp),
            )
            VideoCard(
                props = VideoCardProps(style = CardStyle.Compact, showDuration = false),
                video = PreviewSamples.liveVideo,
                onClick = {},
            )
        }
    }
}
