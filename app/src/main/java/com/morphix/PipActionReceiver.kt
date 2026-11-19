package com.morphix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.morphix.media.PlaybackController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** The picture-in-picture window's controls: background play, back 10 seconds, play/pause. */
@AndroidEntryPoint
class PipActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var playback: PlaybackController

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TOGGLE -> if (playback.playback.value.isPlaying) playback.pause() else playback.play()
            ACTION_REWIND -> playback.seekBy(-10_000)
            ACTION_BACKGROUND -> backgroundRequestsFlow.tryEmit(Unit)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.morphix.pip.TOGGLE"
        const val ACTION_REWIND = "com.morphix.pip.REWIND"
        const val ACTION_BACKGROUND = "com.morphix.pip.BACKGROUND"

        private val backgroundRequestsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        /** The user tapped the headphones: close the window and keep only the sound. */
        val backgroundRequests: SharedFlow<Unit> = backgroundRequestsFlow.asSharedFlow()
    }
}
