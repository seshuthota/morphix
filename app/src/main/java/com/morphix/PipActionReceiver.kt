package com.morphix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.morphix.media.PlaybackController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** The picture-in-picture window's play/pause and back-10 controls. */
@AndroidEntryPoint
class PipActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var playback: PlaybackController

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TOGGLE -> if (playback.playback.value.isPlaying) playback.pause() else playback.play()
            ACTION_REWIND -> playback.seekBy(-10_000)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.morphix.pip.TOGGLE"
        const val ACTION_REWIND = "com.morphix.pip.REWIND"
    }
}
