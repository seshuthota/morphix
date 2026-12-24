package com.morphix.core.model

/** What the mini player and video screen render. Owned by the playback service. */
data class PlaybackInfo(
    val videoId: String? = null,
    val title: String? = null,
    val channelId: String? = null,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val thumbnailUrl: String? = null,
    val isShort: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isReady: Boolean = false,
    val positionMs: Long = 0L,
    /** The video's length. 0 while unknown, and for a live stream, which has none. */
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
    val canDownload: Boolean = false,
    /** Marked parts of this video (SponsorBlock and on-device), for the timeline and Skip. */
    val segments: List<SponsorSegment> = emptyList(),
    /** True while the on-device model is reading this video's captions. */
    val detectingSegments: Boolean = false,
    /** The segment playing now that is not skipped automatically, for the Skip button. */
    val skipOffer: SponsorSegment? = null,
    /** Every audio track the video offers (empty or one: nothing to choose). */
    val audioTracks: List<AudioTrack> = emptyList(),
    val selectedAudioTrackId: String? = null,
    /** Set while a stream is being broadcast; [durationMs] is 0 then. */
    val live: LivePlayback? = null
) {
    val hasVideo: Boolean get() = videoId != null
    val isLive: Boolean get() = live != null

    /** How far the seek bar reaches: the video, or the part of a live stream that can be replayed. */
    val seekableMs: Long get() = live?.windowMs ?: durationMs
}

/** Where playback is in a live stream. */
data class LivePlayback(
    /** How much of the stream YouTube still serves; [PlaybackInfo.positionMs] is inside it. */
    val windowMs: Long = 0L,
    /** How far behind the newest part playback is. */
    val behindMs: Long = 0L
) {
    val atEdge: Boolean get() = behindMs < EDGE_MS

    /** Only a stream that keeps minutes, not seconds, is worth a seek bar. */
    val canSeek: Boolean get() = windowMs >= MIN_SEEK_WINDOW_MS

    companion object {
        /** Segments arrive in steps of a few seconds, so playback is never exactly at the newest. */
        const val EDGE_MS = 10_000L
        const val MIN_SEEK_WINDOW_MS = 2 * 60_000L
    }
}
