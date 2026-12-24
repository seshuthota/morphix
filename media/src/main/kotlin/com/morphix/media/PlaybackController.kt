package com.morphix.media

import com.morphix.core.model.PlaybackInfo
import kotlinx.coroutines.flow.StateFlow

/**
 * App-facing control surface of the playback service. The player itself lives in
 * [MorphixPlaybackService]; this interface only sends commands and mirrors state.
 */
interface PlaybackController {
    val playback: StateFlow<PlaybackInfo>

    /** The live Media3 player, for rendering a surface in the UI. Null until connected. */
    val player: StateFlow<androidx.media3.common.Player?>

    /**
     * The exact state of a video at the moment it is replaced or stopped, so its watch position
     * can be saved to the millisecond. [playback] keeps only the latest value and may skip it.
     */
    val departures: kotlinx.coroutines.flow.Flow<PlaybackInfo>
        get() = kotlinx.coroutines.flow.emptyFlow()

    /** Plays the current video with another audio track ([trackId] null: back to the default). */
    suspend fun setAudioTrack(trackId: String?) {}

    /** Full details of the video loaded now, so its page can open without fetching them again. */
    val currentDetails: com.morphix.core.model.StreamDetails?
        get() = null

    /**
     * Resolves streams and starts playback. [startPositionMs] null resumes where the user left the
     * video (its saved history position); a number starts exactly there, 0 from the beginning. Only
     * this method decides the resume point, so no caller can restart a video at 0 by forgetting to
     * look it up (the latest position is saved, so such a restart overwrote the user's place).
     */
    suspend fun play(
        videoId: String,
        startPositionMs: Long? = null,
        audioOnly: Boolean = false,
        details: com.morphix.core.model.StreamDetails? = null,
        /** When set, a saved position inside the start and this end resumes; otherwise the start wins. */
        endMs: Long? = null,
    )

    fun togglePlayPause()

    fun play()

    fun pause()

    fun seekTo(positionMs: Long)

    fun seekBy(deltaMs: Long)

    /** The speed of this video, kept when its stream is loaded again; the next one is at the usual speed. */
    fun setSpeed(speed: Float)

    /** Plays at [speed] while the user holds the video; null goes back to the speed it had. */
    fun holdSpeed(speed: Float?) {}

    /** Goes to the newest part of a live stream. */
    fun seekToLive() {}

    /**
     * The page of [videoId] is loading: look its segments up meanwhile, so a video that opens with
     * one starts after it instead of playing into it and jumping.
     */
    fun expect(videoId: String) {}

    /** [videoId] is about to play: fetch what its start needs, so it begins at once. */
    fun prepareNext(videoId: String) {}

    /** The usual speed, used by every video without its own. */
    fun setDefaultSpeed(speed: Float) {}

    /** Also skips [category] in this video while segments are not skipped automatically. */
    fun skipSegments(category: String) {}

    /** null means Auto (screen-height capped). Re-resolves and keeps the position. */
    suspend fun setQuality(height: Int?)

    suspend fun setCaptionsEnabled(enabled: Boolean)

    /** Shows the caption track with this url, or turns captions off for null. */
    suspend fun selectCaption(url: String?) = setCaptionsEnabled(url != null)

    /** Repeat the current video when it ends. */
    fun setLooping(looping: Boolean) {}

    /**
     * Plays only the audio track (or restores video) without losing the position. It stays on for
     * the next videos unless [thisVideoOnly].
     */
    suspend fun setAudioOnly(enabled: Boolean, thisVideoOnly: Boolean = false) {}

    /**
     * Saves the current video's muxed stream, or removes a completed download. Does nothing when
     * the current stream is split video+audio (the first version saves muxed streams only).
     */
    fun toggleDownload() {}

    fun stop()

    /**
     * Sponsor stretches the player just jumped on its own, as [start, end). Taking them clears
     * the list. They count as watched so a chapter made of a sponsor can still be finished.
     */
    fun takeCountedSkips(): List<Pair<Long, Long>> = emptyList()
}

/**
 * Where a video starts. No [explicit] position resumes where it was left. An explicit position,
 * including 0, starts there, unless [endMs] is set and the saved position is still inside that
 * stretch: then the part resumes where it was left.
 */
internal suspend fun startPosition(explicit: Long?, endMs: Long? = null, saved: suspend () -> Long?): Long {
    val remembered = runCatching { saved() }.getOrNull()?.coerceAtLeast(0)
    if (explicit == null) return remembered ?: 0L
    val start = explicit.coerceAtLeast(0)
    if (endMs != null && remembered != null && remembered in start until endMs) return remembered
    return start
}
