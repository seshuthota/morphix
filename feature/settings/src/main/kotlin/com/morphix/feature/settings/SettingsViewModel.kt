package com.morphix.feature.settings

import android.content.Context
import android.net.Uri
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.UsageStore
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ImportResult
import com.morphix.core.model.ThemeMode
import com.morphix.core.model.VideoQuality
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.ImportedBatch
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.Interest
import com.morphix.data.local.InterestProfileStore
import com.morphix.data.local.RecommendationFeedbackRepository
import com.morphix.data.local.RelatedCacheRepository
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.TakeoutSummary
import com.morphix.runtime.definition.HomeUpgrades
import com.morphix.runtime.definition.Mode
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.SearchAndChannel
import com.morphix.runtime.definition.Suggestion
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.UsageSuggestions
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ModeRow(val mode: Mode, val active: Boolean)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val feedRepository: FeedRepository,
    private val searchHistory: SearchHistoryRepository,
    private val subscriptions: SubscriptionRepository,
    private val history: HistoryRepository,
    private val definitionEngine: DefinitionEngine,
    private val feedback: RecommendationFeedbackRepository,
    private val interestProfile: InterestProfileStore,
    private val relatedCache: RelatedCacheRepository,
    private val importedHistory: ImportedHistoryRepository,
    private val usage: UsageStore,
    @ApplicationContext private val context: Context,
    private val segmentModelStore: com.morphix.media.SegmentModelStore,
    private val appBackup: com.morphix.data.local.backup.AppBackup,
    modeRuntime: com.morphix.runtime.engine.ModeRuntime
) : ViewModel() {

    /** The automatic backup in Downloads/Morphix: when it was last written, if ever. */
    private val _backup = MutableStateFlow(BackupUi())
    val backup: StateFlow<BackupUi> = _backup

    fun refreshBackup() {
        viewModelScope.launch { _backup.value = BackupUi(appBackup.latestAutoBackup()?.savedAt, loaded = true) }
    }

    fun backUpNow() {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val result = runCatching { appBackup.backUpNow() }
            _busy.value = false
            _message.value = result.fold(
                onSuccess = {
                    if (it !=
                        null
                    ) {
                        "Backed up to Downloads/Morphix"
                    } else {
                        "Automatic backup needs Android 10 or newer; use Save a copy"
                    }
                },
                onFailure = { "Backup failed: ${it.message ?: "could not write the file"}" }
            )
            refreshBackup()
        }
    }

    fun saveBackup(uri: Uri) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val result = runCatching { appBackup.saveTo(uri) }
            _busy.value = false
            _message.value = result.fold(
                onSuccess = { "Backup saved" },
                onFailure = { "Backup failed: ${it.message ?: "could not write the file"}" }
            )
        }
    }

    /** A backup file the user picked, waiting for them to confirm that it replaces everything. */
    private val _pendingRestore = MutableStateFlow<PendingRestore?>(null)
    val pendingRestore: StateFlow<PendingRestore?> = _pendingRestore

    fun checkRestore(uri: Uri) {
        viewModelScope.launch {
            val manifest = runCatching { appBackup.inspect(uri) }.getOrNull()
            if (manifest == null) {
                _message.value = "That file is not a Morphix backup"
            } else {
                _pendingRestore.value = PendingRestore(uri, manifest.createdAt)
            }
        }
    }

    fun cancelRestore() {
        _pendingRestore.value = null
    }

    /** Stages the picked backup and restarts the app, which swaps it in before anything opens. */
    fun confirmRestore() {
        val pending = _pendingRestore.value ?: return
        _pendingRestore.value = null
        _busy.value = true
        viewModelScope.launch {
            val result = runCatching { appBackup.stageRestore(pending.uri) }
            _busy.value = false
            result.fold(
                onSuccess = { com.morphix.data.local.backup.AppBackup.restart(context) },
                onFailure = { _message.value = it.message ?: "That backup could not be read" }
            )
        }
    }

    /** Notification access is what lets the "Continue in Morphix" tile read YouTube's session. */
    private val _handoff = MutableStateFlow(HandoffSettings())
    val handoff: StateFlow<HandoffSettings> = _handoff

    fun refreshHandoff() {
        val granted = NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)
        _handoff.value = HandoffSettings(notificationAccess = granted)
    }

    /** The on-device segment model: missing, downloading or ready. */
    val segmentModel: StateFlow<com.morphix.media.SegmentModelState> = segmentModelStore.state

    /** Turning detection on fetches the model (once); turning it off keeps the files. */
    fun setDetectSegments(enabled: Boolean) {
        update { it.copy(detectSegments = enabled) }
        if (enabled) segmentModelStore.download()
    }

    fun setAutoSkipSegments(enabled: Boolean) = update { it.copy(autoSkipSegments = enabled) }

    fun deleteSegmentModel() {
        segmentModelStore.delete()
        update { it.copy(detectSegments = false) }
    }

    /**
     * Opt-in suggestions from on-device usage (P7). Computing them changes nothing; each one is
     * applied only from its Apply button, as one undoable version.
     */
    val suggestions: StateFlow<UsageSettings> = combine(
        settingsRepository.settings.map { it.usageSuggestions },
        usage.log,
        definitionEngine.state.map { it.experience }
    ) { enabled, log, experience ->
        UsageSettings(
            enabled = enabled,
            suggestions = if (enabled && experience != null) UsageSuggestions.compute(experience, log, usage.today()) else emptyList()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UsageSettings())

    fun setUsageSuggestions(enabled: Boolean) = update { it.copy(usageSuggestions = enabled) }

    fun applySuggestion(id: String) {
        val suggestion = suggestions.value.suggestions.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            val result = definitionEngine.apply(suggestion.patch, source = VersionSource.Manual, summary = suggestion.title)
            _message.value = when (result) {
                is ApplyResult.Rejected -> "Layout not changed: ${result.errors.first().message}"
                else -> "Done: ${suggestion.title}. Undo from the ⋮ menu."
            }
        }
    }

    /** "Not now": the suggestion is not offered again for [UsageSuggestions.SNOOZE_DAYS] days. */
    fun dismissSuggestion(id: String) = usage.dismiss(id)

    /** The "For you" section: interests from the last feed build, plus what the user hid. */
    val forYou: StateFlow<ForYouSettings> = combine(
        interestProfile.interests,
        feedback.feedback,
        settingsRepository.settings,
        definitionEngine.state.map { state ->
            val experience = state.experience
            LayoutOffers(
                home = experience?.let(HomeUpgrades::forYouMainFeed) != null,
                historyByDate = experience?.let(HomeUpgrades::historyByDate) != null,
                demoCleanup = experience?.let(HomeUpgrades::removeDemoScreens) != null,
                searchAndChannel = experience?.let(SearchAndChannel::upgrade) != null,
                channelTabs = experience?.let(SearchAndChannel::channelTabs) != null,
                channelFolders = experience?.let(HomeUpgrades::channelFolders) != null
            )
        },
        importedHistory.batches
    ) { interests, fb, settings, offers, batches ->
        ForYouSettings(
            homeUpgradeAvailable = offers.home,
            historyByDateAvailable = offers.historyByDate,
            demoCleanupAvailable = offers.demoCleanup,
            searchAndChannelAvailable = offers.searchAndChannel,
            channelTabsAvailable = offers.channelTabs,
            channelFoldersAvailable = offers.channelFolders,
            aiLabels = settings.aiInterestLabels,
            pauseHistory = settings.pauseHistory,
            pauseLearning = settings.pauseLearning,
            interests = interests,
            removedTopics = fb.mutedTopics.sorted(),
            hiddenChannels = fb.hiddenChannels.map { it to (fb.hiddenChannelNames[it] ?: it) }.sortedBy { it.second.lowercase() },
            hiddenVideos = fb.notInterestedTitles
                .map { (id, title) -> id to title.orEmpty().ifBlank { id } }
                .sortedBy { it.second.lowercase() },
            imported = batches.firstOrNull()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ForYouSettings())

    /** The Takeout import waiting for a decision, with its counts. */
    private val _historyPreview = MutableStateFlow<TakeoutSummary?>(null)
    val historyPreview: StateFlow<TakeoutSummary?> = _historyPreview

    /**
     * Reads the picked files (or the Takeout zip) without writing anything, then shows what was
     * found. The import runs on this device only.
     */
    fun previewHistory(uris: List<Uri>) {
        if (_busy.value || uris.isEmpty()) return
        _busy.value = true
        viewModelScope.launch {
            val preview = runCatching { importedHistory.preview(uris) }.getOrNull()
            _busy.value = false
            val summary = preview?.summary
            if (summary == null) {
                _message.value = preview?.error ?: "That file could not be read"
            } else {
                _historyPreview.value = summary
            }
        }
    }

    fun cancelHistoryImport() {
        _historyPreview.value?.let { importedHistory.discard(it.id) }
        _historyPreview.value = null
    }

    /** Writes the previewed history as a starting profile; one snackbar undoes the whole import. */
    fun applyHistoryImport() {
        val preview = _historyPreview.value ?: return
        _historyPreview.value = null
        _busy.value = true
        viewModelScope.launch {
            val batch = runCatching { importedHistory.apply(preview.id) }.getOrNull()
            _busy.value = false
            if (batch == null) {
                _message.value = "The import could not be saved"
            } else {
                messageWithUndo(
                    "Imported ${batch.watches} watches from ${batch.channels} channels. For you starts from them.",
                    Undoable.ForgetImport(batch.id)
                )
            }
        }
    }

    /** Forgets every Takeout import; For you keeps what real watching taught it. */
    fun forgetImportedHistory() {
        viewModelScope.launch {
            val forgotten = importedHistory.forget() ?: return@launch
            interestProfile.publish(interestProfile.interests.value.filter { it.source != com.morphix.data.local.InterestSource.Imported })
            messageWithUndo(
                "Imported history forgotten (${forgotten.watches.size} videos)",
                Undoable.RestoreImport(forgotten)
            )
        }
    }

    /** The snackbar's Undo: puts a forgotten import back, or removes one just applied. */
    fun undoLastAction() {
        val undo = undoAction ?: return
        undoAction = null
        viewModelScope.launch {
            when (undo) {
                is Undoable.RestoreImport -> {
                    importedHistory.restore(undo.forgotten)
                    _message.value = "Imported history restored"
                }

                is Undoable.ForgetImport -> {
                    importedHistory.forget(undo.batchId)
                    interestProfile.publish(
                        interestProfile.interests.value.filter { it.source != com.morphix.data.local.InterestSource.Imported }
                    )
                    _message.value = "Import removed"
                }
            }
        }
    }

    /** The snackbar went away without Undo being tapped. */
    fun dismissUndo() {
        undoAction = null
        _undoAvailable.value = false
    }

    /** The snackbar text, taken once by the screen. */
    fun consumeUndoMessage() {
        _undoMessage.value = null
    }

    private sealed interface Undoable {
        data class RestoreImport(val forgotten: com.morphix.data.local.ForgottenImport) : Undoable
        data class ForgetImport(val batchId: String) : Undoable
    }

    private var undoAction: Undoable? = null
    private val _undoAvailable = MutableStateFlow(false)
    val undoAvailable: StateFlow<Boolean> = _undoAvailable
    private val _undoMessage = MutableStateFlow<String?>(null)
    val undoMessage: StateFlow<String?> = _undoMessage

    /** Shows [text] with a one-tap Undo; kept apart so another message cannot borrow the Undo. */
    private fun messageWithUndo(text: String, action: Undoable) {
        undoAction = action
        _undoAvailable.value = true
        _undoMessage.value = text
    }

    /** Applies [HomeUpgrades.forYouMainFeed] to the saved layout; undoable from version history. */
    fun upgradeHome() {
        viewModelScope.launch {
            val patch = definitionEngine.current?.let(HomeUpgrades::forYouMainFeed) ?: return@launch
            val result = definitionEngine.apply(patch, source = VersionSource.Manual, summary = HomeUpgrades.FOR_YOU_SUMMARY)
            _message.value = when (result) {
                is ApplyResult.Rejected -> "Home not changed: ${result.errors.first().message}"
                else -> "For you is now Home's main feed. Undo from the ⋮ menu."
            }
        }
    }

    /** Adds Library's definition-driven "Your taste" tab; undoable from version history. */
    fun addYourTaste() {
        viewModelScope.launch {
            val patch = definitionEngine.current?.let(HomeUpgrades::yourTaste)
            if (patch == null) {
                _message.value = "Your taste is already in Library"
                return@launch
            }
            val result = definitionEngine.apply(patch, source = VersionSource.Manual, summary = HomeUpgrades.YOUR_TASTE_SUMMARY)
            _message.value = when (result) {
                is ApplyResult.Rejected -> "Library not changed: ${result.errors.first().message}"
                else -> "Your taste is now a Library tab. Undo from the ⋮ menu."
            }
        }
    }

    /** Day headings in Library History; undoable from version history. */
    fun groupHistoryByDate() = applyUpgrade(
        HomeUpgrades::historyByDate,
        HomeUpgrades.HISTORY_BY_DATE_SUMMARY,
        done = "History is grouped by day. Undo from the ⋮ menu.",
        nothing = "History is already grouped by day"
    )

    /** Removes the unused demo screens; undoable from version history. */
    fun removeDemoScreens() = applyUpgrade(
        HomeUpgrades::removeDemoScreens,
        HomeUpgrades.DEMO_CLEANUP_SUMMARY,
        done = "Removed the unused demo screens. Undo from the ⋮ menu.",
        nothing = "There are no unused demo screens"
    )

    /** Channels and their new videos on the Collection screen; undoable from version history. */
    fun addChannelFolders() = applyUpgrade(
        HomeUpgrades::channelFolders,
        HomeUpgrades.CHANNEL_FOLDERS_SUMMARY,
        done = "Collections now show their channels. Undo from the ⋮ menu.",
        nothing = "Collections already show their channels"
    )

    /** Search and channel pages from the layout (P8); undoable from version history. */
    fun useLayoutSearchAndChannel() = applyUpgrade(
        SearchAndChannel::upgrade,
        SearchAndChannel.UPGRADE_SUMMARY,
        done = "Search and channel pages now come from your layout. Undo from the ⋮ menu.",
        nothing = "Search and channel pages already come from your layout"
    )

    /** Videos, Shorts and Live chips on the channel page; undoable. */
    fun addChannelTabs() = applyUpgrade(
        SearchAndChannel::channelTabs,
        SearchAndChannel.TABS_UPGRADE_SUMMARY,
        done = "Channel pages now have Videos, Shorts and Live. Undo from the ⋮ menu.",
        nothing = "Channel pages already have these"
    )

    private fun applyUpgrade(
        upgrade: (com.morphix.runtime.definition.Experience) -> com.morphix.runtime.definition.Patch?,
        summary: String,
        done: String,
        nothing: String
    ) {
        viewModelScope.launch {
            val patch = definitionEngine.current?.let(upgrade)
            if (patch == null) {
                _message.value = nothing
                return@launch
            }
            val result = definitionEngine.apply(patch, source = VersionSource.Manual, summary = summary)
            _message.value = when (result) {
                is ApplyResult.Rejected -> "Layout not changed: ${result.errors.first().message}"
                else -> done
            }
        }
    }

    /** Adds the search field above Library History; undoable from version history. */
    fun addHistorySearch() {
        viewModelScope.launch {
            val patch = definitionEngine.current?.let(HomeUpgrades::historySearch)
            if (patch == null) {
                _message.value = "History search is already available"
                return@launch
            }
            val result = definitionEngine.apply(patch, source = VersionSource.Manual, summary = HomeUpgrades.HISTORY_SEARCH_SUMMARY)
            _message.value = when (result) {
                is ApplyResult.Rejected -> "Library not changed: ${result.errors.first().message}"
                else -> "History now has a search field. Undo from the ⋮ menu."
            }
        }
    }

    fun setSponsorBlock(enabled: Boolean) = update { it.copy(sponsorBlock = enabled) }

    fun setDeArrow(enabled: Boolean) = update { it.copy(deArrow = enabled) }

    fun setPictureInPicture(enabled: Boolean) = update { it.copy(pictureInPicture = enabled) }

    fun setHideBarsOnScroll(enabled: Boolean) = update { it.copy(hideBarsOnScroll = enabled) }

    fun setAudioLanguage(language: String?) = update { it.copy(audioLanguage = language) }

    fun setThumbnailQuality(quality: com.morphix.core.model.ThumbnailQuality) = update { it.copy(thumbnailQuality = quality) }

    fun setAiInterestLabels(enabled: Boolean) = update { it.copy(aiInterestLabels = enabled) }

    fun removeInterest(label: String) {
        viewModelScope.launch {
            feedback.muteTopic(label)
            _message.value = "\"$label\" removed from For you"
        }
    }

    fun restoreInterest(label: String) {
        viewModelScope.launch { feedback.unmuteTopic(label) }
    }

    fun showChannelAgain(channelId: String) {
        viewModelScope.launch { feedback.unhideChannel(channelId) }
    }

    fun showVideoAgain(videoId: String) {
        viewModelScope.launch { feedback.restoreVideo(videoId) }
    }

    /** Forgets For you feedback, learned interests and the last feed; history is untouched. */
    fun resetForYou() {
        viewModelScope.launch {
            feedback.clear()
            interestProfile.publish(emptyList())
            relatedCache.clear()
            _message.value = "For you feedback, interests and the last feed were cleared"
        }
    }

    fun clearNotInterested() {
        viewModelScope.launch {
            feedback.clearNotInterested()
            _message.value = "Dismissed videos can appear in For you again"
        }
    }

    /**
     * Theme comes from the Experience Definition (review R3), not from [AppSettings]. The rows
     * write `set_theme` patches with source = manual, so they are versioned and undoable.
     */
    val theme: StateFlow<ThemeSpec> = definitionEngine.state
        .map { it.experience?.theme ?: ThemeSpec() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), definitionEngine.current?.theme ?: ThemeSpec())

    /** Each mode of the definition, and whether it holds right now. */
    val modes: StateFlow<List<ModeRow>> =
        combine(definitionEngine.state.map { it.experience?.modes.orEmpty() }, modeRuntime.active) { all, active ->
            all.map { mode -> ModeRow(mode, active.any { it.id == mode.id }) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setModeEnabled(mode: Mode, enabled: Boolean) {
        viewModelScope.launch {
            val patch = Patch(listOf(PatchOp.SetMode(mode.copy(enabled = enabled))))
            val summary = "${mode.name}: ${if (enabled) "on" else "off"}"
            val result = definitionEngine.apply(patch, source = VersionSource.Manual, summary = summary)
            if (result is ApplyResult.Rejected) _message.value = "Mode not changed: ${result.errors.first().message}"
        }
    }

    /** Video-screen defaults come from the definition (P4), like the theme. */
    val videoScreen: StateFlow<com.morphix.runtime.definition.VideoScreenSpec> = definitionEngine.state
        .map { it.experience?.videoScreen ?: com.morphix.runtime.definition.VideoScreenSpec() }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            definitionEngine.current?.videoScreen ?: com.morphix.runtime.definition.VideoScreenSpec()
        )

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings()
    )

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun setTheme(mode: ThemeMode) {
        val (wire, label) = when (mode) {
            ThemeMode.System -> "system" to "System"
            ThemeMode.Light -> "light" to "Light"
            ThemeMode.Dark -> "dark" to "Dark"
        }
        applyTheme(buildJsonObject { put("mode", wire) }, "Theme: $label")
    }

    /** Sets the app's colours from one of [Palette]: a validated, undoable theme change. */
    fun setPalette(palette: Palette) {
        val changes = buildJsonObject {
            put("dynamicColor", palette.dynamic)
            palette.seed?.let { put("seedColor", it) }
            put("colorStyle", palette.style)
        }
        applyTheme(changes, "Colours: ${palette.label}")
    }

    fun setDynamicColor(enabled: Boolean) =
        applyTheme(buildJsonObject { put("dynamicColor", enabled) }, if (enabled) "Dynamic colour on" else "Dynamic colour off")

    private fun applyTheme(changes: JsonObject, summary: String) {
        viewModelScope.launch {
            val result = definitionEngine.apply(
                Patch(listOf(PatchOp.SetTheme(changes))),
                source = VersionSource.Manual,
                summary = summary
            )
            if (result is ApplyResult.Rejected) {
                _message.value = "Theme not changed: ${result.errors.first().message}"
            }
        }
    }

    fun setWifiQuality(quality: VideoQuality) = update { it.copy(wifiQuality = quality) }

    fun setMobileQuality(quality: VideoQuality) = update { it.copy(mobileQuality = quality) }

    fun setBackgroundPlayback(enabled: Boolean) = update { it.copy(backgroundPlayback = enabled) }

    fun setAutoplayNext(enabled: Boolean) = update { it.copy(autoplayNext = enabled) }

    fun setPauseHistory(enabled: Boolean) = update { it.copy(pauseHistory = enabled) }

    fun setPauseLearning(enabled: Boolean) = update { it.pauseLearning(enabled, System.currentTimeMillis()) }

    fun setDefaultSpeed(speed: Float) {
        viewModelScope.launch {
            val result = definitionEngine.apply(
                Patch(
                    listOf(
                        PatchOp.SetVideoScreen(
                            buildJsonObject {
                                put(
                                    "player",
                                    buildJsonObject { put("defaultSpeed", speed) }
                                )
                            }
                        )
                    )
                ),
                source = VersionSource.Manual,
                summary = "Default speed ${speed}x"
            )
            if (result is ApplyResult.Rejected) {
                _message.value = "Speed not changed: ${result.errors.first().message}"
            }
        }
    }

    fun clearFeedCache() {
        viewModelScope.launch {
            feedRepository.clearCache()
            _message.value = "Feed cache cleared"
        }
    }

    fun importSubscriptions(uri: Uri) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val result = runCatching { subscriptions.importFrom(uri) }
            _busy.value = false
            _message.value = result.fold(
                onSuccess = { describeImport(it) },
                onFailure = { "Import failed: ${it.message ?: "unreadable file"}" }
            )
        }
    }

    fun exportSubscriptions(uri: Uri) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val result = runCatching { subscriptions.exportTo(uri) }
            _busy.value = false
            _message.value = result.fold(
                onSuccess = { "Exported $it subscriptions" },
                onFailure = { "Export failed: ${it.message ?: "could not write file"}" }
            )
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            history.clear()
            // What the recommender learned from those videos goes with them.
            relatedCache.clear()
            interestProfile.publish(emptyList())
            _message.value = "Watch history cleared"
        }
    }

    private fun describeImport(result: ImportResult): String = buildString {
        append("Imported ${result.imported}")
        if (result.skipped > 0) append(", skipped ${result.skipped}")
        if (result.failed > 0) append(", ${result.failed} invalid")
        result.errors.firstOrNull()?.let { append(". $it") }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            searchHistory.clear()
            _message.value = "Search history cleared"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }
}

data class UsageSettings(val enabled: Boolean = false, val suggestions: List<Suggestion> = emptyList())

/** P9d: whether the tile may read what the YouTube app is playing. */
data class HandoffSettings(val notificationAccess: Boolean = false)

private data class LayoutOffers(
    val home: Boolean,
    val historyByDate: Boolean,
    val demoCleanup: Boolean,
    val searchAndChannel: Boolean,
    val channelTabs: Boolean,
    val channelFolders: Boolean
)

data class ForYouSettings(
    /** The saved Home still has the old Latest/Trending layout. */
    val homeUpgradeAvailable: Boolean = false,
    /** Library History has no day headings yet. */
    val historyByDateAvailable: Boolean = false,
    /** The saved layout still has the demo Tutorials / Learning tracks screens, unreached. */
    val demoCleanupAvailable: Boolean = false,
    /** The saved layout has no search and channel screens; the native ones are used. */
    val searchAndChannelAvailable: Boolean = false,
    /** The saved channel page lists videos only, without Shorts and Live. */
    val channelTabsAvailable: Boolean = false,
    /** The Collection screen does not show the channels of a folder yet. */
    val channelFoldersAvailable: Boolean = false,
    val aiLabels: Boolean = true,
    val pauseHistory: Boolean = false,
    val pauseLearning: Boolean = false,
    val interests: List<Interest> = emptyList(),
    val removedTopics: List<String> = emptyList(),
    /** The Takeout import feeding For you, when there is one. */
    val imported: ImportedBatch? = null,
    /** Channel id to name. */
    val hiddenChannels: List<Pair<String, String>> = emptyList(),
    /** Video id to title, for the reversible hidden list. */
    val hiddenVideos: List<Pair<String, String>> = emptyList()
)

/**
 * The colour choices in Settings. "Black and red" is the video-app look: neutral greys and black
 * with a red accent (a shade deeper than YouTube's), the stock theme of a fresh install.
 */
enum class Palette(val label: String, val seed: String?, val style: String, val dynamic: Boolean) {
    BlackRed("Black and red", com.morphix.runtime.definition.STOCK_ACCENT, "contrast", false),
    BlackBlue("Black and blue", "#3EA6FF", "contrast", false),
    Teal("Teal", "#00897B", "tonal", false),
    Wallpaper("Wallpaper colours", null, "tonal", true);

    companion object {
        /** The choice a theme matches, or null for one set some other way (the Assistant). */
        fun of(theme: com.morphix.runtime.definition.ThemeSpec): Palette? = entries.firstOrNull { palette ->
            if (palette.dynamic) {
                theme.dynamicColor
            } else {
                !theme.dynamicColor && theme.seedColor.equals(palette.seed, ignoreCase = true) &&
                    theme.colorStyle.name.equals(palette.style, ignoreCase = true)
            }
        }
    }
}

/** The Backup section: [savedAt] is the automatic copy's time, null when there is none yet. */
data class BackupUi(val savedAt: Long? = null, val loaded: Boolean = false)

data class PendingRestore(val uri: Uri, val createdAt: Long)
