package com.morphix.media

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owns the only ExoPlayer instance. It survives navigation, rotation and the app going to the
 * background; the UI connects through a MediaController.
 */
@UnstableApi
@AndroidEntryPoint
class MorphixPlaybackService : MediaSessionService() {

    @Inject
    lateinit var streamCache: StreamCache

    @Inject
    lateinit var playback: dagger.Lazy<PlaybackControllerImpl>

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Play pressed on Android's media controls or a headset after the app was closed. */
    private val resumption = object : MediaSession.Callback {
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val answer = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val last = runCatching { if (isForPlayback) playback.get().resumeLast() else playback.get().lastPlayed() }
                android.util.Log.i("MorphixPlayback", "resume asked, play=$isForPlayback found=${last.getOrNull() != null}")
                last.getOrNull()?.let(answer::set)
                    ?: answer.setException(last.exceptionOrNull() ?: UnsupportedOperationException("nothing to resume"))
            }
            return answer
        }
    }

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(StreamMediaSourceFactory(streamCache.dataSourceFactory, streamCache.liveDataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            // Streaming keeps the network awake with the screen off (WAKE_LOCK is declared).
            .also { it.setWakeMode(C.WAKE_MODE_NETWORK) }
        // Says which request failed (host, path and track type; never the signed query).
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onLoadError(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean
            ) {
                val uri = loadEventInfo.uri
                android.util.Log.w(
                    "MorphixPlayback",
                    "load error: ${uri.host}${uri.path} trackType=${mediaLoadData.trackType} ${error.javaClass.simpleName}: ${error.message}"
                )
            }
        })

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val sessionActivity = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        mediaSession = MediaSession.Builder(this, player)
            .setCallback(resumption)
            .apply { sessionActivity?.let { setSessionActivity(it) } }
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        scope.cancel()
        super.onDestroy()
    }
}
