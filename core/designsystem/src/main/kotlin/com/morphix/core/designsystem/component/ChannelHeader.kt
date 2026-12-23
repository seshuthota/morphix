package com.morphix.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.image.MorphixAsyncImage
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.ChannelSummary

/** Presentation options for [ChannelHeader]. */
@Immutable
data class ChannelHeaderProps(
    val showBanner: Boolean = true,
    val bannerAspectRatio: Float = 16f / 6f,
    val bannerMaxHeight: Dp = 180.dp,
    val showBackButton: Boolean = true,
    val showAvatar: Boolean = true,
    val avatarSize: Dp = 72.dp,
    val showSubscriberCount: Boolean = true,
    val showSubscribeButton: Boolean = true,
    val subscribedLabel: String = "Subscribed",
    val subscribeLabel: String = "Subscribe",
    val titleMaxLines: Int = 2,
)

/**
 * Top of a channel screen: banner, avatar, name, subscriber count and a subscribe toggle.
 *
 * [isSubscribed] is runtime state owned by the feature; everything visual is in [props].
 */
@Composable
fun ChannelHeader(
    props: ChannelHeaderProps,
    channel: ChannelSummary,
    isSubscribed: Boolean = false,
    onSubscribeClick: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** A small button before Subscribe; null hides it. */
    onAddToFolder: (() -> Unit)? = null,
) {
    val backAvailable = props.showBackButton && onBack != null
    Column(modifier = modifier.fillMaxWidth()) {
        if (props.showBanner) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(props.bannerAspectRatio)
                    .heightIn(max = props.bannerMaxHeight)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                MorphixAsyncImage(
                    url = channel.bannerUrl,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize(),
                )
                if (backAvailable) {
                    BackButton(
                        onBack = onBack,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    )
                }
            }
        } else if (backAvailable) {
            BackButton(onBack = onBack, modifier = Modifier.padding(8.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (props.showAvatar) {
                ChannelAvatar(
                    url = channel.avatarUrl,
                    name = channel.name,
                    size = props.avatarSize,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.titleLarge,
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
                            modifier = Modifier.padding(start = 4.dp).size(16.dp),
                        )
                    }
                }
                if (props.showSubscriberCount) {
                    val subscribers = Formatters.formatSubscribers(channel.subscriberCount)
                    if (subscribers != null) {
                        Text(
                            text = subscribers,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (onAddToFolder != null) {
                IconButton(onClick = onAddToFolder) {
                    Icon(Icons.Filled.Add, contentDescription = "Add to folder")
                }
            }
            if (props.showSubscribeButton) {
                PillButton(
                    label = if (isSubscribed) props.subscribedLabel else props.subscribeLabel,
                    onClick = onSubscribeClick,
                    modifier = Modifier.padding(start = 12.dp),
                    filled = !isSubscribed,
                )
            }
        }
        channel.description?.takeIf { it.isNotBlank() }?.let { description ->
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun BackButton(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    PrimaryIconButton(
        icon = Icons.AutoMirrored.Filled.ArrowBack,
        contentDescription = "Back",
        onClick = { onBack?.invoke() },
        modifier = modifier,
    )
}
