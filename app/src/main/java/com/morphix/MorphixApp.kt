package com.morphix

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigation3.ui.defaultTransitionSpec
import com.morphix.agent.PathRequests
import com.morphix.assistant.AssistantSheet
import com.morphix.assistant.AssistantViewModel
import com.morphix.assistant.ChangeStatus
import com.morphix.core.api.Action
import com.morphix.core.api.AppEvent
import com.morphix.core.api.Row
import com.morphix.core.api.UiCommand
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.designsystem.ThemeProps
import com.morphix.core.model.ParsedLink
import com.morphix.debug.DebugScreen
import com.morphix.debug.ExperienceDebugScreen
import com.morphix.downloads.DownloadsScreen
import com.morphix.feature.channel.ChannelScreen
import com.morphix.feature.channel.PlaylistScreen
import com.morphix.feature.search.SearchScreen
import com.morphix.feature.settings.SettingsScreen
import com.morphix.feature.video.FloatingMiniPlayer
import com.morphix.feature.video.PictureInPictureVideo
import com.morphix.feature.video.VideoScreen
import com.morphix.feature.video.rememberInPictureInPicture
import com.morphix.layouts.LayoutsSheet
import com.morphix.layouts.LayoutsViewModel
import com.morphix.navigation.ChannelDestination
import com.morphix.navigation.DebugDestination
import com.morphix.navigation.DownloadsDestination
import com.morphix.navigation.DynamicDestination
import com.morphix.navigation.ExperienceDebugDestination
import com.morphix.navigation.PlaylistDestination
import com.morphix.navigation.SearchDestination
import com.morphix.navigation.SettingsDestination
import com.morphix.navigation.ShortsDestination
import com.morphix.navigation.VideoDestination
import com.morphix.navigation.WorkflowRunsDestination
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.NativeScreens
import com.morphix.runtime.definition.NavTab
import com.morphix.runtime.definition.OwnFeeds
import com.morphix.runtime.definition.SearchAndChannel
import com.morphix.runtime.definition.TabIcon
import com.morphix.runtime.engine.EngineState
import com.morphix.runtime.engine.ScreenKey
import com.morphix.runtime.ui.CollectionChangeKind
import com.morphix.runtime.ui.DynamicScreen
import com.morphix.runtime.ui.toThemeProps
import com.morphix.suggest.SuggestionBar
import com.morphix.suggest.SuggestionViewModel
import com.morphix.workflows.WorkflowRunsScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/** The shell's back stack root for a tab or navigate target. */
private fun rootFor(experience: Experience, screen: String, params: Map<String, String> = emptyMap()): NavKey = when (screen) {
    NativeScreens.SEARCH -> searchKey(experience, params[SearchAndChannel.QUERY_PARAM])
    NativeScreens.SETTINGS -> SettingsDestination
    else -> DynamicDestination(screen, params)
}

/** Search: the definition's screen when it has one (P8), the native screen otherwise. */
private fun searchKey(experience: Experience, query: String? = null): NavKey =
    if (experience.screen(SearchAndChannel.SEARCH) != null) {
        DynamicDestination(
            SearchAndChannel.SEARCH,
            query?.takeIf {
                it.isNotBlank()
            }?.let { mapOf(SearchAndChannel.QUERY_PARAM to it) }.orEmpty()
        )
    } else {
        SearchDestination
    }

/** A channel page: the definition's screen when it takes the channel URL, the native one otherwise. */
private fun channelKey(experience: Experience, url: String): NavKey =
    if (experience.screen(SearchAndChannel.CHANNEL)?.param(SearchAndChannel.CHANNEL_PARAM) != null) {
        DynamicDestination(SearchAndChannel.CHANNEL, mapOf(SearchAndChannel.CHANNEL_PARAM to url))
    } else {
        ChannelDestination(url)
    }

/** `native.search` and the definition's search screen are the same place. */
private fun canonicalScreen(experience: Experience, screen: String): String =
    if (screen == NativeScreens.SEARCH && experience.screen(SearchAndChannel.SEARCH) != null) SearchAndChannel.SEARCH else screen

internal fun TabIcon.vector(): ImageVector = when (this) {
    TabIcon.Home -> Icons.Filled.Home
    TabIcon.Search -> Icons.Filled.Search
    TabIcon.Library -> Icons.Filled.VideoLibrary
    TabIcon.List -> Icons.AutoMirrored.Filled.List
    TabIcon.Star -> Icons.Filled.Star
    TabIcon.Favorite -> Icons.Filled.Favorite
    TabIcon.Person -> Icons.Filled.Person
    TabIcon.Settings -> Icons.Filled.Settings
    TabIcon.Trending -> Icons.Filled.Whatshot
    TabIcon.Subscriptions -> Icons.Filled.Subscriptions
    TabIcon.History -> Icons.Filled.History
    TabIcon.Explore -> Icons.Filled.Explore
    TabIcon.Bookmark -> Icons.Filled.Bookmark
    TabIcon.School -> Icons.Filled.School
    TabIcon.Music -> Icons.Filled.MusicNote
    TabIcon.Game -> Icons.Filled.SportsEsports
    TabIcon.Playlist -> Icons.AutoMirrored.Filled.PlaylistPlay
    TabIcon.Clock -> Icons.Filled.Schedule
}

@Composable
fun MorphixApp(viewModel: AppViewModel) {
    val engine by viewModel.engineState.collectAsStateWithLifecycle()
    // The change being previewed, or the saved definition.
    val experience = engine.shown
    // The definition is the single source of truth for theme (review R3).
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val themeProps = remember(theme, experience?.theme) { (theme ?: experience?.theme)?.toThemeProps() ?: ThemeProps() }

    MorphixTheme(themeProps) {
        val context = LocalContext.current
        val activity = remember(context) { context.findActivity() }
        val useDark = LocalThemeTokens.current.isDark
        androidx.compose.runtime.SideEffect {
            val window = activity?.window ?: return@SideEffect
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.isAppearanceLightStatusBars = !useDark
            controller.isAppearanceLightNavigationBars = !useDark
        }
        if (experience == null) {
            // The engine loads the head from Room at process start; this is one frame or two.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        } else {
            Shell(viewModel, experience, engine, activity)
        }
    }
}

@Composable
private fun Shell(viewModel: AppViewModel, experience: Experience, engine: EngineState, activity: Activity?) {
    val head = engine.head
    val preview = engine.preview
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedIds.collectAsStateWithLifecycle()
    val likes = remember(likedIds) {
        com.morphix.core.designsystem.component.VideoLikes(likedIds) { id, liked -> viewModel.perform(Action.VideoLike(id, liked)) }
    }
    val player by viewModel.player.collectAsStateWithLifecycle()
    val inPip = rememberInPictureInPicture()
    val pendingLink by viewModel.pendingLink.collectAsStateWithLifecycle()
    val handoff by viewModel.handoff.collectAsStateWithLifecycle()
    run {
        val tabs: List<NavTab> = experience.navigation.tabs
        // One back stack per tab, keyed by tab id and target so a retargeted tab gets a fresh root.
        val stacks: Map<String, NavBackStack<NavKey>> = tabs.associate { tab ->
            tab.id to key(tab.id, canonicalScreen(experience, tab.screen)) { rememberNavBackStack(rootFor(experience, tab.screen)) }
        }
        val startTab = tabs.firstOrNull { it.screen == experience.navigation.startScreen } ?: tabs.first()
        var selectedTabId by rememberSaveable { mutableStateOf<String?>(null) }
        val tab = tabs.firstOrNull { it.id == selectedTabId } ?: startTab
        var pendingSearch by remember { mutableStateOf<String?>(null) }
        var fullscreen by remember { mutableStateOf(false) }
        var addToFolder by remember { mutableStateOf<com.morphix.core.api.Row.Channel?>(null) }
        var addToCollectionVideo by remember { mutableStateOf<String?>(null) }
        var saveChapters by remember { mutableStateOf<List<ChapterDraft>?>(null) }
        var managedCollection by remember { mutableStateOf<Pair<Row.Collection, CollectionChangeKind>?>(null) }

        val stack: NavBackStack<NavKey> = stacks.getValue(tab.id)
        fun selectTab(target: NavTab) {
            selectedTabId = target.id
        }
        fun goStart() = selectTab(startTab)

        // The start screen's inner tabs sit in the row at the top, beside the tabs.
        val places = topPlaces(experience, startTab, canonicalScreen(experience, startTab.screen))
        val startRoot = stacks.getValue(startTab.id).firstOrNull() as? DynamicDestination
        val startExists = startRoot != null && experience.screen(startRoot.screenId) != null
        val startController = remember(startRoot, startExists) {
            startRoot?.takeIf { startExists }?.let { viewModel.screenRegistry.acquire(it.screenId, it.params) }
        }
        // Watched only while it is on screen: watching it keeps its lists loading.
        val startSection = if (tab.id == startTab.id) {
            startController?.snapshot?.collectAsStateWithLifecycle()?.value?.selectedTabId
        } else {
            null
        }
        val openPlace = places.firstOrNull { it.tab.id == tab.id && it.section == startSection }
            ?: places.first { it.tab.id == tab.id }
        val atFirstPlace = tab.id == startTab.id && openPlace.icon != null
        val tabScroll = rememberScrollState()

        fun goTo(place: TopPlace) {
            val again = place.key == openPlace.key
            stacks.getValue(place.tab.id).let { while (it.size > 1) it.removeAt(it.lastIndex) }
            selectTab(place.tab)
            place.section?.let { startController?.selectTab(it) }
            // Like YouTube: the tab opens on its latest list, at the top.
            viewModel.screenRegistry.find(canonicalScreen(experience, place.tab.screen))?.showLatest(alwaysScroll = again)
        }
        val current = stack.lastOrNull()
        val onVideoScreen = current is VideoDestination
        val onShorts = current is ShortsDestination
        val lifecycleOwner = LocalLifecycleOwner.current
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        // Everything on any tab's back stack stays alive; popping or removing a screen releases it.
        val liveKeys = stacks.values.flatMap { it.toList() }
            .filterIsInstance<DynamicDestination>()
            .map { ScreenKey(it.screenId, it.params) }
            .toSet()
        LaunchedEffect(liveKeys, experience.screens.map { it.id }) {
            viewModel.screenRegistry.retain(liveKeys, experience)
        }

        var assistantOpen by rememberSaveable { mutableStateOf(false) }
        // Settings → AI model opens the Assistant straight into its model settings.
        var assistantModel by rememberSaveable { mutableStateOf(false) }

        val assistant: AssistantViewModel = hiltViewModel()
        val layouts: LayoutsViewModel = hiltViewModel()
        var layoutsOpen by rememberSaveable { mutableStateOf(false) }
        val suggestions: SuggestionViewModel = hiltViewModel()

        /** Goes to a definition screen: its tab when that shows it, a page on this tab otherwise. */
        fun openScreen(screenId: String) {
            if ((current as? DynamicDestination)?.screenId == screenId) return
            val target = tabs.firstOrNull { canonicalScreen(experience, it.screen) == screenId }
            if (target != null && stacks.getValue(target.id).size == 1) {
                selectTab(target)
            } else {
                stack.add(rootFor(experience, screenId))
            }
        }

        // A preview opens on a screen it changes and, unless it is kept, ends where it began.
        var previewStart by rememberSaveable { mutableStateOf<PreviewStart?>(null) }

        // Going back from a previewed layout returns to the sheet that offered it.
        var layoutFromChat by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(preview?.key) {
            val start = previewStart
            if (preview?.key == ARRANGE_PREVIEW) {
                // Drawn behind its own sheet, on the screen the user is arranging.
            } else if (preview != null) {
                if (start == null) previewStart = PreviewStart(tab.id, stack.size, head?.id)
                if (layouts.isLayout(preview.key)) {
                    openScreen(canonicalScreen(experience, startTab.screen))
                } else {
                    preview.places.firstToOpen((current as? DynamicDestination)?.screenId)?.let { openScreen(it.id) }
                }
            } else if (start != null) {
                previewStart = null
                stacks.values.forEach { it.dropMissingScreens(experience) }
                if (start.headId == head?.id) {
                    tabs.firstOrNull { it.id == start.tabId }?.let { back ->
                        selectTab(back)
                        stacks.getValue(back.id).let { while (it.size > start.depth) it.removeAt(it.lastIndex) }
                    }
                }
            }
        }

        var arranging by rememberSaveable { mutableStateOf<ArrangeTarget?>(null) }
        var assistantDraft by rememberSaveable { mutableStateOf("") }

        // Opened from a video page, to ask about the video rather than to change the app.
        var assistantAbout by rememberSaveable { mutableStateOf(false) }

        fun arrange(destination: DynamicDestination, sectionId: String?) {
            val tabShown = viewModel.screenRegistry.acquire(destination.screenId, destination.params).snapshot.value.selectedTabId
            arranging = ArrangeTarget(destination.screenId, tabShown, sectionId)
        }

        // Always reachable, whatever the definition's tabs look like.
        val shellMenuFor: @Composable (Boolean) -> Unit = { withSearch ->
            ShellOverflowMenu(
                canUndo = head?.parentId != null,
                onAssistant = { assistantOpen = true },
                onSearch = if (withSearch) ({ stack.add(searchKey(experience)) }) else null,
                onArrange = (current as? DynamicDestination)?.takeIf { preview == null }?.let { { arrange(it, null) } },
                onLayouts = { layoutsOpen = true }.takeIf { preview == null },
                onSettings = { stack.add(SettingsDestination) },
                onUndo = {
                    viewModel.undoDefinition { message -> scope.launch { snackbar.showSnackbar(message) } }
                },
                onReset = {
                    viewModel.resetDefinition { message -> scope.launch { snackbar.showSnackbar(message) } }
                }
            )
        }
        val shellMenu: @Composable () -> Unit = { shellMenuFor(true) }

        fun askAssistant(draft: String) {
            assistantDraft = draft
            assistantOpen = true
        }

        // On each tab's first screen; a page opened from there has a back arrow instead.
        val tabRow: @Composable () -> Unit = {
            ShellTabRow(
                places = places,
                selectedKey = openPlace.key,
                labels = experience.navigation.labels,
                onSelect = ::goTo,
                onAdd = { askAssistant("Make a new feed of ") }.takeIf { preview == null },
                scroll = tabScroll
            )
        }

        // Back goes to the start of the row before it leaves the app.
        BackHandler(enabled = stack.size == 1 && !atFirstPlace) { goTo(places.first { it.tab.id == startTab.id }) }

        fun leavePreview(key: String) {
            assistant.endPreview()
            when {
                layouts.isLayout(key) && !layoutFromChat -> layoutsOpen = true

                // Back where it was offered, with the offer still there.
                suggestions.isSuggestion(key) -> Unit

                else -> assistantOpen = true
            }
        }

        // Back leaves a preview the way "Go back" does; it used to leave the app with the preview still on.
        val shownPreview = preview?.key?.takeIf { it != ARRANGE_PREVIEW }
        BackHandler(enabled = shownPreview != null && stack.size == 1) { shownPreview?.let(::leavePreview) }

        LaunchedEffect(current) {
            current?.let { viewModel.onScreenOpened(it.screenId()) }
        }

        LaunchedEffect(fullscreen) {
            val window = activity?.window ?: return@LaunchedEffect
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            if (fullscreen) {
                activity.requestedOrientation =
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                activity.requestedOrientation =
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                activity?.requestedOrientation =
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }

        // A committed definition change offers one-tap Undo; undo itself moves the head back and
        // shows nothing.
        var previousHead by remember { mutableStateOf(head) }
        LaunchedEffect(head?.id) {
            val before = previousHead
            previousHead = head
            if (before != null && head != null && head.parentId == before.id) {
                val result = snackbar.showSnackbar(
                    message = head.summary,
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) viewModel.undoDefinition()
            }
        }

        // The latest saved layout could not be loaded at launch: say so, once, instead of letting
        // the tabs change silently.
        // A fresh start (no saved layout, as after "Clear data") offers the automatic backup.
        var restoreOffer by remember { mutableStateOf<RestoreOffer?>(null) }
        val context = LocalContext.current
        val showError: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(message) } }
        val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { viewModel.restoreFrom(it, context, showError) }
        }
        LaunchedEffect(Unit) {
            // The report lands just after the experience is published, so wait for it.
            val report = viewModel.engineState.mapNotNull { it.loadReport }.first()
            if (viewModel.takeRestoredNotice()) {
                snackbar.showSnackbar("Your Morphix data was restored from the backup")
                return@LaunchedEffect
            }
            viewModel.restoreOffer(report)?.let { offer ->
                if (offer.uri != null) {
                    restoreOffer = offer
                } else {
                    val result = snackbar.showSnackbar(
                        message = "Starting fresh. Have a Morphix backup file?",
                        actionLabel = "Restore",
                        duration = SnackbarDuration.Long
                    )
                    if (result ==
                        SnackbarResult.ActionPerformed
                    ) {
                        restorePicker.launch(arrayOf("application/zip", "application/octet-stream"))
                    }
                }
                return@LaunchedEffect
            }
            val message = viewModel.takeLoadNotice(report) ?: return@LaunchedEffect
            snackbar.showSnackbar(message = message, duration = SnackbarDuration.Long)
        }

        // The Quick Settings tile found the video: open it, or ask which one it was.
        LaunchedEffect(handoff) {
            when (val state = handoff) {
                is HandoffState.Open -> {
                    stack.openVideo(state.videoId, state.startMs.takeIf { it > 0 })
                    viewModel.consumeHandoff()
                }

                HandoffState.NotFound -> {
                    viewModel.consumeHandoff()
                    snackbar.showSnackbar("Couldn't find that video in Morphix")
                }

                else -> Unit
            }
        }

        LaunchedEffect(pendingLink, tab.id) {
            val link = pendingLink ?: return@LaunchedEffect
            when (link) {
                is ParsedLink.Video -> if (link.isShort && link.startMs == 0L && experience.videoScreen.player.shortsPlayer) {
                    stack.openShorts(listOf(link.videoId), link.videoId)
                } else {
                    stack.openVideo(link.videoId, link.startMs.takeIf { it > 0 })
                }

                is ParsedLink.Channel -> stack.add(channelKey(experience, link.url))

                is ParsedLink.Playlist -> stack.add(PlaylistDestination(link.id))
            }
            viewModel.consumePendingLink()
        }

        val unsupportedLink by viewModel.unsupportedLink.collectAsStateWithLifecycle()
        LaunchedEffect(unsupportedLink) {
            if (!unsupportedLink) return@LaunchedEffect
            viewModel.consumeUnsupportedLink()
            // Not in this effect: taking the link restarts it.
            scope.launch { snackbar.showSnackbar("Morphix can't open that link. It opens videos, channels and playlists.") }
        }

        // Navigation actions are rejected unless the shell is resumed and collecting.
        LaunchedEffect(lifecycleOwner, tab.id, experience) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.uiCommands.collect { command ->
                    when (command) {
                        is UiCommand.Navigate -> {
                            val query = command.params["query"]
                            val screen = canonicalScreen(experience, command.screen)
                            val target = tabs.firstOrNull { canonicalScreen(experience, it.screen) == screen }
                            val dynamicSearch = screen == SearchAndChannel.SEARCH && experience.screen(screen) != null
                            when {
                                // A search tab's own screen takes the text, as if typed there.
                                target != null && dynamicSearch && query != null -> {
                                    selectTab(target)
                                    viewModel.screenRegistry.acquire(SearchAndChannel.SEARCH).setParam(SearchAndChannel.QUERY_PARAM, query)
                                }

                                target != null -> selectTab(target)

                                NativeScreens.isNative(command.screen) ||
                                    experience.screen(
                                        command.screen
                                    ) != null -> stack.add(rootFor(experience, command.screen, command.params))

                                else -> scope.launch { snackbar.showSnackbar("Unknown screen '${command.screen}'") }
                            }
                            if (command.screen == NativeScreens.SEARCH && !dynamicSearch && query != null) pendingSearch = query
                        }

                        is UiCommand.OpenVideo -> if (command.shorts.isNotEmpty() && experience.videoScreen.player.shortsPlayer) {
                            stack.openShorts(command.shorts, command.videoId)
                        } else {
                            stack.openVideo(command.videoId, command.startMs, command.endMs)
                        }

                        is UiCommand.OpenChannel -> stack.add(channelKey(experience, command.url))

                        is UiCommand.OpenPlaylist -> stack.add(PlaylistDestination(command.id))

                        UiCommand.Back -> if (stack.size > 1) {
                            stack.removeAt(stack.lastIndex)
                        } else if (tab != startTab) {
                            goStart()
                        }

                        is UiCommand.ShowMessage -> scope.launch {
                            val actionLabel = command.actionLabel.takeIf { command.action != null }
                            // With an action, Material's default would keep the bar up until tapped.
                            snackbar.currentSnackbarData?.dismiss()
                            val result = snackbar.showSnackbar(
                                command.text,
                                actionLabel = actionLabel,
                                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
                            )
                            val action = command.action
                            if (result == SnackbarResult.ActionPerformed && action != null) viewModel.perform(action)
                        }
                    }
                }
            }
        }

        // Autoplay keeps playing in the background; on the video screen the destination follows it.
        LaunchedEffect(lifecycleOwner, tab.id) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.events.collect { event ->
                    if (event is AppEvent.PlaybackStarted) {
                        val top = stack.lastOrNull()
                        if (top is VideoDestination && top.videoId != event.videoId) {
                            stack.removeAt(stack.lastIndex)
                            stack.add(VideoDestination(event.videoId))
                        }
                    }
                }
            }
        }

        NotificationPermissionRequest()
        com.morphix.notify.NotificationsOffDialog(engine.experience ?: experience)

        // Scrolling down slides the bars at the top away, scrolling up brings them back.
        val hideBarsOnScroll by remember { viewModel.settings.map { it.hideBarsOnScroll } }
            .collectAsStateWithLifecycle(initialValue = viewModel.settings.value.hideBarsOnScroll)

        // A suggestion waits at the root of the start tab, and is gone once the user has moved on.
        val suggestion by suggestions.offer.collectAsStateWithLifecycle()
        val atStart = atFirstPlace && stack.size == 1
        val offered = suggestion?.takeIf { atStart && preview == null }
        var suggestionSeen by remember { mutableStateOf(false) }
        LaunchedEffect(offered != null, atStart, preview != null) {
            if (offered != null) {
                suggestionSeen = true
            } else if (suggestionSeen && !atStart && preview == null) {
                suggestions.passBy()
            }
        }
        val previewBar = preview != null && preview.key != ARRANGE_PREVIEW && !fullscreen && !onShorts && !inPip
        val offerShown = offered != null && !fullscreen && !inPip
        // What sits at the bottom keeps clear of the system's bar itself.
        val bottomTaken = previewBar || offerShown
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbar, if (bottomTaken) Modifier else Modifier.navigationBarsPadding()) },
            bottomBar = {
                Column {
                    offered?.takeIf { offerShown }?.let { offer ->
                        SuggestionBar(
                            suggestion = offer,
                            onPreview = { suggestions.preview(offer) },
                            onDismiss = { suggestions.dismiss(offer) },
                            modifier = if (previewBar) Modifier else Modifier.navigationBarsPadding()
                        )
                    }
                    if (previewBar) {
                        preview?.let { shown ->
                            val here = (current as? DynamicDestination)?.screenId
                            // A whole layout changes nearly everything: look around, there is no list of places.
                            val isLayout = layouts.isLayout(shown.key)
                            PreviewBar(
                                summary = shown.summary,
                                hint = if (isLayout) {
                                    "Look around. Its automations start once you keep it."
                                } else {
                                    shown.places.hint(here, onVideoScreen, assistant.previewed(shown.key)?.isData == true)
                                },
                                screens = if (isLayout) emptyList() else shown.places.screens.filter { it.opensAlone && it.id != here },
                                onOpen = ::openScreen,
                                onOpenVideo = playback.videoId
                                    ?.takeIf { !isLayout && shown.places.videoPage && playback.hasVideo && !onVideoScreen }
                                    ?.let { id -> { stack.openVideo(id) } },
                                onBack = { leavePreview(shown.key) },
                                onKeep = {
                                    val change = assistant.previewed(shown.key)
                                    if (isLayout) {
                                        layouts.use(shown.key) { problem -> scope.launch { snackbar.showSnackbar(problem) } }
                                    } else if (suggestions.isSuggestion(shown.key)) {
                                        suggestions.keep { problem -> scope.launch { snackbar.showSnackbar(problem) } }
                                    } else if (change == null) {
                                        assistant.endPreview()
                                    } else {
                                        assistant.apply(change.id)
                                        scope.launch {
                                            // The card explains a step that failed, so show it.
                                            if (assistant.settled(change.id) == ChangeStatus.Failed) assistantOpen = true
                                        }
                                    }
                                },
                                modifier = Modifier.navigationBarsPadding()
                            )
                        }
                    }
                }
            }
        ) { padding ->
            val contentPadding = if (fullscreen) PaddingValues(0.dp) else padding
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding)
                    .then(if (bottomTaken) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.morphix.core.designsystem.component.LocalVideoLikes provides likes,
                    com.morphix.runtime.ui.LocalSearchAssist provides viewModel.searchAssist,
                    com.morphix.runtime.ui.LocalHideBarsOnScroll provides hideBarsOnScroll
                ) {
                    NavDisplay(
                        backStack = stack,
                        onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) else activity?.finish() },
                        // From tab to tab at once, so the row at the top does not blink; pages keep their fade.
                        transitionSpec = {
                            if (initialState.previousEntries.isEmpty() && targetState.previousEntries.isEmpty()) {
                                androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                            } else {
                                pageTransition(this)
                            }
                        },
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator()
                        ),
                        entryProvider = entryProvider {
                            entry<DynamicDestination> { destination ->
                                // A change can take the screen away and Undo bring it back, with a new controller.
                                val exists = experience.screen(destination.screenId) != null
                                val controller = remember(destination, exists) {
                                    viewModel.screenRegistry.acquire(destination.screenId, destination.params)
                                }
                                val atRoot = stack.firstOrNull() == destination
                                val section = startSection.takeIf { atRoot }
                                val ownFeed = remember(experience, destination, section) {
                                    OwnFeeds.of(experience, destination.screenId, section)
                                }
                                DynamicScreen(
                                    controller = controller,
                                    tabRow = tabRow.takeIf { atRoot },
                                    // The start screen's are in the row already.
                                    showInnerTabs = !(atRoot && tab.id == startTab.id),
                                    header = ownFeed?.takeIf { preview == null }?.let { feed ->
                                        {
                                            OwnFeedActions(
                                                feed = feed,
                                                onChange = { askAssistant("Change the \"${feed.title}\" feed: ") },
                                                onRename = { name -> viewModel.renameFeed(feed, name) },
                                                onRemove = { viewModel.removeFeed(feed) }.takeIf { viewModel.canRemoveFeed(feed) }
                                            )
                                        }
                                    },
                                    stateOwner = activity as? androidx.lifecycle.ViewModelStoreOwner,
                                    // Search has no search button of its own.
                                    topBarActions = { shellMenuFor(destination.screenId != SearchAndChannel.SEARCH) },
                                    showBrand = atRoot,
                                    onBack = if (atRoot) {
                                        null
                                    } else {
                                        { stack.leave(destination) }
                                    },
                                    onAddToCollection = { row -> addToCollectionVideo = row.id },
                                    onAddChannel = { row -> addToFolder = row },
                                    onManageCollection = { row, change -> managedCollection = row to change },
                                    onQueue = { row, next ->
                                        viewModel.perform(if (next) Action.QueuePlayNext(row.id) else Action.QueueAdd(row.id))
                                    },
                                    onArrange = if (preview == null) ({ section -> arrange(destination, section) }) else null
                                )
                            }
                            entry<SearchDestination> {
                                NativeTab(tabRow.takeIf { stack.firstOrNull() == SearchDestination }) {
                                    SearchScreen(
                                        initialQuery = pendingSearch,
                                        onInitialQueryConsumed = { pendingSearch = null },
                                        onVideoClick = { videoId -> stack.openVideo(videoId) },
                                        onChannelClick = { url -> stack.add(channelKey(experience, url)) },
                                        // Search is this screen; its menu has no search button.
                                        menu = { shellMenuFor(false) },
                                        onBack = if (stack.size > 1) {
                                            { stack.leave(SearchDestination) }
                                        } else {
                                            null
                                        },
                                        videoMenu = { videoId ->
                                            com.morphix.core.designsystem.component.videoMenuEntries(
                                                videoId = videoId,
                                                onQueue = { id, next ->
                                                    viewModel.perform(if (next) Action.QueuePlayNext(id) else Action.QueueAdd(id))
                                                },
                                                onAddToCollection = { id -> addToCollectionVideo = id },
                                                likes = likes
                                            )
                                        }
                                    )
                                }
                            }
                            entry<SettingsDestination> {
                                NativeTab(tabRow.takeIf { stack.firstOrNull() == SettingsDestination }) {
                                    SettingsScreen(
                                        onBack = { stack.leave(SettingsDestination) },
                                        onOpenDebug = if (BuildConfig.DEBUG_SCREENS) {
                                            { stack.add(DebugDestination) }
                                        } else {
                                            null
                                        },
                                        onOpenExperienceDebug = if (BuildConfig.DEBUG_SCREENS) {
                                            { stack.add(ExperienceDebugDestination) }
                                        } else {
                                            null
                                        },
                                        menu = shellMenu,
                                        onOpenWorkflowRuns = { stack.add(WorkflowRunsDestination) },
                                        onOpenDownloads = { stack.add(DownloadsDestination) },
                                        onOpenAssistantModel = {
                                            assistantModel = true
                                            assistantOpen = true
                                        }
                                    )
                                }
                            }
                            entry<WorkflowRunsDestination> {
                                WorkflowRunsScreen(
                                    onBack = { stack.leave(WorkflowRunsDestination) },
                                    menu = shellMenu
                                )
                            }
                            entry<DownloadsDestination> {
                                DownloadsScreen(
                                    onBack = { stack.leave(DownloadsDestination) },
                                    onPlay = { videoId -> stack.openVideo(videoId) },
                                    menu = shellMenu
                                )
                            }
                            entry<ExperienceDebugDestination> {
                                ExperienceDebugScreen(onBack = { stack.leave(ExperienceDebugDestination) })
                            }
                            entry<DebugDestination> {
                                DebugScreen(onBack = { stack.leave(DebugDestination) })
                            }
                            // Swiped or backed into the mini player: the page fades, nothing slides.
                            entry<VideoDestination>(
                                metadata = NavDisplay.popTransitionSpec {
                                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)) togetherWith
                                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                                }
                            ) { destination ->
                                VideoScreen(
                                    videoId = destination.videoId,
                                    startPositionMs = destination.startMs,
                                    endPositionMs = destination.endMs,
                                    onBack = { stack.leave(destination) },
                                    onChannelClick = { url -> stack.add(channelKey(experience, url)) },
                                    onVideoClick = { videoId -> stack.openVideo(videoId) },
                                    onFullscreenChange = { fullscreen = it },
                                    videoScreen = experience.videoScreen,
                                    onAddToCollection = { videoId -> addToCollectionVideo = videoId },
                                    onSaveMoment = { viewModel.perform(Action.CollectionAddPart()) },
                                    onAsk = {
                                        assistantAbout = true
                                        assistantOpen = true
                                    },
                                    onNotUnderstood = { lesson, path ->
                                        assistantAbout = false
                                        val request = PathRequests.easierLesson(lesson, path)
                                        // While it answers something else, this waits in the box.
                                        if (assistant.state.value.busy) {
                                            askAssistant(request)
                                        } else {
                                            assistant.send(request)
                                            assistantOpen = true
                                        }
                                    },
                                    onSaveChapters = { saves ->
                                        saveChapters = saves.map {
                                            ChapterDraft(destination.videoId, it.startMs, it.endMs, it.title)
                                        }
                                    },
                                    onQueue = { videoId, next ->
                                        viewModel.perform(if (next) Action.QueuePlayNext(videoId) else Action.QueueAdd(videoId))
                                    }
                                )
                            }
                            entry<ShortsDestination> { destination ->
                                com.morphix.feature.video.ShortsScreen(
                                    videoIds = destination.videoIds,
                                    startId = destination.startId,
                                    onBack = { stack.leave(destination) },
                                    onChannelClick = { url -> stack.add(channelKey(experience, url)) },
                                    onAddToCollection = { videoId -> addToCollectionVideo = videoId },
                                    showLikeCounts = experience.videoScreen.showLikeCounts,
                                )
                            }
                            entry<PlaylistDestination> { destination ->
                                PlaylistScreen(
                                    playlistId = destination.id,
                                    onBack = { stack.leave(destination) },
                                    onVideoClick = { videoId -> stack.openVideo(videoId) },
                                    onChannelClick = { url -> stack.add(channelKey(experience, url)) },
                                    onPlayAll = { videos ->
                                        viewModel.queueAfterFirst(videos)
                                        stack.openVideo(videos.first().id)
                                    },
                                    onSave = { playlist, videos -> viewModel.savePlaylist(playlist, videos) },
                                    videoMenu = { videoId ->
                                        com.morphix.core.designsystem.component.videoMenuEntries(
                                            videoId = videoId,
                                            onQueue = { id, next ->
                                                viewModel.perform(if (next) Action.QueuePlayNext(id) else Action.QueueAdd(id))
                                            },
                                            onAddToCollection = { id -> addToCollectionVideo = id },
                                            likes = likes
                                        )
                                    }
                                )
                            }
                            entry<ChannelDestination> { destination ->
                                ChannelScreen(
                                    onAddToFolder = { channel ->
                                        addToFolder = com.morphix.core.api.Row.Channel(
                                            id = channel.id,
                                            url = channel.url,
                                            name = channel.name,
                                            avatarUrl = channel.avatarUrl
                                        )
                                    },
                                    channelUrl = destination.url,
                                    onBack = { stack.leave(destination) },
                                    onVideoClick = { videoId -> stack.openVideo(videoId) },
                                    videoMenu = { videoId ->
                                        com.morphix.core.designsystem.component.videoMenuEntries(
                                            videoId = videoId,
                                            onQueue = { id, next ->
                                                viewModel.perform(if (next) Action.QueuePlayNext(id) else Action.QueueAdd(id))
                                            },
                                            onAddToCollection = { id -> addToCollectionVideo = id },
                                            likes = likes
                                        )
                                    }
                                )
                            }
                        }
                    )
                }
                // YouTube-style mini player: the video itself, floating over the page.
                if (playback.hasVideo && !onVideoScreen && !onShorts && !fullscreen && !inPip) {
                    FloatingMiniPlayer(
                        player = player,
                        info = playback,
                        onExpand = { playback.videoId?.let { stack.openVideo(it) } },
                        onPlayPause = viewModel::togglePlayPause,
                        onClose = viewModel::stopPlayback,
                        modifier = Modifier.fillMaxSize().navigationBarsPadding()
                    )
                }
            }
        }

        // Picture-in-picture away from the video screen (the app was left from Home with the mini
        // player playing): the window shows the video alone. The video screen draws its own.
        if (inPip && !onVideoScreen) {
            PictureInPictureVideo(player = player, modifier = Modifier.fillMaxSize())
        }

        arranging?.let { target ->
            ArrangeSheet(
                target = target,
                onClose = { arranging = null },
                onAsk = { title ->
                    arranging = null
                    assistantDraft = "In the \"$title\" section, "
                    assistantOpen = true
                }
            )
        }

        if (layoutsOpen) {
            LayoutsSheet(
                onClose = { layoutsOpen = false },
                onPreview = {
                    if (previewStart == null) previewStart = PreviewStart(tab.id, stack.size, head?.id)
                    layoutsOpen = false
                    layoutFromChat = false
                },
                viewModel = layouts
            )
        }

        fun closeAssistant() {
            assistantOpen = false
            assistantModel = false
            assistantDraft = ""
            assistantAbout = false
        }

        if (assistantOpen) {
            AssistantSheet(
                onDismiss = {
                    closeAssistant()
                },
                openModel = assistantModel,
                draft = assistantDraft,
                onPreview = {
                    // Noted here, where the tabs are still the ones from before the preview.
                    if (previewStart == null) previewStart = PreviewStart(tab.id, stack.size, head?.id)
                    closeAssistant()
                },
                onPreviewLayout = { id ->
                    val shown = layouts.preview(id)
                    layoutFromChat = shown
                    // The chat says what went wrong, so the Layouts sheet need not.
                    if (!shown) layouts.clearProblem()
                    shown
                },
                onOpenVideo = { id ->
                    closeAssistant()
                    stack.openVideo(id)
                },
                onOpenAt = { id, positionMs ->
                    closeAssistant()
                    // The page may be open at this very time already, and then opening it again moves nothing.
                    val loaded = playback.videoId == id
                    if (loaded) viewModel.seekTo(positionMs)
                    if ((stack.lastOrNull() as? VideoDestination)?.videoId != id || !loaded) {
                        stack.openVideo(id, positionMs.takeIf { !loaded })
                    }
                },
                playingTitle = playback.title.takeIf { playback.videoId != null },
                aboutVideo = assistantAbout,
                viewModel = assistant,
            )
        }

        addToCollectionVideo?.let { videoId ->
            AddToCollectionSheet(videoId = videoId, onDismiss = { addToCollectionVideo = null })
        }
        addToFolder?.let { channel -> AddToFolderSheet(channel = channel, onDismiss = { addToFolder = null }) }
        saveChapters?.let { parts ->
            AddToCollectionSheet(
                videoId = parts.first().videoId,
                parts = parts,
                onDismiss = { saveChapters = null },
            )
        }

        managedCollection?.let { (collection, change) ->
            ManageCollectionDialog(collection = collection, change = change, onDismiss = { managedCollection = null })
        }

        restoreOffer?.let { offer ->
            val saved = offer.savedAt?.let {
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it))
            }
            AlertDialog(
                onDismissRequest = { restoreOffer = null },
                title = { Text("Restore your Morphix data?") },
                text = {
                    Text(
                        "A backup from ${saved ?: "earlier"} is in Downloads/Morphix: your subscriptions, history, " +
                            "collections, layout and settings. Morphix restarts to restore it."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        restoreOffer = null
                        offer.uri?.let { viewModel.restoreFrom(it, context, showError) }
                    }) { Text("Restore") }
                },
                dismissButton = {
                    TextButton(onClick = { restoreOffer = null }) { Text("Start fresh") }
                }
            )
        }

        when (val state = handoff) {
            HandoffState.Searching -> AlertDialog(
                onDismissRequest = viewModel::consumeHandoff,
                title = { Text("Continue in Morphix") },
                text = { Text("Finding the video you were watching…") },
                confirmButton = {}
            )

            is HandoffState.Choose -> AlertDialog(
                onDismissRequest = viewModel::consumeHandoff,
                title = { Text("Which video was playing?") },
                text = {
                    Column {
                        state.candidates.forEach { video ->
                            ListItem(
                                headlineContent = { Text(video.title, maxLines = 2) },
                                supportingContent = { video.channelName?.let { Text(it) } },
                                modifier = Modifier.clickable {
                                    viewModel.consumeHandoff()
                                    stack.openVideo(video.id, state.request.positionMs)
                                }
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::consumeHandoff) { Text("Cancel") }
                }
            )

            else -> Unit
        }
    }
}

@Composable
private fun NotificationPermissionRequest() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private fun NavKey.screenId(): String = when (this) {
    is DynamicDestination -> screenId
    ExperienceDebugDestination -> "debug.experience"
    SearchDestination -> "search"
    SettingsDestination -> "settings"
    DownloadsDestination -> "downloads"
    WorkflowRunsDestination -> "workflows"
    DebugDestination -> "debug"
    is VideoDestination -> "video"
    is ShortsDestination -> "shorts"
    is ChannelDestination -> "channel"
    is PlaylistDestination -> "playlist"
    else -> javaClass.simpleName
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** Where the user was when a preview began, and the version it was made for. */
private data class PreviewStart(val tabId: String, val depth: Int, val headId: String?) : java.io.Serializable

/** Pages of screens that no longer exist, as after leaving a preview that added them. */
internal fun MutableList<NavKey>.dropMissingScreens(experience: Experience) {
    for (index in lastIndex downTo 1) {
        val page = get(index)
        if (page is DynamicDestination && experience.screen(page.screenId) == null) removeAt(index)
    }
}

/**
 * Leaves [page] while it is the one on top. A page that fades out still takes taps, so a second one
 * on its back arrow took the tab's own screen away as well and the app closed.
 */
internal fun MutableList<NavKey>.leave(page: NavKey) {
    if (size > 1 && last() == page) removeAt(lastIndex)
}

private val pageTransition = defaultTransitionSpec<NavKey>()

/**
 * A native screen used as a tab: the row of tabs above it, clear of the status bar. Whether there is
 * a row must not change while the screen is on its stack, or it would start over.
 */
@Composable
private fun NativeTab(tabRow: (@Composable () -> Unit)?, content: @Composable () -> Unit) {
    if (tabRow == null) return content()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding()) {
        tabRow()
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars)) { content() }
    }
}

/**
 * Opens a video as the only video page on this tab. Any earlier video page goes, with everything
 * opened from it (a channel page, say), so Back returns to where the first video was opened from
 * rather than stepping through every video watched.
 */
private fun NavBackStack<NavKey>.openVideo(videoId: String, startMs: Long? = null, endMs: Long? = null) {
    val first = indexOfFirst { it is VideoDestination }
    if (first >= 0) {
        while (size > first) removeAt(lastIndex)
    }
    add(VideoDestination(videoId, startMs, endMs))
}

/** Opens the Shorts player; one already on top is replaced, so Back leaves Shorts in one step. */
private fun NavBackStack<NavKey>.openShorts(videoIds: List<String>, startId: String) {
    if (lastOrNull() is ShortsDestination) removeAt(lastIndex)
    add(ShortsDestination(videoIds, startId))
}
