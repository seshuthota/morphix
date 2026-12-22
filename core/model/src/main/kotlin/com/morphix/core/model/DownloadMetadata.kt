package com.morphix.core.model

import kotlinx.serialization.Serializable

/**
 * What a download needs after the process dies: the video's identity and metadata, and the exact
 * stream that was saved. The URL may expire; the cache key (video id + itag) is what still finds
 * the bytes.
 */
@Serializable
data class DownloadMetadata(
    val videoId: String,
    val title: String,
    val channelId: String? = null,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0L,
    /** The saved stream, kept so a cache hit can build a playable item without extracting again. */
    val url: String,
    val mimeType: String = "video/mp4",
    val width: Int = 0,
    val height: Int = 0,
    val itag: Int = -1,
    val qualityLabel: String = "",
    /** `muxed`, `video` or `audio`; split streams are saved as two requests and played together. */
    val role: String = "muxed",
    /** Chapters at save time, so a downloaded video still has them with no network. */
    val chapters: List<Chapter> = emptyList(),
) {
    /** The player's cache and the downloader agree on this key even when the URL is signed anew. */
    val cacheKey: String get() = "$videoId:$itag"

    /** Stable id for this request, so a split download's two halves never collide. */
    val requestId: String get() = "$videoId:$role:$itag"

    fun toVideoItem(): VideoItem = VideoItem(
        id = videoId,
        url = url,
        title = title,
        channelId = channelId,
        channelName = channelName,
        channelUrl = channelUrl,
        thumbnailUrl = thumbnailUrl,
        durationSec = if (durationMs > 0) durationMs / 1000 else null,
    )

    /** A stream description served from the download cache, merging a saved audio companion. */
    fun toStreamDetails(companions: List<DownloadMetadata> = listOf(this)): StreamDetails {
        val all = companions.ifEmpty { listOf(this) }
        val video = all.firstOrNull { it.role != "audio" } ?: this
        return StreamDetails(
            video = video.toVideoItem(),
            videoStreams = all.filter { it.role != "audio" }.map { it.toVideoStream() },
            audioStreams = all.filter { it.role == "audio" }.map { it.toAudioStream() },
            chapters = video.chapters.ifEmpty { chapters },
        )
    }

    private fun toVideoStream(): VideoStreamOption = VideoStreamOption(
        id = cacheKey,
        url = url,
        delivery = Delivery.Progressive,
        mimeType = mimeType,
        width = width,
        height = height,
        isVideoOnly = role == "video",
        itag = itag,
    )

    private fun toAudioStream(): AudioStreamOption = AudioStreamOption(
        id = cacheKey,
        url = url,
        delivery = Delivery.Progressive,
        mimeType = mimeType,
        itag = itag,
    )
}
