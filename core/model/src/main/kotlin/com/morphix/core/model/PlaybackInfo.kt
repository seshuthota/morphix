package com.morphix.core.model

/** What the mini player and video screen render. Owned by the playback service. */
data class PlaybackInfo(
    val videoId: String? = null,
    val title: String? = null,
    val channelId: String? = null,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val thumbnailUrl: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isReady: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val speed: Float = 1f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val selectedQualityHeight: Int? = null,
    val availableQualityHeights: List<Int> = emptyList(),
    val hasCaptions: Boolean = false,
    val captionsEnabled: Boolean = false,
    /** Every caption track the video offers, for the language picker. */
    val captionTracks: List<CaptionTrack> = emptyList(),
    /** The track showing now; null when captions are off. */
    val selectedCaptionUrl: String? = null,
    val isLooping: Boolean = false,
    val isEnded: Boolean = false,
    val errorMessage: String? = null,
    /** The structured reason behind [errorMessage]; null while playback is healthy. */
    val failure: PlaybackFailure? = null,
    /** True while only the audio track is played (no video surface). */
    val audioOnly: Boolean = false,
    /** A completed download exists for this video. */
    val isDownloaded: Boolean = false,
    /** The selected stream is muxed, so it can be saved as one file. */
    val canDownload: Boolean = false
) {
    val hasVideo: Boolean get() = videoId != null
}
