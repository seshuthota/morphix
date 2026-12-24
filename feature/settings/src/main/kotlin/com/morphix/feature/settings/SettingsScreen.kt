package com.morphix.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.ThemeMode
import com.morphix.core.model.VideoQuality
import com.morphix.runtime.definition.ModeText

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenDebug: (() -> Unit)? = null,
    onOpenExperienceDebug: (() -> Unit)? = null,
    onOpenWorkflowRuns: (() -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    /** Opens the Assistant's model settings; null hides the row. */
    onOpenAssistantModel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val videoScreen by viewModel.videoScreen.collectAsStateWithLifecycle()
    val modes by viewModel.modes.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val forYou by viewModel.forYou.collectAsStateWithLifecycle()
    val historyPreview by viewModel.historyPreview.collectAsStateWithLifecycle()
    val handoff by viewModel.handoff.collectAsStateWithLifecycle()
    val undoMessage by viewModel.undoMessage.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val segmentModel by viewModel.segmentModel.collectAsStateWithLifecycle()
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    val pendingRestore by viewModel.pendingRestore.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refreshHandoff()
        viewModel.refreshBackup()
    }
    val saveBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(com.morphix.data.local.backup.AppBackup.MIME)
    ) { uri -> uri?.let(viewModel::saveBackup) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::checkRestore) }
    pendingRestore?.let { pending ->
        RestoreConfirmDialog(
            createdAt = pending.createdAt,
            onConfirm = viewModel::confirmRestore,
            onDismiss = viewModel::cancelRestore
        )
    }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmResetForYou by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            result.data?.data?.let(viewModel::importSubscriptions)
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(viewModel::exportSubscriptions) }
    val historyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) viewModel.previewHistory(uris) }

    LaunchedEffect(message) {
        message?.let {
            viewModel.consumeMessage()
            snackbar.showSnackbar(it)
        }
    }

    LaunchedEffect(undoMessage) {
        undoMessage?.let {
            viewModel.consumeUndoMessage()
            val result = snackbar.showSnackbar(it, actionLabel = "Undo", withDismissAction = true)
            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                viewModel.undoLastAction()
            } else {
                viewModel.dismissUndo()
            }
        }
    }

    historyPreview?.let { summary ->
        AlertDialog(
            onDismissRequest = viewModel::cancelHistoryImport,
            title = { Text("Import YouTube history?") },
            text = {
                Column {
                    Text(
                        "${summary.watches} watches of ${summary.videos} videos, " +
                            "from ${summary.channels} channels" +
                            (if (summary.saved > 0) ", and ${summary.saved} saved in playlists" else "") +
                            "."
                    )
                    if (summary.rewatches > 0) {
                        Text("${summary.rewatches} videos were watched more than once.")
                    }
                    if (summary.searches > 0) {
                        Text("${summary.searches} searches add interest words.")
                    }
                    if (summary.musicSkipped > 0) {
                        Text("${summary.musicSkipped} YouTube Music entries are left out.")
                    }
                    if (summary.removedTitles > 0) {
                        Text("${summary.removedTitles} videos are no longer on YouTube; they still count as watched.")
                    }
                    if (summary.failures > 0) {
                        Text("${summary.failures} entries could not be read.")
                    }
                    summary.errors.firstOrNull()?.let { Text(it) }
                    Text("This shapes For you only. Nothing is uploaded, and History is not changed.")
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::applyHistoryImport) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelHistoryImport) { Text("Cancel") }
            }
        )
    }

    SettingsContent(
        settings = settings,
        themeMode = when (theme.mode) {
            com.morphix.runtime.definition.ThemeMode.System -> ThemeMode.System
            com.morphix.runtime.definition.ThemeMode.Light -> ThemeMode.Light
            com.morphix.runtime.definition.ThemeMode.Dark -> ThemeMode.Dark
        },
        dynamicColor = theme.dynamicColor,
        palette = Palette.of(theme),
        onPalette = viewModel::setPalette,
        snackbar = snackbar,
        onBack = onBack,
        onTheme = viewModel::setTheme,
        onDynamicColor = viewModel::setDynamicColor,
        onWifiQuality = viewModel::setWifiQuality,
        onMobileQuality = viewModel::setMobileQuality,
        onSpeed = viewModel::setDefaultSpeed,
        defaultSpeed = videoScreen.player.defaultSpeed,
        modes = modes,
        onModeEnabled = viewModel::setModeEnabled,
        onBackgroundPlayback = viewModel::setBackgroundPlayback,
        onAutoplayNext = viewModel::setAutoplayNext,
        onClearFeed = viewModel::clearFeedCache,
        onClearSearch = viewModel::clearSearchHistory,
        onClearHistory = { confirmClearHistory = true },
        onImport = {
            importLauncher.launch(
                android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(
                        android.content.Intent.EXTRA_MIME_TYPES,
                        arrayOf("application/json", "text/csv", "text/comma-separated-values", "text/plain")
                    )
                    putExtra(
                        android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        "content://com.android.externalstorage.documents/document/primary%3ADownload".toUri()
                    )
                }
            )
        },
        onExport = { exportLauncher.launch("morphix-subscriptions.json") },
        onImportHistory = { historyLauncher.launch(arrayOf("*/*")) },
        onForgetImported = viewModel::forgetImportedHistory,
        handoffAccess = handoff.notificationAccess,
        onNotificationAccess = {
            val intent = android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        },
        busy = busy,
        onOpenDebug = onOpenDebug,
        onOpenExperienceDebug = onOpenExperienceDebug,
        onOpenWorkflowRuns = onOpenWorkflowRuns,
        onOpenDownloads = onOpenDownloads,
        onOpenAssistantModel = onOpenAssistantModel,
        onSponsorBlock = viewModel::setSponsorBlock,
        onDeArrow = viewModel::setDeArrow,
        onPictureInPicture = viewModel::setPictureInPicture,
        onHideBarsOnScroll = viewModel::setHideBarsOnScroll,
        onThumbnailQuality = viewModel::setThumbnailQuality,
        onAudioLanguage = viewModel::setAudioLanguage,
        segmentModel = segmentModel,
        onDetectSegments = viewModel::setDetectSegments,
        onAutoSkipSegments = viewModel::setAutoSkipSegments,
        onDeleteSegmentModel = viewModel::deleteSegmentModel,
        modifier = modifier,
        menu = menu,
        backup = {
            BackupSection(
                state = backup,
                busy = busy,
                onBackUpNow = viewModel::backUpNow,
                onSaveCopy = { saveBackupLauncher.launch("morphix-backup.zip") },
                onRestore = { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
            )
        },
        forYou = {
            ForYouSection(
                state = forYou,
                onAiLabels = viewModel::setAiInterestLabels,
                onPauseHistory = viewModel::setPauseHistory,
                onPauseLearning = viewModel::setPauseLearning,
                onRemoveInterest = viewModel::removeInterest,
                onRestoreInterest = viewModel::restoreInterest,
                onShowChannel = viewModel::showChannelAgain,
                onShowVideo = viewModel::showVideoAgain,
                onAddHistorySearch = viewModel::addHistorySearch,
                onAddYourTaste = viewModel::addYourTaste,
                onResetForYou = { confirmResetForYou = true },
                onImportHistory = { historyLauncher.launch(arrayOf("*/*")) },
                onForgetImported = viewModel::forgetImportedHistory,
                onClearNotInterested = viewModel::clearNotInterested,
                onUpgradeHome = viewModel::upgradeHome,
                onGroupHistoryByDate = viewModel::groupHistoryByDate,
                onRemoveDemoScreens = viewModel::removeDemoScreens,
                onAddChannelFolders = viewModel::addChannelFolders,
                onUseLayoutSearchAndChannel = viewModel::useLayoutSearchAndChannel,
                onAddBrowse = viewModel::addBrowse
            )
            SuggestionsSection(
                state = suggestions,
                onEnabled = viewModel::setUsageSuggestions,
                onApply = viewModel::applySuggestion,
                onDismiss = viewModel::dismissSuggestion
            )
        }
    )

    if (confirmResetForYou) {
        AlertDialog(
            onDismissRequest = { confirmResetForYou = false },
            title = { Text("Reset For you?") },
            text = {
                Text(
                    "Dismissed videos, hidden channels, removed interests and the last feed are forgotten. " +
                        "Your watch history, collections and subscriptions are not touched."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.resetForYou()
                        confirmResetForYou = false
                    }
                ) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmResetForYou = false }) { Text("Cancel") } }
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("Clear watch history?") },
            text = {
                Text(
                    "Progress and completion for every video will be removed. Collections and " +
                        "subscriptions are kept. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearHistory = false
                        viewModel.clearWatchHistory()
                    }
                ) { Text("Clear history") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    settings: com.morphix.core.model.AppSettings,
    /** From the Experience Definition, not [settings] (review R3). */
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    palette: Palette? = null,
    onPalette: (Palette) -> Unit = {},
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onDynamicColor: (Boolean) -> Unit,
    onWifiQuality: (VideoQuality) -> Unit,
    onMobileQuality: (VideoQuality) -> Unit,
    onSpeed: (Float) -> Unit,
    defaultSpeed: Float,
    modes: List<ModeRow> = emptyList(),
    onModeEnabled: (com.morphix.runtime.definition.Mode, Boolean) -> Unit = { _, _ -> },
    onBackgroundPlayback: (Boolean) -> Unit,
    onAutoplayNext: (Boolean) -> Unit,
    onClearFeed: () -> Unit,
    onClearSearch: () -> Unit,
    onClearHistory: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onImportHistory: () -> Unit = {},
    onForgetImported: () -> Unit = {},
    handoffAccess: Boolean = false,
    onNotificationAccess: () -> Unit = {},
    busy: Boolean = false,
    onOpenDebug: (() -> Unit)? = null,
    onOpenExperienceDebug: (() -> Unit)? = null,
    onOpenWorkflowRuns: (() -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    onOpenAssistantModel: (() -> Unit)? = null,
    onSponsorBlock: (Boolean) -> Unit = {},
    onDeArrow: (Boolean) -> Unit = {},
    onPictureInPicture: (Boolean) -> Unit = {},
    onHideBarsOnScroll: (Boolean) -> Unit = {},
    onThumbnailQuality: (com.morphix.core.model.ThumbnailQuality) -> Unit = {},
    onAudioLanguage: (String?) -> Unit = {},
    segmentModel: com.morphix.media.SegmentModelState = com.morphix.media.SegmentModelState.Missing,
    onDetectSegments: (Boolean) -> Unit = {},
    onAutoSkipSegments: (Boolean) -> Unit = {},
    onDeleteSegmentModel: () -> Unit = {},
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
    forYou: @Composable () -> Unit = {},
    backup: @Composable () -> Unit = {}
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { menu() }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            if (onOpenAssistantModel != null) {
                SettingsSection("Assistant")
                ListItem(
                    headlineContent = { Text("AI model") },
                    supportingContent = { Text("The provider, model and key the Assistant uses") },
                    modifier = Modifier.clickable(onClick = onOpenAssistantModel).testTag("settings-assistant-model")
                )
                HorizontalDivider()
            }
            SettingsSection("Appearance")
            ChoiceRow(
                title = "Theme",
                value = when (themeMode) {
                    ThemeMode.System -> "System"
                    ThemeMode.Light -> "Light"
                    ThemeMode.Dark -> "Dark"
                },
                options = listOf("System", "Light", "Dark"),
                onSelect = { index ->
                    onTheme(
                        when (index) {
                            1 -> ThemeMode.Light
                            2 -> ThemeMode.Dark
                            else -> ThemeMode.System
                        }
                    )
                }
            )
            ChoiceRow(
                title = "Colours",
                value = palette?.label ?: "Custom",
                options = Palette.entries.map { it.label },
                onSelect = { onPalette(Palette.entries[it]) }
            )
            SwitchRow(
                title = "Hide bars while scrolling",
                subtitle = "Scrolling down hides the title and tabs at the top; scrolling up brings them back",
                checked = settings.hideBarsOnScroll,
                onCheckedChange = onHideBarsOnScroll
            )
            ChoiceRow(
                title = "Thumbnail quality",
                value = thumbnailLabel(settings.thumbnailQuality),
                options = com.morphix.core.model.ThumbnailQuality.entries.map(::thumbnailLabel),
                onSelect = { onThumbnailQuality(com.morphix.core.model.ThumbnailQuality.entries[it]) }
            )

            HorizontalDivider()
            SettingsSection("Playback")
            ChoiceRow(
                title = "Default quality on Wi-Fi",
                value = qualityLabel(settings.wifiQuality),
                options = VideoQuality.entries.map(::qualityLabel),
                onSelect = { onWifiQuality(VideoQuality.entries[it]) }
            )
            ChoiceRow(
                title = "Default quality on mobile",
                value = qualityLabel(settings.mobileQuality),
                options = VideoQuality.entries.map(::qualityLabel),
                onSelect = { onMobileQuality(VideoQuality.entries[it]) }
            )
            val audioLanguages = remember { audioLanguageChoices() }
            ChoiceRow(
                title = "Audio language",
                value = audioLanguages.firstOrNull { it.second == settings.audioLanguage }?.first
                    ?: settings.audioLanguage?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.ENGLISH) }
                    ?: "Original",
                options = audioLanguages.map { it.first },
                onSelect = { onAudioLanguage(audioLanguages[it].second) }
            )
            ChoiceRow(
                title = "Default speed",
                value = Formatters.formatSpeed(defaultSpeed),
                options = SPEEDS.map(Formatters::formatSpeed),
                onSelect = { onSpeed(SPEEDS[it]) }
            )
            SwitchRow(
                title = "Background playback",
                subtitle = "Keep audio playing when the app is in the background",
                checked = settings.backgroundPlayback,
                onCheckedChange = onBackgroundPlayback
            )
            SwitchRow(
                title = "Autoplay next",
                subtitle = "When a video ends, play the next one in its collection, or a related video",
                checked = settings.autoplayNext,
                onCheckedChange = onAutoplayNext
            )
            SwitchRow(
                title = "Picture in picture",
                subtitle = "Shrink a playing video when you leave the app",
                checked = settings.pictureInPicture,
                onCheckedChange = onPictureInPicture
            )

            HorizontalDivider()
            SettingsSection("YouTube app")
            ListItem(
                headlineContent = { Text("Continue in Morphix") },
                supportingContent = {
                    Text(
                        if (handoffAccess) {
                            "Add the \"Continue in Morphix\" tile from the Quick Settings editor. It reads " +
                                "what YouTube is playing and opens the same video here, at the same spot."
                        } else {
                            "Notification access lets the Quick Settings tile read what YouTube is playing, " +
                                "so it can continue the video here. It reads only the active media session; " +
                                "nothing is sent anywhere."
                        }
                    )
                },
                trailingContent = {
                    TextButton(onClick = onNotificationAccess) {
                        Text(if (handoffAccess) "Allowed" else "Allow")
                    }
                },
                modifier = Modifier.testTag("handoff-access")
            )

            HorizontalDivider()
            SettingsSection("Community")
            SwitchRow(
                title = "Skip sponsors",
                subtitle = "Uses the read-only SponsorBlock database (sponsor.ajay.app). Nothing is submitted.",
                checked = settings.sponsorBlock,
                onCheckedChange = onSponsorBlock
            )
            SwitchRow(
                title = "Find segments on this phone",
                subtitle = when (segmentModel) {
                    com.morphix.media.SegmentModelState.Missing ->
                        "Where SponsorBlock has nothing, a model reads the English captions for sponsor reads, " +
                            "self-promotion and subscribe reminders. Turning this on downloads 62 MB."

                    is com.morphix.media.SegmentModelState.Downloading ->
                        "Downloading the model… ${(segmentModel.fraction * 100).toInt()}%"

                    com.morphix.media.SegmentModelState.Ready ->
                        "Where SponsorBlock has nothing, the model reads the English captions on this phone. " +
                            "Its finds show slightly fainter on the timeline."

                    is com.morphix.media.SegmentModelState.Failed ->
                        "The download failed (${segmentModel.message}). Turn this on again to retry."
                },
                checked = settings.detectSegments,
                onCheckedChange = onDetectSegments
            )
            if (segmentModel == com.morphix.media.SegmentModelState.Ready) {
                ListItem(
                    headlineContent = { Text("Remove the model") },
                    supportingContent = { Text("Frees 62 MB and turns on-device finding off") },
                    modifier = Modifier.clickable(onClick = onDeleteSegmentModel)
                )
            }
            SwitchRow(
                title = "Skip automatically",
                subtitle = "Jump over marked segments. When off, a Skip button appears while one plays.",
                checked = settings.autoSkipSegments,
                onCheckedChange = onAutoSkipSegments
            )
            SwitchRow(
                title = "Community titles and thumbnails",
                subtitle = "DeArrow submissions, credited to their contributors. Off by default.",
                checked = settings.deArrow,
                onCheckedChange = onDeArrow
            )

            HorizontalDivider()
            SettingsSection("Subscriptions")
            ListItem(
                headlineContent = { Text("Import subscriptions") },
                supportingContent = { Text("NewPipe JSON or YouTube Takeout CSV") },
                trailingContent = {
                    TextButton(onClick = onImport, enabled = !busy) { Text("Import") }
                }
            )
            ListItem(
                headlineContent = { Text("Export subscriptions") },
                supportingContent = { Text("Write a NewPipe-compatible JSON file") },
                trailingContent = {
                    TextButton(onClick = onExport, enabled = !busy) { Text("Export") }
                }
            )

            HorizontalDivider()
            forYou()

            HorizontalDivider()
            backup()

            HorizontalDivider()
            SettingsSection("Data")
            ListItem(
                headlineContent = { Text("Clear watch history") },
                supportingContent = { Text("Progress and completion are removed; collections are kept") },
                trailingContent = {
                    TextButton(onClick = onClearHistory) { Text("Clear") }
                }
            )
            ListItem(
                headlineContent = { Text("Clear feed cache") },
                supportingContent = { Text("Force every subscribed channel to be fetched again") },
                trailingContent = {
                    TextButton(onClick = onClearFeed) { Text("Clear") }
                }
            )
            ListItem(
                headlineContent = { Text("Clear search history") },
                trailingContent = {
                    TextButton(onClick = onClearSearch) { Text("Clear") }
                }
            )
            if (onOpenDownloads != null) {
                ListItem(
                    headlineContent = { Text("Downloads") },
                    supportingContent = { Text("Videos saved for offline playback") },
                    modifier = Modifier.clickable(onClick = onOpenDownloads).testTag("settings-downloads")
                )
            }
            if (modes.isNotEmpty()) {
                HorizontalDivider()
                SettingsSection("Modes")
                modes.forEach { row ->
                    SwitchRow(
                        title = row.mode.name,
                        subtitle = ModeText.moment(row.mode.moment) + if (row.active) " · on now" else "",
                        checked = row.mode.enabled,
                        onCheckedChange = { onModeEnabled(row.mode, it) },
                    )
                }
            }
            HorizontalDivider()
            SettingsSection("Workflows")
            if (onOpenWorkflowRuns != null) {
                ListItem(
                    headlineContent = { Text("Workflow runs") },
                    supportingContent = { Text("What ran, what was skipped and why") },
                    modifier = Modifier.clickable(onClick = onOpenWorkflowRuns).testTag("settings-workflow-runs")
                )
            }
            if (onOpenDebug != null) {
                ListItem(
                    headlineContent = { Text("Capability API debug") },
                    supportingContent = {
                        Text("Query every source and watch the live event tail")
                    },
                    modifier = Modifier.clickable(onClick = onOpenDebug)
                )
            }
            if (onOpenExperienceDebug != null) {
                ListItem(
                    headlineContent = { Text("Experience debug") },
                    supportingContent = {
                        Text("Apply definition patches, undo, reset, version history")
                    },
                    modifier = Modifier.clickable(onClick = onOpenExperienceDebug)
                )
            }
            Text(
                text = "Morphix 0.1.0 · Data from YouTube via NewPipe Extractor",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Composable
internal fun ForYouSection(
    state: ForYouSettings,
    onAiLabels: (Boolean) -> Unit,
    onPauseHistory: (Boolean) -> Unit,
    onPauseLearning: (Boolean) -> Unit,
    onRemoveInterest: (String) -> Unit,
    onRestoreInterest: (String) -> Unit,
    onShowChannel: (String) -> Unit,
    onShowVideo: (String) -> Unit,
    onAddHistorySearch: () -> Unit,
    onAddYourTaste: () -> Unit,
    onResetForYou: () -> Unit,
    onClearNotInterested: () -> Unit,
    onImportHistory: () -> Unit = {},
    onForgetImported: () -> Unit = {},
    onUpgradeHome: () -> Unit = {},
    onGroupHistoryByDate: () -> Unit = {},
    onRemoveDemoScreens: () -> Unit = {},
    onAddChannelFolders: () -> Unit = {},
    onUseLayoutSearchAndChannel: () -> Unit = {},
    onAddBrowse: () -> Unit = {}
) {
    SettingsSection("For you")
    ListItem(
        headlineContent = { Text(if (state.imported == null) "Start from your YouTube history" else "YouTube history") },
        supportingContent = {
            Text(
                state.imported?.let { batch ->
                    val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                        .format(java.util.Date(batch.importedAt))
                    "Imported $date: ${batch.watches} watches from ${batch.channels} channels" +
                        (if (batch.saved > 0) ", ${batch.saved} saved in playlists" else "") +
                        ". For you starts from them and History is not changed."
                } ?: "Import a Google Takeout export (the zip, or the files in it): watch history, playlists " +
                    "and searches. The file is read on this phone; nothing is uploaded."
            )
        },
        trailingContent = {
            TextButton(onClick = onImportHistory) {
                Text(if (state.imported == null) "Import" else "Replace")
            }
        },
        modifier = Modifier.testTag("import-history")
    )
    if (state.imported != null) {
        ListItem(
            headlineContent = { Text("Forget imported history") },
            supportingContent = {
                Text("For you keeps what you watched in Morphix; the imported videos and searches are deleted.")
            },
            trailingContent = { TextButton(onClick = onForgetImported) { Text("Forget") } },
            modifier = Modifier.testTag("forget-imported")
        )
    }
    if (state.homeUpgradeAvailable) {
        ListItem(
            headlineContent = { Text("Make For you Home's main feed") },
            supportingContent = {
                Text(
                    "Replaces Latest and Trending on Home with the endless For you feed. Your other changes stay; undo from the ⋮ menu."
                )
            },
            trailingContent = { TextButton(onClick = onUpgradeHome) { Text("Apply") } },
            modifier = Modifier.testTag("for-you-home-upgrade")
        )
    }
    SwitchRow(
        title = "Pause watch history",
        subtitle = "Nothing new is saved to History or as a resume point until you turn this back on.",
        checked = state.pauseHistory,
        onCheckedChange = onPauseHistory
    )
    SwitchRow(
        title = "Pause learning",
        subtitle = "For you keeps what it already knows, but stops naming new interests and learning from new watches.",
        checked = state.pauseLearning,
        onCheckedChange = onPauseLearning
    )
    SwitchRow(
        title = "Name my interests with AI",
        subtitle = "Sends the titles, channels and tags of videos you watch most to the Assistant's " +
            "model to name topics. Needs a model set up in the Assistant.",
        checked = state.aiLabels,
        onCheckedChange = onAiLabels
    )
    Text(
        text = "Your interests",
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp)
    )
    if (state.interests.isEmpty()) {
        Text(
            text = "Shown after For you has been built from a few watched videos.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
    state.interests.forEach { interest ->
        ListItem(
            headlineContent = { Text(interest.label.replaceFirstChar { it.uppercase() }) },
            supportingContent = {
                Text(
                    when (interest.source) {
                        com.morphix.data.local.InterestSource.Watching ->
                            "${(interest.share * 100).toInt().coerceAtLeast(1)}% of recent watching"

                        com.morphix.data.local.InterestSource.Imported ->
                            "From your YouTube history"
                    }
                )
            },
            trailingContent = { TextButton(onClick = { onRemoveInterest(interest.label) }) { Text("Remove") } },
            modifier = Modifier.testTag("interest-${interest.label}")
        )
    }
    state.removedTopics.forEach { topic ->
        ListItem(
            headlineContent = { Text(topic) },
            supportingContent = { Text("Removed: no longer shapes For you") },
            trailingContent = { TextButton(onClick = { onRestoreInterest(topic) }) { Text("Restore") } }
        )
    }
    if (state.hiddenChannels.isNotEmpty()) {
        Text(
            text = "Channels you don't want recommended",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp)
        )
        state.hiddenChannels.forEach { (id, name) ->
            ListItem(
                headlineContent = { Text(name) },
                trailingContent = { TextButton(onClick = { onShowChannel(id) }) { Text("Show again") } }
            )
        }
    }
    if (state.hiddenVideos.isNotEmpty()) {
        Text(
            text = "Videos marked Not interested",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp)
        )
        state.hiddenVideos.forEach { (id, title) ->
            ListItem(
                headlineContent = { Text(title, maxLines = 1) },
                supportingContent = { Text("Hidden from For you") },
                trailingContent = { TextButton(onClick = { onShowVideo(id) }) { Text("Show again") } }
            )
        }
        ListItem(
            headlineContent = { Text("Show all ${state.hiddenVideos.size} again") },
            trailingContent = { TextButton(onClick = onClearNotInterested) { Text("Clear") } }
        )
    }
    if (state.historyByDateAvailable) {
        ListItem(
            headlineContent = { Text("Group history by day") },
            supportingContent = { Text("Adds Today, Yesterday and date headings to the Library History list.") },
            trailingContent = { TextButton(onClick = onGroupHistoryByDate) { Text("Add") } }
        )
    }
    if (state.searchAndChannelAvailable) {
        ListItem(
            headlineContent = { Text("Customisable search and channel pages") },
            supportingContent = {
                Text("Search and channel pages become part of your layout, so the Assistant can change them. Undo from the ⋮ menu.")
            },
            trailingContent = { TextButton(onClick = onUseLayoutSearchAndChannel) { Text("Use") } },
            modifier = Modifier.testTag("search-channel-upgrade")
        )
    }
    if (state.browseAvailable) {
        ListItem(
            headlineContent = { Text("Search filters, playlists, Shorts and Live") },
            supportingContent = {
                Text("Adds filters and playlists to search, and Shorts, Live and playlists to channel pages. Undo from the ⋮ menu.")
            },
            trailingContent = { TextButton(onClick = onAddBrowse) { Text("Add") } },
            modifier = Modifier.testTag("browse-upgrade")
        )
    }
    if (state.channelFoldersAvailable) {
        ListItem(
            headlineContent = { Text("Channel folders") },
            supportingContent = {
                Text("A collection that holds channels shows them and their new videos. Undo from the ⋮ menu.")
            },
            trailingContent = { TextButton(onClick = onAddChannelFolders) { Text("Add") } },
            modifier = Modifier.testTag("channel-folders-upgrade")
        )
    }
    if (state.demoCleanupAvailable) {
        ListItem(
            headlineContent = { Text("Remove unused demo screens") },
            supportingContent = {
                Text("The early Tutorials and Learning tracks screens have no tab any more. Undo from the ⋮ menu.")
            },
            trailingContent = { TextButton(onClick = onRemoveDemoScreens) { Text("Remove") } }
        )
    }
    ListItem(
        headlineContent = { Text("Search your history") },
        supportingContent = { Text("Adds a search field above the Library History list.") },
        trailingContent = { TextButton(onClick = onAddHistorySearch) { Text("Add") } }
    )
    ListItem(
        headlineContent = { Text("Show hidden videos and channels") },
        supportingContent = { Text("Adds a Your taste tab to Library with Show again actions.") },
        trailingContent = { TextButton(onClick = onAddYourTaste) { Text("Add") } }
    )
    ListItem(
        headlineContent = { Text("Reset For you") },
        supportingContent = {
            Text("Forgets dismissed videos, hidden channels, removed interests and the last feed. Your history and subscriptions stay.")
        },
        trailingContent = { TextButton(onClick = onResetForYou) { Text("Reset") } }
    )
}

/** Opt-in layout suggestions from on-device usage (P7). Nothing changes until Apply. */
@Composable
internal fun SuggestionsSection(
    state: UsageSettings,
    onEnabled: (Boolean) -> Unit,
    onApply: (String) -> Unit,
    onDismiss: (String) -> Unit
) {
    SettingsSection("Suggestions")
    SwitchRow(
        title = "Suggest changes from how I use the app",
        subtitle = "Keeps a small log on this phone of which sections you open and what you search, " +
            "to suggest layout changes. Nothing is sent anywhere. Turning this off deletes the log.",
        checked = state.enabled,
        onCheckedChange = onEnabled
    )
    if (state.enabled && state.suggestions.isEmpty()) {
        Text(
            text = "No suggestions yet. They appear after a week or so of use.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
    state.suggestions.forEach { suggestion ->
        ListItem(
            headlineContent = { Text(suggestion.title) },
            supportingContent = { Text(suggestion.reason) },
            trailingContent = {
                Row {
                    TextButton(onClick = { onDismiss(suggestion.id) }) { Text("Not now") }
                    TextButton(onClick = { onApply(suggestion.id) }) { Text("Apply") }
                }
            },
            modifier = Modifier.testTag("suggestion-${suggestion.id}")
        )
    }
}

@Composable
internal fun SettingsSection(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    // The whole row is the switch, as in Android's own settings: tapping the label toggles it too.
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

@Composable
private fun ChoiceRow(title: String, value: String, options: List<String>, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(title) },
            trailingContent = {
                Box {
                    TextButton(onClick = { expanded = true }) { Text(value) }
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        options.forEachIndexed { index, option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    expanded = false
                                    onSelect(index)
                                }
                            )
                        }
                    }
                }
            }
        )
    }
}

private fun qualityLabel(quality: VideoQuality): String = when (quality) {
    VideoQuality.Auto -> "Auto"
    VideoQuality.P1080 -> "1080p"
    VideoQuality.P720 -> "720p"
    VideoQuality.P480 -> "480p"
    VideoQuality.P360 -> "360p"
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** Auto: sharp on Wi-Fi and fast mobile data, medium on slow data. */
private fun thumbnailLabel(quality: com.morphix.core.model.ThumbnailQuality): String = when (quality) {
    com.morphix.core.model.ThumbnailQuality.Auto -> "Auto"
    com.morphix.core.model.ThumbnailQuality.High -> "High"
    com.morphix.core.model.ThumbnailQuality.DataSaver -> "Data saver"
}

/**
 * Audio language choices for videos with several tracks: each video's original, English, and the
 * phone's own language when that is not English.
 */
private fun audioLanguageChoices(): List<Pair<String, String?>> {
    val device = java.util.Locale.getDefault()
    return buildList {
        add("Original" to null)
        add("English" to "en")
        if (device.language.isNotBlank() && device.language != "en") {
            add(device.getDisplayLanguage(java.util.Locale.ENGLISH) to device.language)
        }
    }
}
