package com.morphix.media

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.morphix.core.model.CaptionTrack
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.StreamDetails
import java.util.Locale

/**
 * Serializes a resolved playback request into a MediaItem. The Bundle survives the
 * MediaController -> MediaSessionService hop; the service's StreamMediaSourceFactory reads it back.
 */
@UnstableApi
object MediaItemFactory {
    internal const val KEY_VIDEO_URL = "morphix.video.url"
    internal const val KEY_VIDEO_MANIFEST = "morphix.video.manifest"
    internal const val KEY_VIDEO_DELIVERY = "morphix.video.delivery"
    internal const val KEY_VIDEO_MIME = "morphix.video.mime"
    internal const val KEY_VIDEO_CACHE_KEY = "morphix.video.cacheKey"
    internal const val KEY_AUDIO_URL = "morphix.audio.url"
    internal const val KEY_AUDIO_MANIFEST = "morphix.audio.manifest"
    internal const val KEY_AUDIO_DELIVERY = "morphix.audio.delivery"
    internal const val KEY_AUDIO_MIME = "morphix.audio.mime"
    internal const val KEY_AUDIO_CACHE_KEY = "morphix.audio.cacheKey"
    internal const val KEY_LIVE = "morphix.live"
    internal const val KEY_SHORT = "morphix.short"
    internal const val KEY_HLS_URL = "morphix.live.hls"
    internal const val KEY_DASH_URL = "morphix.live.dash"
    internal const val KEY_CAPTION_URL = "morphix.caption.url"
    internal const val KEY_CAPTION_MIME = "morphix.caption.mime"
    internal const val KEY_CAPTION_LANG = "morphix.caption.lang"
    internal const val KEY_CAPTION_LABEL = "morphix.caption.label"
    internal const val KEY_QUALITY_HEIGHTS = "morphix.quality.heights"
    internal const val KEY_HAS_CAPTIONS = "morphix.has.captions"

    fun create(
        details: StreamDetails,
        selection: StreamSelection,
        captionsEnabled: Boolean,
        preferredCaption: CaptionChoice? = null
    ): MediaItem {
        val caption = if (captionsEnabled) pickCaption(details.captions, preferredCaption) else null
        val bundle = Bundle().apply {
            putBoolean(KEY_LIVE, selection.isLive)
            putBoolean(KEY_SHORT, details.video.isShort)
            selection.hlsUrl?.let { putString(KEY_HLS_URL, it) }
            selection.dashMpdUrl?.let { putString(KEY_DASH_URL, it) }

            selection.video?.let { video ->
                putString(KEY_VIDEO_URL, video.url)
                putString(KEY_VIDEO_MANIFEST, video.manifestXml)
                putString(KEY_VIDEO_DELIVERY, video.delivery.name)
                putString(KEY_VIDEO_MIME, video.mimeType)
                // Same key the downloader uses, even if the signed URL hides the id or itag.
                if (video.itag >= 0) putString(KEY_VIDEO_CACHE_KEY, "${details.video.id}:${video.itag}")
            }
            selection.audio?.let { audio ->
                putString(KEY_AUDIO_URL, audio.url)
                putString(KEY_AUDIO_MANIFEST, audio.manifestXml)
                putString(KEY_AUDIO_DELIVERY, audio.delivery.name)
                putString(KEY_AUDIO_MIME, audio.mimeType)
                if (audio.itag >= 0) putString(KEY_AUDIO_CACHE_KEY, "${details.video.id}:${audio.itag}")
            }
            caption?.let {
                putString(KEY_CAPTION_URL, it.url)
                putString(KEY_CAPTION_MIME, it.mimeType)
                putString(KEY_CAPTION_LANG, it.languageCode)
                putString(KEY_CAPTION_LABEL, it.label)
            }
        }

        val heights = (details.videoOnlyStreams + details.videoStreams)
            .map { it.height }
            .filter { it > 0 }
            .distinct()
            .sortedDescending()
        bundle.putIntArray(KEY_QUALITY_HEIGHTS, heights.toIntArray())
        bundle.putBoolean(KEY_HAS_CAPTIONS, details.captions.isNotEmpty())

        val metadata = MediaMetadata.Builder()
            .setTitle(details.video.title)
            .setArtist(details.video.channelName)
            .setArtworkUri(details.video.thumbnailUrl?.let { it.toUri() })
            .setIsPlayable(true)
            .setExtras(bundle)
            .build()

        return MediaItem.Builder()
            .setMediaId(details.video.id)
            .setUri("morphix://video/${details.video.id}")
            .setMediaMetadata(metadata)
            .apply {
                if (selection.isLive) {
                    setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
                }
            }
            .build()
    }

    /** What a video is called, for controls that show it before it is loaded. */
    internal fun label(entry: HistoryEntry): MediaItem = MediaItem.Builder()
        .setMediaId(entry.videoId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(entry.title)
                .setArtist(entry.channelName)
                .setArtworkUri(entry.thumbnailUrl?.toUri())
                .setDurationMs(entry.durationMs.takeIf { it > 0 })
                .setIsPlayable(true)
                .build()
        )
        .build()

    /** The track the user chose, else the device language, else any human-made track. */
    internal fun pickCaption(captions: List<CaptionTrack>, preferred: CaptionChoice? = null): CaptionTrack? {
        if (captions.isEmpty()) return null
        captions.firstOrNull { preferred?.matches(it) == true }?.let { return it }
        val deviceLanguage = Locale.getDefault().language
        return captions.firstOrNull { !it.isAutoGenerated && it.languageCode.startsWith(deviceLanguage) }
            ?: captions.firstOrNull { it.languageCode.startsWith(deviceLanguage) }
            ?: captions.firstOrNull { !it.isAutoGenerated }
            ?: captions.first()
    }
}

/**
 * The caption track the user picked. Caption urls are re-signed on every extraction, so the
 * choice is kept by language and kind, which survive a restart.
 */
data class CaptionChoice(val languageCode: String, val isAutoGenerated: Boolean) {
    fun matches(track: CaptionTrack) = track.languageCode == languageCode && track.isAutoGenerated == isAutoGenerated
}
