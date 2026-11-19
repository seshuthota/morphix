package com.morphix

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.AppEvent
import com.morphix.core.api.UiCommand
import com.morphix.core.designsystem.image.ThumbnailPolicy
import com.morphix.core.kernel.MorphixKernel
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaybackInfo
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.VideoSource
import com.morphix.media.PlaybackController
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.EngineState
import com.morphix.runtime.engine.ScreenStateRegistry
import com.morphix.runtime.engine.UndoResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Shell state only: the definition engine state, playback settings, playback mirror, deep links and the kernel's foreground command
 * and event buses. History recording and autoplay now live in the application-scoped kernel.
 */
@HiltViewModel
class AppViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    private val playbackController: PlaybackController,
    private val videoSource: VideoSource,
    private val kernel: MorphixKernel,
    private val definitionEngine: DefinitionEngine,
    val screenRegistry: ScreenStateRegistry,
    /** Recent searches and suggestions for definition SearchBars. */
    val searchAssist: com.morphix.search.AppSearchAssist,
    networkMonitor: com.morphix.media.NetworkMonitor,
) : ViewModel() {

    init {
        // Wide thumbnails: the setting, and for Auto the connection, pick the size loaded.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                settingsRepository.settings.map { it.thumbnailQuality }.distinctUntilChanged(),
                networkMonitor.fastConnection()
            ) { quality, fast ->
                when (quality) {
                    com.morphix.core.model.ThumbnailQuality.High -> ThumbnailPolicy.Tier.Sharp
                    com.morphix.core.model.ThumbnailQuality.DataSaver -> ThumbnailPolicy.Tier.Small
                    com.morphix.core.model.ThumbnailQuality.Auto -> if (fast) ThumbnailPolicy.Tier.Sharp else ThumbnailPolicy.Tier.Medium
                }
            }.collect { ThumbnailPolicy.tier = it }
        }
    }

    /** The Experience Definition drives tabs and theme; null experience means "still loading". */
    val engineState: StateFlow<EngineState> = definitionEngine.state

    /** Runs a core action for the shell, such as a message's Undo. */
    fun perform(action: com.morphix.core.api.Action) {
        viewModelScope.launch { kernel.perform(action) }
    }

    /** The snackbar's one-tap Undo. */
    fun undoDefinition() {
        viewModelScope.launch { definitionEngine.undoLast() }
    }

    /** Shell overflow menu: undo and report the outcome. */
    fun undoDefinition(onResult: (String) -> Unit) {
        viewModelScope.launch {
            onResult(
                when (val result = definitionEngine.undoLast()) {
                    is UndoResult.Undone -> "Undid: ${result.summary}"
                    UndoResult.NothingToUndo -> "Nothing to undo"
                    is UndoResult.Failed -> "Undo failed: ${result.errors.first().message}"
                },
            )
        }
    }

    /** Shell overflow menu: reset and report the outcome. */
    fun resetDefinition(onResult: (String) -> Unit) {
        viewModelScope.launch {
            onResult(
                when (val result = definitionEngine.resetToDefault()) {
                    is ApplyResult.Committed -> "Reset to default"
                    is ApplyResult.Rejected -> "Reset failed: ${result.errors.first().message}"
                },
            )
        }
    }

    // Eager: the shell no longer collects settings for theme, but onAppBackgrounded reads .value.
    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AppSettings(),
    )

    val playback: StateFlow<PlaybackInfo> = playbackController.playback

    /** The live player, for the floating mini player and picture-in-picture surfaces. */
    val player: StateFlow<androidx.media3.common.Player?> = playbackController.player

    val uiCommands: SharedFlow<UiCommand> = kernel.commands

    val events: SharedFlow<AppEvent> = kernel.events

    private val _pendingLink = MutableStateFlow<ParsedLink?>(null)
    val pendingLink: StateFlow<ParsedLink?> = _pendingLink

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val candidate = intent.dataString ?: extractUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
        if (candidate == null) return
        _pendingLink.value = videoSource.parseLink(candidate)
    }

    fun consumePendingLink() {
        _pendingLink.value = null
    }

    fun togglePlayPause() = playbackController.togglePlayPause()

    fun stopPlayback() = playbackController.stop()

    /**
     * Set by the picture-in-picture headphones button: the window goes away but the sound keeps
     * playing, even with "Background playback" off. Cleared when the app comes back.
     */
    var backgroundPlayRequested = false

    /** The user closed the picture-in-picture window: like YouTube, the video stops playing. */
    fun onPictureInPictureDismissed() {
        if (!backgroundPlayRequested) playbackController.pause()
    }

    fun onAppBackgrounded() {
        if (!backgroundPlayRequested && !settings.value.backgroundPlayback) playbackController.pause()
    }

    fun onScreenOpened(screenId: String) = kernel.onScreenOpened(screenId)

    private fun extractUrl(text: String?): String? =
        text?.let { Regex("https?://\\S+").find(it)?.value }
            ?.trimEnd(',', '.', ')', ']')
}
