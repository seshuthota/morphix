package com.morphix

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.AppEvent
import com.morphix.core.api.UiCommand
import com.morphix.core.designsystem.image.ThumbnailPolicy
import com.morphix.core.kernel.HandoffMatcher
import com.morphix.core.kernel.HandoffRequest
import com.morphix.core.kernel.HandoffResolver
import com.morphix.core.kernel.MorphixKernel
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.VideoItem
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.VideoSource
import com.morphix.handoff.ACTION_HANDOFF
import com.morphix.handoff.HandoffRequests
import com.morphix.handoff.YouTubeSessions
import com.morphix.media.PlaybackController
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.OwnFeed
import com.morphix.runtime.definition.OwnFeeds
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.definition.themeIn
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.EngineState
import com.morphix.runtime.engine.ScreenStateRegistry
import com.morphix.runtime.engine.UndoResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val handoffRequests: HandoffRequests,
    private val handoffResolver: HandoffResolver,
    private val youTubeSessions: YouTubeSessions,
    val screenRegistry: ScreenStateRegistry,
    /** Recent searches and suggestions for definition SearchBars. */
    val searchAssist: com.morphix.search.AppSearchAssist,
    networkMonitor: com.morphix.media.NetworkMonitor,
    modes: com.morphix.runtime.engine.ModeRuntime,
    private val appBackup: com.morphix.data.local.backup.AppBackup,
    collections: com.morphix.data.local.CollectionRepository,
) : ViewModel() {

    /** What the user liked, for the thumbs on the video screen and the card menus. */
    val likedIds: StateFlow<Set<String>> =
        collections.likedIds.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptySet())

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

    /** The definition's theme with what the modes that hold now change; null while loading. */
    val theme: StateFlow<com.morphix.runtime.definition.ThemeSpec?> = modes.theme.stateIn(
        viewModelScope,
        kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(),
        definitionEngine.state.value.shown?.let { it.themeIn(modes.activeNow(it)) }
    )

    /** Runs a core action for the shell, such as a message's Undo. */
    fun perform(action: com.morphix.core.api.Action) {
        viewModelScope.launch { kernel.perform(action) }
    }

    /**
     * The message for a launch that could not load the latest saved layout, handed out once per
     * process (a new activity must not repeat it), or null.
     */
    fun takeLoadNotice(report: com.morphix.runtime.engine.LoadReport?): String? {
        val message = loadNotice(report) ?: return null
        return message.takeIf { loadNoticeShown.compareAndSet(false, true) }
    }

    /**
     * On a fresh start (an empty layout store, as after "Clear data"): the automatic backup this
     * app made of earlier data, if one is in Downloads/Morphix. Null when there is none to offer.
     */
    suspend fun restoreOffer(report: com.morphix.runtime.engine.LoadReport?): RestoreOffer? {
        if (report !is com.morphix.runtime.engine.LoadReport.Seeded ||
            com.morphix.data.local.backup.AppBackup.restoredThisLaunch
        ) {
            return null
        }
        if (!restoreOfferShown.compareAndSet(false, true)) return null
        val found = appBackup.latestAutoBackup() ?: return RestoreOffer(null, null)
        val manifest = appBackup.offerRestore(found) ?: return null
        return RestoreOffer(found.uri, manifest.createdAt)
    }

    /** "Restored your data" once, on the launch right after a restore. */
    fun takeRestoredNotice(): Boolean =
        com.morphix.data.local.backup.AppBackup.restoredThisLaunch && restoredNoticeShown.compareAndSet(false, true)

    /** Checks and stages the backup, then restarts the app to apply it; returns the error otherwise. */
    fun restoreFrom(uri: android.net.Uri, context: android.content.Context, onError: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { appBackup.stageRestore(uri) }
                .onSuccess { com.morphix.data.local.backup.AppBackup.restart(context) }
                .onFailure { onError(it.message ?: "That backup could not be read.") }
        }
    }

    fun renameFeed(feed: OwnFeed, name: String) = changeFeed("Rename the ${feed.title} feed to ${name.trim()}") {
        OwnFeeds.rename(it, feed, name)
    }

    fun removeFeed(feed: OwnFeed) = changeFeed("Remove the ${feed.title} feed") { OwnFeeds.remove(it, feed) }

    fun canRemoveFeed(feed: OwnFeed): Boolean = definitionEngine.current?.let { OwnFeeds.remove(it, feed) } != null

    /** Saved as a version like any change, so the snackbar offers Undo. */
    private fun changeFeed(summary: String, patch: (Experience) -> Patch?) {
        val change = definitionEngine.current?.let(patch) ?: return
        viewModelScope.launch { definitionEngine.apply(change, VersionSource.Manual, summary) }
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
        if (intent.action == ACTION_HANDOFF) {
            resolveHandoff()
            return
        }
        val text: String? = intent.getStringExtra(Intent.EXTRA_TEXT)
        val candidate = intent.dataString ?: extractUrl(text)
        if (candidate == null) return
        val link = videoSource.parseLink(candidate)
        if (link == null) {
            // The front page is the app itself; anything else must not fail in silence.
            _unsupportedLink.value = !isYouTubeHome(candidate)
            return
        }
        if (link !is ParsedLink.Video || link.startMs > 0) {
            _pendingLink.value = link
            return
        }
        // A link has no timestamp. The video screen resumes from Morphix's own history; when the
        // link was shared out of YouTube, YouTube's live position covers a video Morphix has not
        // seen yet. Share text is "<title> <link>", which is what ties the two together.
        val sharedTitle = shareTitle(text, candidate)
        viewModelScope.launch {
            val position = withContext(Dispatchers.IO) { youtubePosition(link.videoId, sharedTitle) }
            _pendingLink.value = if (position > RESUME_MIN_MS) link.copy(startMs = position) else link
        }
    }

    /** A link that is not a video, channel or playlist was opened; the shell says so once. */
    private val _unsupportedLink = MutableStateFlow(false)
    val unsupportedLink: StateFlow<Boolean> = _unsupportedLink

    fun consumeUnsupportedLink() {
        _unsupportedLink.value = false
    }

    private fun isYouTubeHome(url: String): Boolean =
        runCatching {
            val uri = java.net.URI(url)
            uri.host.orEmpty().endsWith("youtube.com", ignoreCase = true) && uri.path.orEmpty().trim('/').isEmpty()
        }.getOrDefault(false)

    /** Queues a list behind its first video, which the shell opens. */
    fun queueAfterFirst(videos: List<VideoItem>) = kernel.queueAfterFirst(videos)

    fun savePlaylist(playlist: com.morphix.core.model.PlaylistSummary, videos: List<VideoItem>) {
        viewModelScope.launch { kernel.savePlaylist(playlist.id, playlist.title, videos) }
    }

    fun consumePendingLink() {
        _pendingLink.value = null
    }

    /** YouTube's position, when what it is playing is the video the link points at. */
    private fun youtubePosition(videoId: String, sharedTitle: String?): Long {
        val session = runCatching { youTubeSessions.info() }.getOrNull() ?: return 0
        if (!HandoffMatcher.sameVideo(videoId, sharedTitle, session.mediaId, session.title)) return 0
        return session.positionMs.coerceAtLeast(0)
    }

    /** The title YouTube puts before the link in its share text. */
    private fun shareTitle(text: String?, url: String): String? {
        if (text.isNullOrBlank()) return null
        val before = text.substringBefore(url).trim().trimEnd('-', '|', ':').trim()
        return before.takeIf { it.length in 4..300 }
    }

    /** What the Quick Settings tile found; the shell opens it or asks which video it was. */
    private val _handoff = MutableStateFlow<HandoffState>(HandoffState.Idle)
    val handoff: StateFlow<HandoffState> = _handoff

    fun consumeHandoff() {
        _handoff.value = HandoffState.Idle
    }

    private fun resolveHandoff() {
        val request = handoffRequests.take() ?: return
        _handoff.value = HandoffState.Searching
        viewModelScope.launch {
            val result = runCatching { handoffResolver.resolve(request) }.getOrNull()
            _handoff.value = when (result) {
                is HandoffMatcher.Result.Open -> HandoffState.Open(result.videoId, result.startMs)
                is HandoffMatcher.Result.Choose -> HandoffState.Choose(request, result.candidates)
                else -> HandoffState.NotFound
            }
        }
    }

    fun togglePlayPause() = playbackController.togglePlayPause()

    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)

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
        // Leaving the app is a quiet moment for the automatic copy (at most every few hours).
        appBackup.autoBackupSoon()
    }

    fun onScreenOpened(screenId: String) = kernel.onScreenOpened(screenId)

    private fun extractUrl(text: String?): String? =
        text?.let { Regex("https?://\\S+").find(it)?.value }
            ?.trimEnd(',', '.', ')', ']')

    private companion object {
        /** A position below this is not worth resuming at. */
        const val RESUME_MIN_MS = 5_000L

        /** Per process, not per view model: the launch's load report is shown at most once. */
        val loadNoticeShown = java.util.concurrent.atomic.AtomicBoolean(false)
        val restoreOfferShown = java.util.concurrent.atomic.AtomicBoolean(false)
        val restoredNoticeShown = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

/** The hand-off's progress: search, open, or ask which video was playing. */
sealed interface HandoffState {
    data object Idle : HandoffState

    data object Searching : HandoffState

    data object NotFound : HandoffState

    data class Open(val videoId: String, val startMs: Long) : HandoffState

    data class Choose(val request: HandoffRequest, val candidates: List<VideoItem>) : HandoffState
}

/**
 * A fresh start's restore offer: [uri] is the automatic backup to restore (saved at [savedAt]), or
 * null when none was found and the user can pick a file instead.
 */
data class RestoreOffer(val uri: android.net.Uri?, val savedAt: Long?)
