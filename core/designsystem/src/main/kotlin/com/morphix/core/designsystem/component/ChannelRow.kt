package com.morphix.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.ChannelSummary

/** Presentation options for [ChannelRow]. */
@Immutable
data class ChannelRowProps(
    val showAvatar: Boolean = true,
    val avatarSize: Dp = 40.dp,
    val showSubscriberCount: Boolean = true,
    val showSubscribeButton: Boolean = false,
    val isSubscribed: Boolean = false,
    val subscribedLabel: String = "Subscribed",
    val subscribeLabel: String = "Subscribe",
    val titleMaxLines: Int = 1,
    /** A line under the name, for a list that is about something else than subscribers. */
    val caption: String? = null,
)

/**
 * One channel in a list: avatar, name, subscriber count and an optional subscribe toggle.
 *
 * Used by search results, the subscriptions list and the video screen's info section.
 */
@Composable
fun ChannelRow(
    props: ChannelRowProps,
    channel: ChannelSummary,
    onClick: (() -> Unit)? = null,
    onSubscribeClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(
        modifier = modifier.fillMaxWidth().then(clickModifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (props.showAvatar) {
            ChannelAvatar(
                url = channel.avatarUrl,
                name = channel.name,
                size = props.avatarSize,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = props.titleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (channel.isVerified) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Verified",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp).size(14.dp),
                    )
                }
            }
            val subscribers = if (props.showSubscriberCount) Formatters.formatSubscribers(channel.subscriberCount) else null
            listOfNotNull(props.caption, subscribers).forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (props.showSubscribeButton && onSubscribeClick != null) {
            PillButton(
                label = if (props.isSubscribed) props.subscribedLabel else props.subscribeLabel,
                onClick = onSubscribeClick,
                modifier = Modifier.padding(start = 12.dp),
                filled = !props.isSubscribed,
            )
        }
    }
}
