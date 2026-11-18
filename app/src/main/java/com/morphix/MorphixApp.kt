package com.morphix

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import com.morphix.assistant.AssistantSheet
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
import com.morphix.feature.search.SearchScreen
import com.morphix.feature.settings.SettingsScreen
import com.morphix.feature.video.FloatingMiniPlayer
import com.morphix.feature.video.PictureInPictureVideo
import com.morphix.feature.video.VideoScreen
import com.morphix.feature.video.rememberInPictureInPicture
import com.morphix.history.VersionHistoryScreen
import com.morphix.navigation.ChannelDestination
import com.morphix.navigation.DebugDestination
import com.morphix.navigation.DownloadsDestination
import com.morphix.navigation.DynamicDestination
import com.morphix.navigation.ExperienceDebugDestination
import com.morphix.navigation.SearchDestination
import com.morphix.navigation.SettingsDestination
import com.morphix.navigation.VersionHistoryDestination
import com.morphix.navigation.VideoDestination
import com.morphix.navigation.WorkflowRunsDestination
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.NativeScreens
import com.morphix.runtime.definition.NavLabels
import com.morphix.runtime.definition.NavTab
import com.morphix.runtime.definition.TabIcon
import com.morphix.runtime.engine.ScreenKey
import com.morphix.runtime.engine.VersionInfo
import com.morphix.runtime.ui.CollectionChangeKind
import com.morphix.runtime.ui.DynamicScreen
import com.morphix.runtime.ui.toThemeProps
import com.morphix.workflows.WorkflowRunsScreen
import kotlinx.coroutines.launch

/** The shell's back stack root for a tab or navigate target. */
private fun rootFor(screen: String, params: Map<String, String> = emptyMap()): NavKey = when (screen) {
    NativeScreens.SEARCH -> SearchDestination
    NativeScreens.SETTINGS -> SettingsDestination
    else -> DynamicDestination(screen, params)
}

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
    val experience = engine.experience
    // The definition is the single source of truth for theme (review R3).
    val themeProps = remember(experience?.theme) { experience?.theme?.toThemeProps() ?: ThemeProps() }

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
            Shell(viewModel, experience, engine.head, activity)
        }
    }
}

@Composable
private fun Shell(viewModel: AppViewModel, experience: Experience, head: VersionInfo?, activity: Activity?) {
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val inPip = rememberInPictureInPicture()
    val pendingLink by viewModel.pendingLink.collectAsStateWithLifecycle()
    run {
        val tabs: List<NavTab> = experience.navigation.tabs
        // One back stack per tab, keyed by tab id and target so a retargeted tab gets a fresh root.
        val stacks: Map<String, NavBackStack<NavKey>> = tabs.associate { tab ->
            tab.id to key(tab.id, tab.screen) { rememberNavBackStack(rootFor(tab.screen)) }
        }
        val startTab = tabs.firstOrNull { it.screen == experience.navigation.startScreen } ?: tabs.first()
        var selectedTabId by rememberSaveable { mutableStateOf<String?>(null) }
        val tab = tabs.firstOrNull { it.id == selectedTabId } ?: startTab
        var pendingSearch by remember { mutableStateOf<String?>(null) }
        var fullscreen by remember { mutableStateOf(false) }
        var addToCollectionVideo by remember { mutableStateOf<String?>(null) }
        var managedCollection by remember { mutableStateOf<Pair<Row.Collection, CollectionChangeKind>?>(null) }

        val stack: NavBackStack<NavKey> = stacks.getValue(tab.id)
        fun selectTab(target: NavTab) {
            selectedTabId = target.id
        }
        fun goStart() = selectTab(startTab)
        val current = stack.lastOrNull()
        val onVideoScreen = current is VideoDestination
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

        // Always reachable, whatever the definition's tabs look like.
        val shellMenuFor: @Composable (Boolean) -> Unit = { withSearch ->
            ShellOverflowMenu(
                canUndo = head?.parentId != null,
                onAssistant = { assistantOpen = true },
                onSearch = if (withSearch) ({ stack.add(SearchDestination) }) else null,
                onSettings = { stack.add(SettingsDestination) },
                onUndo = {
                    viewModel.undoDefinition { message -> scope.launch { snackbar.showSnackbar(message) } }
                },
                onVersionHistory = { stack.add(VersionHistoryDestination) },
                onReset = {
                    viewModel.resetDefinition { message -> scope.launch { snackbar.showSnackbar(message) } }
                }
            )
        }
        val shellMenu: @Composable () -> Unit = { shellMenuFor(true) }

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

        LaunchedEffect(pendingLink, tab.id) {
            val link = pendingLink ?: return@LaunchedEffect
            when (link) {
                is ParsedLink.Video -> stack.add(
                    VideoDestination(link.videoId, link.startMs)
                )

                is ParsedLink.Channel -> stack.add(ChannelDestination(link.url))
            }
            viewModel.consumePendingLink()
        }

        // Navigation actions are rejected unless the shell is resumed and collecting.
        LaunchedEffect(lifecycleOwner, tab.id, experience) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.uiCommands.collect { command ->
                    when (command) {
                        is UiCommand.Navigate -> {
                            val query = command.params["query"]
                            val target = tabs.firstOrNull { it.screen == command.screen }
                            when {
                                target != null -> selectTab(target)

                                NativeScreens.isNative(command.screen) ||
                                    experience.screen(command.screen) != null -> stack.add(rootFor(command.screen, command.params))

                                else -> scope.launch { snackbar.showSnackbar("Unknown screen '${command.screen}'") }
                            }
                            if (command.screen == NativeScreens.SEARCH && query != null) pendingSearch = query
                        }

                        is UiCommand.OpenVideo -> stack.add(
                            VideoDestination(command.videoId, command.startMs ?: 0L)
                        )

                        is UiCommand.OpenChannel -> stack.add(ChannelDestination(command.url))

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

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!fullscreen && !onVideoScreen && !inPip) {
                    Column {
                        ShellBottomBar(
                            tabs = tabs,
                            selectedId = tab.id,
                            labels = experience.navigation.labels,
                            onSelect = { item ->
                                if (tab.id == item.id) {
                                    while (stack.size > 1) stack.removeAt(stack.lastIndex)
                                } else {
                                    selectTab(item)
                                }
                            }
                        )
                    }
                }
            }
        ) { padding ->
            val contentPadding = if (fullscreen) PaddingValues(0.dp) else padding
            Box(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
                NavDisplay(
                    backStack = stack,
                    onBack = {
                        when {
                            stack.size > 1 -> stack.removeAt(stack.lastIndex)
                            tab != startTab -> goStart()
                            else -> activity?.finish()
                        }
                    },
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator()
                    ),
                    entryProvider = entryProvider {
                        entry<DynamicDestination> { destination ->
                            val controller = remember(destination) {
                                viewModel.screenRegistry.acquire(destination.screenId, destination.params)
                            }
                            DynamicScreen(
                                controller = controller,
                                stateOwner = activity as? androidx.lifecycle.ViewModelStoreOwner,
                                topBarActions = { shellMenu() },
                                showBrand = stack.firstOrNull() == destination,
                                onBack = if (stack.firstOrNull() == destination) {
                                    null
                                } else {
                                    { stack.removeAt(stack.lastIndex) }
                                },
                                onAddToCollection = { row -> addToCollectionVideo = row.id },
                                onManageCollection = { row, change -> managedCollection = row to change },
                                onQueue = { row, next ->
                                    viewModel.perform(if (next) Action.QueuePlayNext(row.id) else Action.QueueAdd(row.id))
                                }
                            )
                        }
                        entry<SearchDestination> {
                            SearchScreen(
                                initialQuery = pendingSearch,
                                onInitialQueryConsumed = { pendingSearch = null },
                                onVideoClick = { videoId -> stack.add(VideoDestination(videoId)) },
                                onChannelClick = { url -> stack.add(ChannelDestination(url)) },
                                // Search is this screen; its menu has no search button.
                                menu = { shellMenuFor(false) },
                                onBack = if (stack.size > 1) {
                                    { stack.removeAt(stack.lastIndex) }
                                } else {
                                    null
                                },
                                videoMenu = { videoId ->
                                    com.morphix.core.designsystem.component.videoMenuEntries(
                                        videoId = videoId,
                                        onQueue = { id, next ->
                                            viewModel.perform(if (next) Action.QueuePlayNext(id) else Action.QueueAdd(id))
                                        },
                                        onAddToCollection = { id -> addToCollectionVideo = id }
                                    )
                                }
                            )
                        }
                        entry<SettingsDestination> {
                            SettingsScreen(
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                onOpenDebug = if (BuildConfig.DEBUG) {
                                    { stack.add(DebugDestination) }
                                } else {
                                    null
                                },
                                onOpenExperienceDebug = if (BuildConfig.DEBUG) {
                                    { stack.add(ExperienceDebugDestination) }
                                } else {
                                    null
                                },
                                menu = shellMenu,
                                onOpenWorkflowRuns = { stack.add(WorkflowRunsDestination) },
                                onOpenDownloads = { stack.add(DownloadsDestination) }
                            )
                        }
                        entry<WorkflowRunsDestination> {
                            WorkflowRunsScreen(
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                menu = shellMenu
                            )
                        }
                        entry<VersionHistoryDestination> {
                            VersionHistoryScreen(
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                menu = shellMenu
                            )
                        }
                        entry<DownloadsDestination> {
                            DownloadsScreen(
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                onPlay = { videoId -> stack.add(VideoDestination(videoId)) },
                                menu = shellMenu
                            )
                        }
                        entry<ExperienceDebugDestination> {
                            ExperienceDebugScreen(onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) })
                        }
                        entry<DebugDestination> {
                            DebugScreen(onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) })
                        }
                        entry<VideoDestination> { destination ->
                            VideoScreen(
                                videoId = destination.videoId,
                                startPositionMs = destination.startMs,
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                onChannelClick = { url -> stack.add(ChannelDestination(url)) },
                                onVideoClick = { videoId -> stack.add(VideoDestination(videoId)) },
                                onFullscreenChange = { fullscreen = it },
                                videoScreen = experience.videoScreen,
                                onAddToCollection = { videoId -> addToCollectionVideo = videoId },
                                onQueue = { videoId, next ->
                                    viewModel.perform(if (next) Action.QueuePlayNext(videoId) else Action.QueueAdd(videoId))
                                }
                            )
                        }
                        entry<ChannelDestination> { destination ->
                            ChannelScreen(
                                channelUrl = destination.url,
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                onVideoClick = { videoId -> stack.add(VideoDestination(videoId)) },
                                videoMenu = { videoId ->
                                    com.morphix.core.designsystem.component.videoMenuEntries(
                                        videoId = videoId,
                                        onQueue = { id, next ->
                                            viewModel.perform(if (next) Action.QueuePlayNext(id) else Action.QueueAdd(id))
                                        },
                                        onAddToCollection = { id -> addToCollectionVideo = id }
                                    )
                                }
                            )
                        }
                    }
                )
                // YouTube-style mini player: the video itself, floating above the bottom bar.
                if (playback.hasVideo && !onVideoScreen && !fullscreen && !inPip) {
                    FloatingMiniPlayer(
                        player = player,
                        info = playback,
                        onExpand = { playback.videoId?.let { stack.add(VideoDestination(it)) } },
                        onPlayPause = viewModel::togglePlayPause,
                        onClose = viewModel::stopPlayback,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 12.dp)
                            .fillMaxWidth(0.5f)
                            .widthIn(max = 280.dp)
                    )
                }
            }
        }

        // Picture-in-picture away from the video screen (the app was left from Home with the mini
        // player playing): the window shows the video alone. The video screen draws its own.
        if (inPip && !onVideoScreen) {
            PictureInPictureVideo(player = player, modifier = Modifier.fillMaxSize())
        }

        if (assistantOpen) {
            AssistantSheet(onDismiss = { assistantOpen = false })
        }

        addToCollectionVideo?.let { videoId ->
            AddToCollectionSheet(videoId = videoId, onDismiss = { addToCollectionVideo = null })
        }

        managedCollection?.let { (collection, change) ->
            ManageCollectionDialog(collection = collection, change = change, onDismiss = { managedCollection = null })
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
    VersionHistoryDestination -> "versions"
    DownloadsDestination -> "downloads"
    WorkflowRunsDestination -> "workflows"
    DebugDestination -> "debug"
    is VideoDestination -> "video"
    is ChannelDestination -> "channel"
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
