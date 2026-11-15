package com.morphix.media

import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoQuality
import com.morphix.core.model.VideoStreamOption

/** The streams chosen for one playback session. */
data class StreamSelection(
    val video: VideoStreamOption?,
    val audio: AudioStreamOption?,
    val audioOnly: Boolean,
    val isLive: Boolean,
    val hlsUrl: String?,
    val dashMpdUrl: String?,
) {
    /** A muxed progressive stream already contains audio. */
    val needsAudioMerge: Boolean
        get() = video != null && audio != null && video.isVideoOnly

    val isEmpty: Boolean
        get() = !isLive && video == null && audio == null
}

/**
 * Pure, testable stream selection: give it the extracted streams, the user's quality setting and
 * the screen height, get the two tracks ExoPlayer should play.
 */
object StreamSelector {
    fun select(
        details: StreamDetails,
        quality: VideoQuality,
        displayHeightPx: Int,
        audioOnly: Boolean = false,
        maxHeightOverride: Int? = null,
    ): StreamSelection {
        val live = details.streamKind == com.morphix.core.model.StreamKind.Live ||
            details.streamKind == com.morphix.core.model.StreamKind.PostLive
        if (live && (details.hlsUrl != null || details.dashMpdUrl != null)) {
            return StreamSelection(
                video = null,
                audio = null,
                audioOnly = false,
                isLive = true,
                hlsUrl = details.hlsUrl,
                dashMpdUrl = details.dashMpdUrl,
            )
        }

        val audio = bestAudio(details.audioStreams)
        if (audioOnly) {
            return StreamSelection(null, audio, true, false, null, null)
        }

        val cap = maxHeightOverride ?: quality.maxHeight ?: displayHeightPx.coerceIn(240, 2160)
        val candidates = (details.videoOnlyStreams + details.videoStreams)
            .filter { it.url.isNotBlank() && it.delivery != com.morphix.core.model.Delivery.Hls }
        if (candidates.isEmpty()) {
            return StreamSelection(null, audio, audioOnly = true, false, null, null)
        }

        val withinCap = candidates.filter { it.height in 1..cap }
        val pool = withinCap.ifEmpty { candidates }
        val chosen = pool.sortedWith(videoComparator(ascending = withinCap.isEmpty())).first()

        val merge = if (chosen.isVideoOnly) audio else null
        return StreamSelection(chosen, merge, false, false, null, null)
    }

    private fun videoComparator(ascending: Boolean): Comparator<VideoStreamOption> {
        val byHeight = if (ascending) compareBy<VideoStreamOption> { it.height }
        else compareByDescending { it.height }
        return byHeight
            .thenBy { codecRank(it.codec) }
            .thenByDescending { it.bitrate ?: 0 }
            .thenByDescending { it.fps ?: 0 }
    }

    private fun codecRank(codec: String?): Int = when {
        codec == null -> 9
        codec.contains("avc1", ignoreCase = true) || codec.contains("h264", ignoreCase = true) -> 0
        codec.contains("vp9", ignoreCase = true) || codec.contains("vp09", ignoreCase = true) -> 1
        codec.contains("av01", ignoreCase = true) -> 2
        codec.contains("hev", ignoreCase = true) || codec.contains("h265", ignoreCase = true) -> 3
        else -> 5
    }

    private fun bestAudio(streams: List<AudioStreamOption>): AudioStreamOption? {
        if (streams.isEmpty()) return null
        return streams.sortedWith(
            compareBy<AudioStreamOption> { if (it.isDrc) 1 else 0 }
                .thenBy { if (it.mimeType.contains("mp4")) 0 else 1 }
                .thenByDescending { it.averageBitrate ?: 0 },
        ).first()
    }
}
