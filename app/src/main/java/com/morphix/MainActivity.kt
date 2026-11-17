package com.morphix

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.handleIntent(intent)
        setContent {
            MorphixApp(viewModel)
        }
        // Like YouTube: leaving the app while a video plays shrinks it into picture-in-picture,
        // from the video screen or from the mini player.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    viewModel.playback
                        .map { pipAspect(it) }
                        .distinctUntilChanged()
                        .collect { aspect ->
                            runCatching {
                                setPictureInPictureParams(
                                    PictureInPictureParams.Builder()
                                        .setAspectRatio(aspect ?: Rational(16, 9))
                                        .setAutoEnterEnabled(aspect != null)
                                        .setSeamlessResizeEnabled(true)
                                        .build(),
                                )
                            }
                        }
                }
            }
        }
    }

    /** Android 8–11 have no auto-enter: go into picture-in-picture as the user leaves. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
            val aspect = pipAspect(viewModel.playback.value) ?: return
            runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(aspect).build())
            }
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.onAppBackgrounded()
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
