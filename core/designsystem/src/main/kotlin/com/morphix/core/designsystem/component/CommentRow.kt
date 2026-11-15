package com.morphix.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.CommentItem

/**
 * Presentation options for [CommentRow].
 *
 * [expanded] is deliberately part of the props: the feature owns the expansion state (usually keyed
 * per comment id) and passes it back in, so the row itself stays stateless across recompositions
 * and list item recycling.
 */
@Immutable
data class CommentRowProps(
    val showAvatar: Boolean = true,
    val avatarSize: Dp = 32.dp,
    val textMaxLines: Int = 8,
    val expanded: Boolean = false,
    val showLikeCount: Boolean = true,
    val showReplies: Boolean = true,
    val showPinnedMarker: Boolean = true,
    val showTimestamp: Boolean = true,
    val expandLabel: String = "Read more",
    val collapseLabel: String = "Show less",
)

/**
 * One comment: avatar, author, age, body, like count, timestamp and reply entry points.
 */
@Composable
fun CommentRow(
    props: CommentRowProps,
    comment: CommentItem,
    onAuthorClick: (() -> Unit)? = null,
    onTimestampClick: ((Int) -> Unit)? = null,
    onRepliesClick: (() -> Unit)? = null,
    onToggleExpanded: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var overflowed by remember(comment.text, props.textMaxLines) { mutableStateOf(false) }
    val timestamp = if (props.showTimestamp) {
        comment.timestampSeconds?.let { Formatters.formatDuration(it.toLong()) }
    } else {
        null
    }

    Row(modifier = modifier.padding(vertical = 8.dp)) {
        if (props.showAvatar) {
            ChannelAvatar(
                url = comment.avatarUrl,
                name = comment.author,
                size = props.avatarSize,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val authorModifier = if (onAuthorClick != null) {
                    Modifier.clickable(onClick = onAuthorClick)
                } else {
                    Modifier
                }
                Text(
                    text = comment.author,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = authorModifier.weight(1f, fill = false),
                )
                if (comment.isHearted) {
                    Icon(
                        imageVector = Icons.Filled.Favorite,
                        contentDescription = "Hearted by creator",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 6.dp).size(12.dp),
                    )
                }
                if (comment.isPinned && props.showPinnedMarker) {
                    LabelPill(
                        text = "Pinned",
                        modifier = Modifier.padding(start = 6.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val publishedText = comment.publishedText
                if (publishedText != null) {
                    Text(
                        text = publishedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            Text(
                text = comment.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (props.expanded) Int.MAX_VALUE else props.textMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
                onTextLayout = { layout ->
                    val overflows = layout.hasVisualOverflow
                    if (overflows != overflowed) overflowed = overflows
                },
            )
            if (onToggleExpanded != null && (overflowed || props.expanded)) {
                Text(
                    text = if (props.expanded) props.collapseLabel else props.expandLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clickable(onClick = onToggleExpanded),
                )
            }
            Row(
                modifier = Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (props.showLikeCount) {
                    val likeCount = comment.likeCount
                    if (likeCount != null && likeCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.ThumbUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = Formatters.formatCount(likeCount.toLong()).orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
                val seconds = comment.timestampSeconds
                if (timestamp != null && onTimestampClick != null && seconds != null) {
                    Text(
                        text = timestamp,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onTimestampClick(seconds) },
                    )
                }
                if (props.showReplies && comment.replyCount > 0 && onRepliesClick != null) {
                    val repliesLabel = if (comment.replyCount == 1) {
                        "1 reply"
                    } else {
                        "${Formatters.formatCount(comment.replyCount.toLong())} replies"
                    }
                    Text(
                        text = repliesLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onRepliesClick),
                    )
                }
            }
        }
    }
}
