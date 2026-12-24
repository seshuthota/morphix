package com.morphix.data.youtube

import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.CaptionTrack
import com.morphix.core.model.Chapter
import com.morphix.core.model.Delivery
import com.morphix.core.model.SeekPreviews
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.StreamKind
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoStreamOption
import com.morphix.core.model.resolveChapters
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubePostLiveStreamDvrDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Frameset
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamSegment
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * YouTube "progressive" URLs are range-served DASH segments without a manifest, and OTF URLs
 * carry only a base URL. NewPipe's player wraps both in a generated DASH manifest so seeking and
 * buffering work; we do the same, here, so no extractor type reaches the media module.
 */
private fun manifestFor(stream: Stream, info: StreamInfo): String? {
    val itag = stream.itagItem ?: return null
    return try {
        when (stream.deliveryMethod) {
            DeliveryMethod.PROGRESSIVE_HTTP -> {
                val needsManifest = (stream is VideoStream && stream.isVideoOnly) || stream is AudioStream
                if (needsManifest) {
                    YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(
                        stream.content,
                        itag,
                        info.duration,
                    )
                } else {
                    null
                }
            }

            DeliveryMethod.DASH -> {
                if (stream.isUrl) {
                    null
                } else if (info.streamType == StreamType.POST_LIVE_STREAM) {
                    YoutubePostLiveStreamDvrDashManifestCreator.fromPostLiveStreamDvrStreamingUrl(
                        stream.content,
                        itag,
                        itag.targetDurationSec,
                        info.duration,
                    )
                } else {
                    YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(
                        stream.content,
                        itag,
                        info.duration,
                    )
                }
            }

            else -> null
        }
    } catch (_: Exception) {
        // A failed manifest just means ExoPlayer falls back to the plain URL below.
        null
    }
}

private fun Stream.delivery(): Delivery? = when (deliveryMethod) {
    DeliveryMethod.PROGRESSIVE_HTTP -> Delivery.Progressive
    DeliveryMethod.DASH -> Delivery.Dash
    DeliveryMethod.HLS -> Delivery.Hls
    else -> null
}

private fun Stream.mimeType(fallback: String): String =
    format?.mimeType ?: itagItem?.mediaFormat?.mimeType ?: fallback

internal fun VideoStream.toOption(info: StreamInfo): VideoStreamOption? {
    val delivery = delivery() ?: return null
    return VideoStreamOption(
        id = id,
        url = content,
        delivery = delivery,
        mimeType = mimeType("video/mp4"),
        codec = itagItem?.codec ?: codec,
        width = width,
        height = height,
        fps = fps.takeIf { it > 0 },
        bitrate = bitrate.takeIf { it > 0 },
        isVideoOnly = isVideoOnly,
        manifestXml = manifestFor(this, info),
        itag = itag,
    )
}

internal fun AudioStream.toOption(info: StreamInfo): AudioStreamOption? {
    val delivery = delivery() ?: return null
    return AudioStreamOption(
        id = id,
        url = content,
        delivery = delivery,
        mimeType = mimeType("audio/mp4"),
        codec = itagItem?.codec ?: codec,
        averageBitrate = averageBitrate.takeIf { it > 0 },
        channelCount = itagItem?.audioChannels?.takeIf { it > 0 } ?: 2,
        sampleRate = itagItem?.sampleRate ?: 0,
        languageCode = audioLocale?.language,
        audioTrackId = audioTrackId,
        audioTrackName = audioTrackName,
        audioTrackKind = when (audioTrackType) {
            org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL -> com.morphix.core.model.AudioTrackKind.Original
            org.schabi.newpipe.extractor.stream.AudioTrackType.DUBBED -> com.morphix.core.model.AudioTrackKind.Dubbed
            org.schabi.newpipe.extractor.stream.AudioTrackType.DESCRIPTIVE -> com.morphix.core.model.AudioTrackKind.Descriptive
            org.schabi.newpipe.extractor.stream.AudioTrackType.SECONDARY -> com.morphix.core.model.AudioTrackKind.Secondary
            null -> null
        },
        isDrc = itagItem?.isDrc ?: false,
        manifestXml = manifestFor(this, info),
        itag = itag,
    )
}

internal fun SubtitlesStream.toCaption(): CaptionTrack? {
    if (!isUrl) return null
    return CaptionTrack(
        url = content,
        languageCode = languageTag,
        label = displayLanguageName ?: languageTag,
        mimeType = format?.mimeType ?: "text/vtt",
        isAutoGenerated = isAutoGenerated,
    )
}

/** YouTube's chapter marks, or the description's timestamps when YouTube has fewer than two. */
internal fun chaptersOf(segments: List<StreamSegment>?, description: String): List<Chapter> = resolveChapters(
    segments.orEmpty().map { segment ->
        Chapter(
            title = segment.title.orEmpty().trim(),
            startMs = segment.startTimeSeconds.toLong().coerceAtLeast(0) * 1_000L,
        )
    },
    description,
)

private const val SHORT_MAX_SEC = 180L

/** YouTube's own definition: a square or upright video of up to three minutes. A stream without a size says nothing. */
internal fun isShortForm(durationSec: Long, sizes: List<Pair<Int, Int>>): Boolean {
    val (width, height) = sizes.firstOrNull { (width, height) -> width > 0 && height > 0 } ?: return false
    return durationSec in 1..SHORT_MAX_SEC && height >= width
}

internal fun StreamInfo.toStreamDetails(): StreamDetails {
    val kind = when (streamType) {
        StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM -> StreamKind.Live
        StreamType.POST_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM -> StreamKind.PostLive
        else -> StreamKind.Video
    }
    val sizes = (videoOnlyStreams.orEmpty() + videoStreams.orEmpty()).map { it.width to it.height }
    val isShort = originalUrl.orEmpty().contains("/shorts/") || (kind == StreamKind.Video && isShortForm(duration, sizes))
    val video = VideoItem(
        id = id,
        url = YoutubeUrls.watchUrl(id),
        title = name.orEmpty().ifBlank { "(untitled)" },
        channelId = YoutubeUrls.channelIdFromUrl(uploaderUrl.orEmpty()),
        channelName = uploaderName?.takeIf { it.isNotBlank() },
        channelUrl = uploaderUrl?.takeIf { it.isNotBlank() },
        channelAvatarUrl = uploaderAvatars.bestUrl(160),
        thumbnailUrl = thumbnails.bestUrl(720),
        durationSec = duration.takeIf { it > 0 },
        uploadedAt = uploadDate?.instant?.toEpochMilli(),
        uploadDateText = textualUploadDate?.takeIf { it.isNotBlank() },
        viewCount = viewCount.takeIf { it >= 0 },
        isShort = isShort,
        isLive = kind == StreamKind.Live,
    )
    val descriptionText = description?.content.orEmpty().cleanDescription()
    return StreamDetails(
        video = video,
        description = descriptionText,
        likeCount = likeCount.takeIf { it >= 0 },
        subscriberCount = uploaderSubscriberCount.takeIf { it >= 0 },
        uploaderAvatarUrl = uploaderAvatars.bestUrl(160),
        streamKind = kind,
        hlsUrl = hlsUrl?.takeIf { it.isNotBlank() },
        dashMpdUrl = dashMpdUrl?.takeIf { it.isNotBlank() },
        videoStreams = videoStreams.orEmpty().mapNotNull { it.toOption(this) },
        videoOnlyStreams = videoOnlyStreams.orEmpty().mapNotNull { it.toOption(this) },
        audioStreams = audioStreams.orEmpty().mapNotNull { it.toOption(this) },
        captions = subtitles.orEmpty().mapNotNull { it.toCaption() },
        related = relatedItems.orEmpty().filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
            .mapNotNull { it.toVideoItem() },
        chapters = chaptersOf(streamSegments, descriptionText),
        startPositionMs = startPosition.coerceAtLeast(0) * 1000,
        category = category?.trim()?.takeIf { it.isNotEmpty() },
        tags = tags.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(MAX_TAGS),
        previews = if (kind == StreamKind.Live) null else SeekPreviews.pick(previewFrames.orEmpty().map { it.toPreviews() }),
    )
}

private fun Frameset.toPreviews() = SeekPreviews(
    sheetUrls = urls.orEmpty(),
    columns = framesPerPageX,
    rows = framesPerPageY,
    frameWidth = frameWidth,
    frameHeight = frameHeight,
    frameCount = totalCount,
    frameDurationMs = durationPerFrame.toLong(),
)

private const val MAX_TAGS = 30

internal fun String.cleanDescription(): String {
    val withBreaks = replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("</p\\s*>", RegexOption.IGNORE_CASE), "\n\n")
    val withoutTags = withBreaks.replace(Regex("<[^>]+>"), "")
    return withoutTags
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")
        .trim()
}
