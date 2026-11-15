package com.morphix

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.VideoItem
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.VideoSource
import com.morphix.media.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

@HiltViewModel
class AppViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    private val playbackController: PlaybackController,
    private val historyRepository: HistoryRepository,
    private val videoSource: VideoSource,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    val playback: StateFlow<PlaybackInfo> = playbackController.playback

    private val _pendingLink = MutableStateFlow<ParsedLink?>(null)
    val pendingLink: StateFlow<ParsedLink?> = _pendingLink

    private val _autoplayRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val autoplayRequests = _autoplayRequests.asSharedFlow()

    private var lastSavedVideoId: String? = null
    private var lastSavedPosition = 0L
    private var autoplayHandledFor: String? = null

    init {
        recordWatchHistory()
        watchForAutoplay()
    }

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

    private fun recordWatchHistory() {
        viewModelScope.launch {
            var lastTick = 0L
            playbackController.playback.collect { info ->
                val videoId = info.videoId?.takeIf { it.isNotBlank() } ?: return@collect
                if (info.positionMs < 1_000 && !info.isEnded) return@collect

                val now = System.currentTimeMillis()
                val changedVideo = videoId != lastSavedVideoId
                val movedEnough = abs(info.positionMs - lastSavedPosition) >= 5_000
                val pausedElsewhere = !info.isPlaying && !info.isBuffering &&
                    info.positionMs != lastSavedPosition
                if ((changedVideo || movedEnough || pausedElsewhere || info.isEnded) &&
                    now - lastTick >= 500
                ) {
                    lastTick = now
                    lastSavedVideoId = videoId
                    lastSavedPosition = info.positionMs
                    historyRepository.record(
                        video = VideoItem(
                            id = videoId,
                            url = "https://www.youtube.com/watch?v=$videoId",
                            title = info.title ?: "Video",
                            channelName = info.channelName,
                            thumbnailUrl = info.thumbnailUrl,
                            durationSec = info.durationMs / 1000,
                        ),
                        positionMs = if (info.isEnded) 0L else info.positionMs,
                        durationMs = info.durationMs,
                    )
                }
            }
        }
    }

    private fun watchForAutoplay() {
        viewModelScope.launch {
            playbackController.playback
                .map { it.videoId to it.isEnded }
                .distinctUntilChanged()
                .collect { (videoId, ended) ->
                    if (videoId == null || !ended) {
                        if (!ended) autoplayHandledFor = null
                        return@collect
                    }
                    if (!settings.value.autoplayNext || autoplayHandledFor == videoId) return@collect
                    autoplayHandledFor = videoId
                    val next = runCatching { videoSource.streamDetails(videoId).related.firstOrNull() }
                        .getOrNull() ?: return@collect
                    playbackController.play(next.id)
                    _autoplayRequests.tryEmit(next.id)
                }
        }
    }

    private fun extractUrl(text: String?): String? =
        text?.let { Regex("https?://\\S+").find(it)?.value }
            ?.trimEnd(',', '.', ')', ']')
}
