package com.morphix.data.youtube

import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaylistSummary
import com.morphix.core.model.StreamKind
import com.morphix.core.model.VideoItem
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

internal fun List<Image>.bestUrl(targetHeightPx: Int): String? {
    if (isEmpty()) return null
    val withHeight = filter { it.height > 0 }
    if (withHeight.isEmpty()) return firstOrNull()?.url
    return withHeight.minByOrNull { kotlin.math.abs(it.height - targetHeightPx) }?.url
}

internal fun StreamInfoItem.toVideoItem(forcedChannelName: String? = null): VideoItem? {
    val id = YoutubeUrls.videoId(url) ?: return null
    val short = runCatching { isShortFormContent }.getOrDefault(false) ||
        url.contains("/shorts/")
    val live = streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM
    return VideoItem(
        id = id,
        url = YoutubeUrls.watchUrl(id),
        title = name.orEmpty().ifBlank { "(untitled)" },
        channelId = YoutubeUrls.channelIdFromUrl(uploaderUrl.orEmpty()),
        channelName = forcedChannelName ?: uploaderName?.takeIf { it.isNotBlank() },
        channelUrl = uploaderUrl?.takeIf { it.isNotBlank() },
        channelAvatarUrl = uploaderAvatars.bestUrl(120),
        thumbnailUrl = thumbnails.bestUrl(480),
        durationSec = duration.takeIf { it > 0 },
        uploadedAt = uploadDate?.instant?.toEpochMilli(),
        uploadDateText = textualUploadDate?.takeIf { it.isNotBlank() },
        viewCount = viewCount.takeIf { it >= 0 },
        shortDescription = shortDescription?.takeIf { it.isNotBlank() },
        isShort = short,
        isLive = live,
    )
}

/** Null for a playlist Morphix cannot open, such as an endless mix made for one viewer. */
internal fun PlaylistInfoItem.toPlaylistSummary(): PlaylistSummary? {
    val id = (YoutubeUrls.parse(url ?: return null) as? ParsedLink.Playlist)?.id ?: return null
    return PlaylistSummary(
        id = id,
        url = YoutubeUrls.playlistUrl(id),
        title = name?.takeIf { it.isNotBlank() } ?: return null,
        thumbnailUrl = thumbnails.bestUrl(480),
        channelName = uploaderName?.takeIf { it.isNotBlank() },
        channelUrl = uploaderUrl?.removeSuffix("/playlists")?.takeIf { it.isNotBlank() },
        videoCount = streamCount.takeIf { it >= 0 },
    )
}

internal fun ChannelInfoItem.toChannelSummary(): ChannelSummary? {
    val channelUrl = url ?: return null
    val normalized = if (channelUrl.startsWith("http")) {
        channelUrl
    } else {
        "https://www.youtube.com/$channelUrl"
    }
    return ChannelSummary(
        id = YoutubeUrls.channelIdFromUrl(normalized) ?: normalized,
        url = normalized,
        name = name.orEmpty().ifBlank { "(unnamed channel)" },
        avatarUrl = thumbnails.bestUrl(160),
        subscriberCount = subscriberCount.takeIf { it >= 0 },
        description = description?.takeIf { it.isNotBlank() },
        isVerified = isVerified,
    )
}
