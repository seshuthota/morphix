package com.morphix.core.designsystem.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.component.ChannelHeader
import com.morphix.core.designsystem.component.ChannelHeaderProps
import com.morphix.core.designsystem.component.ChannelRow
import com.morphix.core.designsystem.component.ChannelRowProps
import com.morphix.core.designsystem.component.CommentRow
import com.morphix.core.designsystem.component.CommentRowProps
import com.morphix.core.designsystem.component.MiniPlayerBar
import com.morphix.core.designsystem.component.MiniPlayerProps

@Preview(name = "ChannelRow", widthDp = 360, heightDp = 100, showBackground = true)
@Composable
private fun ChannelRowPreview() {
    PreviewSurface {
        ChannelRow(
            props = ChannelRowProps(showSubscribeButton = true, titleMaxLines = 1),
            channel = PreviewSamples.channel,
            onClick = {},
            onSubscribeClick = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "ChannelHeader", widthDp = 400, heightDp = 320, showBackground = true)
@Composable
private fun ChannelHeaderPreview() {
    PreviewSurface {
        ChannelHeader(
            props = ChannelHeaderProps(),
            channel = PreviewSamples.channel,
            isSubscribed = true,
            onSubscribeClick = {},
            onBack = {},
        )
    }
}

@Preview(name = "CommentRow · collapsed", widthDp = 360, heightDp = 220, showBackground = true)
@Composable
private fun CommentRowCollapsedPreview() {
    PreviewSurface {
        Column(modifier = Modifier.padding(16.dp)) {
            CommentRow(
                props = CommentRowProps(expanded = false, textMaxLines = 3),
                comment = PreviewSamples.comment,
                onAuthorClick = {},
                onTimestampClick = {},
                onRepliesClick = {},
                onToggleExpanded = {},
            )
        }
    }
}

@Preview(name = "CommentRow · expanded", widthDp = 360, heightDp = 300, showBackground = true)
@Composable
private fun CommentRowExpandedPreview() {
    PreviewSurface {
        Column(modifier = Modifier.padding(16.dp)) {
            CommentRow(
                props = CommentRowProps(expanded = true),
                comment = PreviewSamples.comment,
                onAuthorClick = {},
                onTimestampClick = {},
                onRepliesClick = {},
                onToggleExpanded = {},
            )
        }
    }
}

@Preview(name = "MiniPlayerBar", widthDp = 360, heightDp = 100, showBackground = true)
@Composable
private fun MiniPlayerBarPreview() {
    PreviewSurface {
        Column(modifier = Modifier.padding(top = 16.dp)) {
            MiniPlayerBar(
                props = MiniPlayerProps(),
                info = PreviewSamples.playback,
                onExpand = {},
                onPlayPause = {},
                onDismiss = {},
            )
        }
    }
}
