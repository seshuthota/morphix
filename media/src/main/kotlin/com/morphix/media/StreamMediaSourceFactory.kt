package com.morphix.media

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import java.io.ByteArrayInputStream

/**
 * Builds the ExoPlayer source tree for the tracks selected in [MediaItemFactory]:
 * - generated DASH manifests for YouTube progressive/OTF tracks,
 * - MergingMediaSource for split video/audio,
 * - optional subtitle track,
 * - HLS/DASH for live streams.
 */
@UnstableApi
class StreamMediaSourceFactory(
    private val dataSourceFactory: DataSource.Factory,
    /** Must not cache: see [StreamCache.liveDataSourceFactory]. */
    liveDataSourceFactory: DataSource.Factory
) : MediaSource.Factory {

    private val progressiveFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
    private val dashFactory = DashMediaSource.Factory(dataSourceFactory)
    private val hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
    private val liveDashFactory = DashMediaSource.Factory(liveDataSourceFactory)
    private val liveHlsFactory = HlsMediaSource.Factory(liveDataSourceFactory)
    private val subtitleParserFactory = DefaultSubtitleParserFactory()
    private val manifestParser = DashManifestParser()

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory = this

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory = this

    override fun getSupportedTypes(): IntArray = intArrayOf(
        C.CONTENT_TYPE_OTHER,
        C.CONTENT_TYPE_DASH,
        C.CONTENT_TYPE_HLS,
        C.CONTENT_TYPE_SS
    )

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val tag = mediaItem.mediaMetadata.extras
            ?: error("Morphix media item without a stream bundle")

        if (tag.getBoolean(MediaItemFactory.KEY_LIVE, false)) {
            val dash = tag.getString(MediaItemFactory.KEY_DASH_URL)
            val hls = tag.getString(MediaItemFactory.KEY_HLS_URL)
            val url = dash ?: hls ?: error("Live stream without a manifest URL")
            val liveItem = mediaItem.buildUpon().setUri(url.toUri()).build()
            return if (dash != null) {
                liveDashFactory.createMediaSource(liveItem)
            } else {
                liveHlsFactory.createMediaSource(liveItem)
            }
        }

        val sources = mutableListOf<MediaSource>()

        val videoUrl = tag.getString(MediaItemFactory.KEY_VIDEO_URL)
        if (videoUrl != null) {
            sources += buildTrack(
                original = mediaItem,
                url = videoUrl,
                manifest = tag.getString(MediaItemFactory.KEY_VIDEO_MANIFEST),
                delivery = tag.getString(MediaItemFactory.KEY_VIDEO_DELIVERY),
                mime = tag.getString(MediaItemFactory.KEY_VIDEO_MIME),
                cacheKey = tag.getString(MediaItemFactory.KEY_VIDEO_CACHE_KEY)
            )
        }

        val audioUrl = tag.getString(MediaItemFactory.KEY_AUDIO_URL)
        if (audioUrl != null) {
            sources += buildTrack(
                original = mediaItem,
                url = audioUrl,
                manifest = tag.getString(MediaItemFactory.KEY_AUDIO_MANIFEST),
                delivery = tag.getString(MediaItemFactory.KEY_AUDIO_DELIVERY),
                mime = tag.getString(MediaItemFactory.KEY_AUDIO_MIME),
                cacheKey = tag.getString(MediaItemFactory.KEY_AUDIO_CACHE_KEY)
            )
        }

        val captionUrl = tag.getString(MediaItemFactory.KEY_CAPTION_URL)
        if (captionUrl != null) {
            // Media3's text renderer only takes captions already parsed into cues, so the file is
            // parsed while it is extracted (what DefaultMediaSourceFactory does for side-loaded
            // subtitles). The old SingleSampleMediaSource path crashed the player.
            val format = Format.Builder()
                .setSampleMimeType(tag.getString(MediaItemFactory.KEY_CAPTION_MIME) ?: "text/vtt")
                .setLanguage(tag.getString(MediaItemFactory.KEY_CAPTION_LANG))
                .setLabel(tag.getString(MediaItemFactory.KEY_CAPTION_LABEL))
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            if (subtitleParserFactory.supportsFormat(format)) {
                val extractors = ExtractorsFactory {
                    arrayOf<Extractor>(SubtitleExtractor(subtitleParserFactory.create(format), format))
                }
                sources += ProgressiveMediaSource.Factory(dataSourceFactory, extractors)
                    .createMediaSource(MediaItem.fromUri(captionUrl.toUri()))
            }
        }

        if (sources.isEmpty()) error("No playable track in media item")
        return if (sources.size == 1) sources.first() else MergingMediaSource(true, *sources.toTypedArray())
    }

    private fun buildTrack(
        original: MediaItem,
        url: String,
        manifest: String?,
        delivery: String?,
        mime: String?,
        cacheKey: String?
    ): MediaSource {
        val item = trackItem(original, url, mime, cacheKey)

        if (!manifest.isNullOrBlank()) {
            runCatching {
                val parsed = manifestParser.parse(url.toUri(), ByteArrayInputStream(manifest.toByteArray()))
                return dashFactory.createMediaSource(parsed, item)
            }
        }

        return when (delivery) {
            com.morphix.core.model.Delivery.Hls.name -> hlsFactory.createMediaSource(item)
            com.morphix.core.model.Delivery.Dash.name -> dashFactory.createMediaSource(item)
            else -> progressiveFactory.createMediaSource(item)
        }
    }

    companion object {
        /**
         * The item one track is played from. It keeps the original item's id and metadata (title,
         * channel, artwork): the player reports the item of the source it plays, and a merged
         * source reports its first track's. A bare item here left the media notification and the
         * lock screen showing "Unknown song / Unknown artist".
         */
        internal fun trackItem(original: MediaItem, url: String, mime: String?, cacheKey: String?): MediaItem =
            MediaItem.Builder()
                .setMediaId(original.mediaId)
                .setMediaMetadata(original.mediaMetadata)
                .setUri(url.toUri())
                .apply {
                    mime?.let { setMimeType(it) }
                    cacheKey?.let { setCustomCacheKey(it) }
                }
                .build()
    }
}
