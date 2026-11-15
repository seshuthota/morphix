package com.morphix

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.AppEvent
import com.morphix.core.api.UiCommand
import com.morphix.core.kernel.MorphixKernel
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaybackInfo
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.VideoSource
import com.morphix.media.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.EngineState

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
) : ViewModel() {

    /** The Experience Definition drives tabs and theme; null experience means "still loading". */
    val engineState: StateFlow<EngineState> = definitionEngine.state

    fun undoDefinition() {
        viewModelScope.launch { definitionEngine.undoLast() }
    }


    // Eager: the shell no longer collects settings for theme, but onAppBackgrounded reads .value.
    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AppSettings(),
    )

    val playback: StateFlow<PlaybackInfo> = playbackController.playback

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

    fun onAppBackgrounded() {
        if (!settings.value.backgroundPlayback) playbackController.pause()
    }

    fun onScreenOpened(screenId: String) = kernel.onScreenOpened(screenId)

    private fun extractUrl(text: String?): String? =
        text?.let { Regex("https?://\\S+").find(it)?.value }
            ?.trimEnd(',', '.', ')', ']')
}
