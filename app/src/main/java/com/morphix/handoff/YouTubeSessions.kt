package com.morphix.handoff

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import com.morphix.core.kernel.HandoffRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The intent action the tile uses to open Morphix and hand the video over. */
const val ACTION_HANDOFF = "com.morphix.action.HANDOFF"

private const val YOUTUBE = "com.google.android.youtube"
private const val YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"

/**
 * Reads the YouTube app's media session (P9d). It needs the user's one-time notification access:
 * Android grants no other way to see another app's session. Nothing is stored; the tile reads it
 * at the moment it is tapped.
 */
@Singleton
class YouTubeSessions @Inject constructor(@ApplicationContext private val context: Context) {

    val hasAccess: Boolean
        get() = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** The title YouTube is playing, for the tile's look; releases the controller at once. */
    fun summary(): String? = read(keepController = false)?.title

    /** What YouTube is playing, read without keeping its controller (the share hand-off). */
    fun info(): YouTubeSessionInfo? = read(keepController = false)?.let {
        YouTubeSessionInfo(it.title, it.channel, it.positionMs, it.mediaId)
    }

    /** The playing video with its controller, so it can be paused before Morphix opens. */
    fun take(): YouTubePlayback? = read(keepController = true)

    private fun read(keepController: Boolean): YouTubePlayback? {
        if (!hasAccess) return null
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val component = ComponentName(context, YouTubeNotificationListener::class.java)
        val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        val playing = controllers.firstOrNull { it.packageName == YOUTUBE }
            ?: controllers.firstOrNull { it.packageName == YOUTUBE_MUSIC }
        val metadata = playing?.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        if (playing == null || metadata == null || title == null) return null
        val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf { it.isNotBlank() }
        val store = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.takeIf { it.isNotBlank() }
        val state = playing.playbackState
        val position = positionOf(state)
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
        return YouTubePlayback(
            title = title,
            channel = store,
            positionMs = position,
            durationMs = duration,
            mediaId = mediaId,
            controller = if (keepController) playing else null,
        )
    }

    /** The position now, not when the state was last written: YouTube may have played since. */
    private fun positionOf(state: PlaybackState?): Long {
        if (state == null) return 0
        val base = state.position.coerceAtLeast(0)
        if (state.state != PlaybackState.STATE_PLAYING) return base
        val since = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        return (base + since.coerceAtLeast(0)).coerceAtLeast(0)
    }
}

/** Just what a session says, with nothing to release. */
data class YouTubeSessionInfo(
    val title: String,
    val channel: String?,
    val positionMs: Long,
    /** YouTube's own id for the video, when it publishes one. */
    val mediaId: String? = null,
)

/** A snapshot of YouTube's playback, with the controller that can pause it. */
class YouTubePlayback internal constructor(
    val title: String,
    val channel: String?,
    val positionMs: Long,
    val durationMs: Long,
    val mediaId: String? = null,
    private val controller: MediaController?,
) {
    /** A live stream has no position to carry over. */
    val isLive: Boolean get() = durationMs <= 0

    fun pause() {
        runCatching { controller?.transportControls?.pause() }
    }

    fun request(): HandoffRequest = HandoffRequest(
        title = title,
        channel = channel,
        positionMs = if (isLive) 0 else positionMs,
    )
}

/**
 * The tile's hand-off, taken exactly once by the activity. It lives in the process, so nothing
 * needs to be serialized into the intent (and a stale extra can never open the wrong video).
 */
@Singleton
class HandoffRequests @Inject constructor() {
    @Volatile
    private var request: HandoffRequest? = null

    fun post(request: HandoffRequest) {
        this.request = request
    }

    fun take(): HandoffRequest? = request.also { request = null }
}
