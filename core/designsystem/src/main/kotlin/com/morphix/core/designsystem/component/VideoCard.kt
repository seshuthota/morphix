package com.morphix.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.CardSurfaceStyle
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.text.VideoUiText
import com.morphix.core.model.VideoItem

/**
 * Presentation options for [VideoCard].
 *
 * Every visual decision a screen (or, later, the config engine) may want to change lives here.
 * Nothing in the card body switches on a hidden flag.
 */
@Immutable
data class VideoCardProps(
    val style: CardStyle = CardStyle.Standard,
    val thumbnailRatio: Float = 16f / 9f,
    val showDuration: Boolean = true,
    val showViews: Boolean = true,
    val showUploadDate: Boolean = true,
    val showChannelName: Boolean = true,
    val showChannelAvatar: Boolean = true,
    val titleMaxLines: Int = 2,
    /** A short "Why this" line under the metadata, set by the For you source. */
    val reason: String? = null,
    val cornerRadius: Dp = 12.dp,
    val maxWidth: Dp? = null,
    /**
     * For [CardStyle.Feed] in a multi-column feed (a landscape or wide screen): the thumbnail is
     * rounded and the text lines up with its edge, as YouTube does there, instead of running edge
     * to edge.
     */
    val inset: Boolean = false
)

/** [Feed] is the full-bleed card: a square-cornered thumbnail edge to edge, text inset below. */
enum class CardStyle { Standard, Compact, Large, Grid, Feed }

internal val LocalCardProgress = compositionLocalOf<Float?> { null }

internal data class PartCard(val caption: String?, val badge: String?, val done: Boolean)

internal val LocalPartCard = compositionLocalOf<PartCard?> { null }

internal val CompactThumbnailWidth = 140.dp
private val LargeAvatarSize = 40.dp
private val StandardAvatarSize = 36.dp

/**
 * A single video item, laid out according to [VideoCardProps.style].
 *
 * The card is stateless: it renders [video] and reports taps. It never navigates and never reads
 * playback state. [menu] is an optional trailing slot (the overflow button) placed beside the
 * title, where it never covers the text or the thumbnail.
 */
@Composable
fun VideoCard(
    props: VideoCardProps,
    video: VideoItem,
    onClick: () -> Unit,
    onChannelClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Watched share in `[0, 1]`; drawn as a bar on the thumbnail when non-null and positive. */
    progress: Float? = null,
    menu: (@Composable () -> Unit)? = null,
    /** The video's title under a part title. Null on a whole video. */
    partCaption: String? = null,
    /** Time range drawn instead of the duration. Null on a whole video. */
    partBadge: String? = null,
    /** A tick on a part that is done. */
    partDone: Boolean = false,
) {
    val sized = props.maxWidth?.let { modifier.widthIn(max = it) } ?: modifier
    val shape = RoundedCornerShape(props.cornerRadius + SurfacePadding)
    // The theme's card surface: a tinted panel or an outline behind the whole card.
    val surfaced = when (LocalThemeTokens.current.cardSurface) {
        CardSurfaceStyle.Flat -> sized.clickable(onClick = onClick)

        CardSurfaceStyle.Tonal ->
            sized
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onClick)
                .padding(SurfacePadding)

        CardSurfaceStyle.Outlined ->
            sized
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(onClick = onClick)
                .padding(SurfacePadding)
    }
    val part = if (partCaption != null || partBadge != null || partDone) {
        PartCard(partCaption, partBadge, partDone)
    } else {
        null
    }
    CompositionLocalProvider(LocalCardProgress provides progress, LocalPartCard provides part) {
        when (props.style) {
            CardStyle.Standard -> StandardVideoCard(props, video, onChannelClick, surfaced, menu)

            CardStyle.Compact -> CompactVideoCard(props, video, onChannelClick, surfaced, menu)

            CardStyle.Large -> LargeVideoCard(props, video, onChannelClick, surfaced, menu)

            CardStyle.Grid -> GridVideoCard(props, video, onChannelClick, surfaced, menu)

            // Full-bleed: the theme's card surface would inset the thumbnail, so it does not apply.
            CardStyle.Feed -> FeedVideoCard(props, video, onChannelClick, sized.clickable(onClick = onClick), menu)
        }
    }
}

private val SurfacePadding = 8.dp

@Composable
private fun StandardVideoCard(
    props: VideoCardProps,
    video: VideoItem,
    onChannelClick: (() -> Unit)?,
    modifier: Modifier,
    menu: (@Composable () -> Unit)?
) {
    Column(modifier = modifier) {
        VideoThumbnail(
            video = video,
            props = props,
            modifier = Modifier.fillMaxWidth().aspectRatio(props.thumbnailRatio)
        )
        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            if (props.showChannelAvatar) {
                ChannelAvatar(
                    url = video.channelAvatarUrl,
                    name = video.channelName,
                    size = StandardAvatarSize,
                    modifier = Modifier.padding(end = 12.dp),
                    onClick = onChannelClick
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                VideoTitle(video.title, props.titleMaxLines, MaterialTheme.typography.titleSmall)
                if (props.showChannelName) {
                    ChannelNameText(video, onChannelClick, Modifier.padding(top = 2.dp))
                }
                MetadataText(props, video, Modifier.padding(top = 2.dp))
                ReasonText(props.reason)
            }
            menu?.invoke()
        }
    }
}

@Composable
private fun CompactVideoCard(
    props: VideoCardProps,
    video: VideoItem,
    onChannelClick: (() -> Unit)?,
    modifier: Modifier,
    menu: (@Composable () -> Unit)?
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top
    ) {
        VideoThumbnail(
            video = video,
            props = props,
            modifier = Modifier.width(CompactThumbnailWidth).aspectRatio(props.thumbnailRatio)
        )
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            VideoTitle(video.title, props.titleMaxLines, MaterialTheme.typography.titleSmall)
            if (props.showChannelName) {
                ChannelNameText(video, onChannelClick, Modifier.padding(top = 2.dp))
            }
            MetadataText(props, video, Modifier.padding(top = 2.dp))
            ReasonText(props.reason)
        }
        menu?.invoke()
    }
}

@Composable
private fun LargeVideoCard(
    props: VideoCardProps,
    video: VideoItem,
    onChannelClick: (() -> Unit)?,
    modifier: Modifier,
    menu: (@Composable () -> Unit)?
) {
    Column(modifier = modifier) {
        VideoThumbnail(
            video = video,
            props = props,
            modifier = Modifier.fillMaxWidth().aspectRatio(props.thumbnailRatio)
        )
        Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                VideoTitle(
                    video.title,
                    props.titleMaxLines,
                    MaterialTheme.typography.titleMedium,
                    Modifier.weight(1f)
                )
                menu?.invoke()
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (props.showChannelAvatar) {
                    ChannelAvatar(
                        url = video.channelAvatarUrl,
                        name = video.channelName,
                        size = LargeAvatarSize,
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = onChannelClick
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    if (props.showChannelName) {
                        ChannelNameText(video, onChannelClick)
                    }
                    MetadataText(props, video, Modifier.padding(top = 2.dp))
                    ReasonText(props.reason)
                }
            }
        }
    }
}

@Composable
private fun FeedVideoCard(
    props: VideoCardProps,
    video: VideoItem,
    onChannelClick: (() -> Unit)?,
    modifier: Modifier,
    menu: (@Composable () -> Unit)?
) {
    Column(modifier = modifier) {
        VideoThumbnail(
            video = video,
            props = props,
            modifier = Modifier.fillMaxWidth().aspectRatio(props.thumbnailRatio)
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = if (props.inset) 0.dp else 12.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (props.showChannelAvatar) {
                FeedAvatar(video, onChannelClick, Modifier.padding(end = 12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                VideoTitle(video.title, props.titleMaxLines, FeedTitleStyle())
                // One grey line, as in the YouTube feed: "Channel  ▷ 1.1K  17h ago".
                val line = listOfNotNull(
                    video.channelName?.takeIf { props.showChannelName },
                    VideoUiText.feedSubtitle(video, props.showViews, props.showUploadDate)
                ).joinToString("  ")
                if (line.isNotEmpty()) {
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                ReasonText(props.reason, Modifier.padding(top = 2.dp))
            }
            menu?.invoke() ?: androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun FeedTitleStyle(): TextStyle = MaterialTheme.typography.titleSmall.let {
    it.copy(fontSize = it.fontSize * 1.07f, lineHeight = it.lineHeight * 1.07f)
}

@Composable
private fun GridVideoCard(
    props: VideoCardProps,
    video: VideoItem,
    onChannelClick: (() -> Unit)?,
    modifier: Modifier,
    menu: (@Composable () -> Unit)?
) {
    Column(modifier = modifier) {
        VideoThumbnail(
            video = video,
            props = props,
            modifier = Modifier.fillMaxWidth().aspectRatio(props.thumbnailRatio)
        )
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                VideoTitle(video.title, props.titleMaxLines, MaterialTheme.typography.titleSmall)
                if (props.showChannelName) {
                    ChannelNameText(video, onChannelClick, Modifier.padding(top = 2.dp))
                }
                MetadataText(props, video, Modifier.padding(top = 2.dp))
                ReasonText(props.reason)
            }
            menu?.invoke()
        }
    }
}

@Composable
private fun ReasonText(reason: String?, modifier: Modifier = Modifier) {
    if (reason.isNullOrBlank()) return
    Text(
        text = reason,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun VideoTitle(title: String, maxLines: Int, style: TextStyle, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = title,
            style = style,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        LocalPartCard.current?.caption?.takeIf { it.isNotBlank() }?.let { caption ->
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun ChannelNameText(video: VideoItem, onChannelClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val name = video.channelName ?: return
    val clickModifier = if (onChannelClick != null) modifier.clickable(onClick = onChannelClick) else modifier
    Text(
        text = name,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = clickModifier
    )
}

@Composable
private fun MetadataText(props: VideoCardProps, video: VideoItem, modifier: Modifier = Modifier) {
    val subtitle = VideoUiText.subtitle(video, props.showViews, props.showUploadDate) ?: return
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/**
 * The feed card's channel avatar. A live stream gets the YouTube treatment: an accent ring and a
 * small "LIVE" label over the bottom of the ring.
 */
@Composable
private fun FeedAvatar(video: VideoItem, onChannelClick: (() -> Unit)?, modifier: Modifier) {
    if (!video.isLive) {
        ChannelAvatar(
            url = video.channelAvatarUrl,
            name = video.channelName,
            size = StandardAvatarSize,
            modifier = modifier,
            onClick = onChannelClick
        )
        return
    }
    val accent = com.morphix.core.designsystem.LocalThemeTokens.current.accent
    androidx.compose.foundation.layout.Box(modifier = modifier, contentAlignment = Alignment.BottomCenter) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .padding(bottom = 6.dp)
                .border(2.dp, accent, androidx.compose.foundation.shape.CircleShape)
                .padding(3.dp)
        ) {
            ChannelAvatar(
                url = video.channelAvatarUrl,
                name = video.channelName,
                size = StandardAvatarSize - 6.dp,
                onClick = onChannelClick
            )
        }
        Text(
            text = "LIVE",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(accent)
                .padding(horizontal = 4.dp)
        )
    }
}
