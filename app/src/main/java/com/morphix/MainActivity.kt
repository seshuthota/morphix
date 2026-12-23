package com.morphix

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.morphix.core.model.PlaybackInfo
import com.morphix.media.SleepTimer
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    @Inject
    lateinit var sleepTimer: SleepTimer

    private val displayRate = DisplayRate(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The phone's volume buttons set the video's volume, even between videos.
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        viewModel.handleIntent(intent)
        setContent {
            MorphixApp(viewModel)
        }
        lifecycleScope.launch {
            viewModel.playback.map { it.isPlaying }.distinctUntilChanged().collect(displayRate::onPlaying)
        }
        // The close-app sleep mode stops playback itself; the activity only has to go away.
        lifecycleScope.launch {
            sleepTimer.closeRequests.collect { finishAndRemoveTask() }
        }
        // The headphones button in picture-in-picture: like YouTube, the window goes away and the
        // sound carries on, controlled from the media notification.
        lifecycleScope.launch {
            PipActionReceiver.backgroundRequests.collect {
                if (!isInPictureInPictureMode) return@collect
                viewModel.backgroundPlayRequested = true
                moveTaskToBack(true)
            }
        }
        // Like YouTube: leaving the app while a video plays shrinks it into picture-in-picture,
        // from the video screen or from the mini player.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    combine(viewModel.playback, viewModel.settings) { info, settings ->
                        (if (settings.pictureInPicture) pipAspect(info) else null) to info.isPlaying
                    }
                        .distinctUntilChanged()
                        .collect { (aspect, playing) ->
                            runCatching { setPictureInPictureParams(pipParams(aspect, playing)) }
                        }
                }
            }
        }
    }

    /**
     * Back from the background (the process stayed alive, so nothing starts over): stale lists
     * such as "For you" fetch again behind the "New videos" pill.
     */
    override fun onStart() {
        super.onStart()
        viewModel.backgroundPlayRequested = false
        viewModel.screenRegistry.resume()
    }

    /** Android 8–11 have no auto-enter: go into picture-in-picture as the user leaves. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!viewModel.settings.value.pictureInPicture) return
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
            val aspect = pipAspect(viewModel.playback.value) ?: return
            runCatching { enterPictureInPictureMode(pipParams(aspect, playing = true)) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // Closing the window stops the activity before it leaves picture-in-picture; expanding it
        // brings the activity back to the front instead.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.onPictureInPictureDismissed()
        }
    }

    /** Every touch, key press and trackball event comes through here before the views see it. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        displayRate.onTouch()
    }

    override fun onDestroy() {
        displayRate.stop()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.onAppBackgrounded()
    }

    private fun pipParams(aspect: Rational?, playing: Boolean): PictureInPictureParams =
        PictureInPictureParams.Builder()
            .setAspectRatio(aspect ?: Rational(16, 9))
            .setAutoEnterEnabled(aspect != null)
            .setSeamlessResizeEnabled(true)
            .setActions(pipActions(playing))
            .build()

    /** Two controls: keep only the sound playing, and play/pause. */
    private fun pipActions(playing: Boolean): List<RemoteAction> = listOf(
        remoteAction(R.drawable.ic_pip_background, "Background play", PipActionReceiver.ACTION_BACKGROUND, 3),
        if (playing) {
            remoteAction(android.R.drawable.ic_media_pause, "Pause", PipActionReceiver.ACTION_TOGGLE, 2)
        } else {
            remoteAction(android.R.drawable.ic_media_play, "Play", PipActionReceiver.ACTION_TOGGLE, 2)
        }
    )

    private fun remoteAction(iconRes: Int, label: String, action: String, requestCode: Int): RemoteAction {
        val intent = Intent(this, PipActionReceiver::class.java).setAction(action)
        val pending = PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return RemoteAction(Icon.createWithResource(this, iconRes), label, label, pending)
    }

    /** The window shape for picture-in-picture, or null when nothing worth showing is playing. */
    private fun pipAspect(info: PlaybackInfo): Rational? {
        if (!info.hasVideo || !info.isPlaying || info.videoWidth <= 0 || info.videoHeight <= 0) return null
        // Android only accepts ratios between 1:2.39 and 2.39:1.
        val ratio = info.videoWidth.toFloat() / info.videoHeight
        return when {
            ratio > 2.39f -> Rational(239, 100)
            ratio < 1 / 2.39f -> Rational(100, 239)
            else -> Rational(info.videoWidth, info.videoHeight)
        }
    }
}
