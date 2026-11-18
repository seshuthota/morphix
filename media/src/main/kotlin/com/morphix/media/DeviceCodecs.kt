package com.morphix.media

import android.media.MediaCodecList
import android.media.MediaFormat

/**
 * Whether this device has a decoder for a YouTube track. The extractor reports a codec string
 * (`avc1.640028`, `vp9`, `av01.0.05M.08`), not a decoder mime type, so this maps one to the other
 * before asking the platform. An unknown codec is allowed: blocking it would hide a track the
 * player might still handle through a vendor decoder.
 */
internal object DeviceCodecs {

    fun canPlay(codec: String?, mimeType: String, width: Int, height: Int, isAudio: Boolean): Boolean {
        val decoderMime = decoderMime(codec) ?: return true
        return runCatching {
            val format = if (isAudio) {
                MediaFormat.createAudioFormat(
                    decoderMime,
                    AUDIO_SAMPLE_RATE,
                    AUDIO_CHANNELS,
                )
            } else {
                MediaFormat.createVideoFormat(
                    decoderMime,
                    width.coerceAtLeast(MIN_VIDEO_SHORT_SIDE),
                    height.coerceAtLeast(MIN_VIDEO_SHORT_SIDE),
                )
            }
            codecList().findDecoderForFormat(format) != null
        }.getOrDefault(true)
    }

    /** Decoder mime type for the codec strings YouTube uses; null means "not sure, allow it". */
    internal fun decoderMime(codec: String?): String? {
        val value = codec?.lowercase() ?: return null
        return when {
            value.startsWith("avc1") || value.startsWith("avc3") -> "video/avc"
            value.startsWith("hev1") || value.startsWith("hvc1") -> "video/hevc"
            value.startsWith("vp09") || value.startsWith("vp9") -> "video/vp9"
            value.startsWith("av01") -> "video/av01"
            value.startsWith("mp4a") || value.startsWith("aac") -> "audio/mp4a-latm"
            value.startsWith("opus") -> "audio/opus"
            value.startsWith("vorbis") -> "audio/vorbis"
            value.startsWith("ac-3") || value.startsWith("ec-3") -> "audio/ac3"
            else -> null
        }
    }

    private fun codecList(): MediaCodecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)

    private const val AUDIO_SAMPLE_RATE = 48_000
    private const val AUDIO_CHANNELS = 2
    private const val MIN_VIDEO_SHORT_SIDE = 240
}
