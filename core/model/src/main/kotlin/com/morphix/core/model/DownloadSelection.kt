package com.morphix.core.model

/** The progressive tracks a download will save: a muxed stream, or video plus audio. */
data class DownloadChoice(val video: VideoStreamOption, val audio: AudioStreamOption? = null) {
    /** `muxed` for one file, `video` for the video half of a split download. */
    val role: String get() = if (audio == null) "muxed" else "video"
}

/**
 * Picks what to save for offline playback. A saved file has to be a progressive stream that this
 * device can decode, so a generated DASH manifest or an unsupported codec is never chosen. The
 * height is capped: saving a 4K track costs gigabytes and stutters on phones that advertise it.
 *
 * Pure, so the policy is unit-tested without a device. [canPlay] receives the track's codec string
 * and its container mime type.
 */
object DownloadSelection {
    /** 1080p is the largest useful download for a phone; smaller screens still get 720p or 480p. */
    const val MAX_HEIGHT = 1080

    fun pick(
        details: StreamDetails,
        maxHeight: Int = MAX_HEIGHT,
        canPlay: (codec: String?, mimeType: String, width: Int, height: Int, isAudio: Boolean) -> Boolean =
            { _, _, _, _, _ -> true },
    ): DownloadChoice? {
        val muxed = details.videoStreams
            .asSequence()
            .filter { it.delivery == Delivery.Progressive && !it.isVideoOnly }
            .filter { it.height in 1..maxHeight }
            .filter { canPlay(it.codec, it.mimeType, it.width, it.height, false) }
            .maxByOrNull { it.height * 10_000 + (it.bitrate ?: 0) / 1_000 }

        val video = details.videoOnlyStreams
            .asSequence()
            .filter { it.delivery == Delivery.Progressive }
            .filter { it.height in 1..maxHeight }
            .filter { canPlay(it.codec, it.mimeType, it.width, it.height, false) }
            .maxByOrNull { it.height * 10_000 + (it.bitrate ?: 0) / 1_000 }

        val audio = details.audioStreams
            .asSequence()
            .filter { it.delivery == Delivery.Progressive }
            .filter { canPlay(it.codec, it.mimeType, 0, 0, true) }
            .maxByOrNull { it.averageBitrate ?: 0 }

        val split = video?.takeIf { audio != null }?.let { DownloadChoice(it, audio) }
        return when {
            // A higher-quality split pair beats a low-resolution muxed file; equal heights prefer
            // the single request.
            split != null && (muxed == null || split.video.height > muxed.height) -> split

            muxed != null -> DownloadChoice(muxed)

            else -> split
        }
    }
}
