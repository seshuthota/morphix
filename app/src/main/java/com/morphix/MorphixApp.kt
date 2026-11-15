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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import com.morphix.core.designsystem.DarkMode

import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.designsystem.ThemeProps
import com.morphix.core.api.AppEvent
import com.morphix.core.api.UiCommand
import com.morphix.core.designsystem.component.MiniPlayerBar
import com.morphix.core.designsystem.component.MiniPlayerProps
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.ThemeMode
import com.morphix.debug.DebugScreen
import com.morphix.feature.channel.ChannelScreen
import com.morphix.feature.home.HomeScreen
import com.morphix.feature.library.LibraryScreen
import com.morphix.feature.search.SearchScreen
import com.morphix.feature.settings.SettingsScreen
import com.morphix.feature.video.VideoScreen
import com.morphix.navigation.ChannelDestination
import com.morphix.navigation.DebugDestination
import com.morphix.navigation.HomeDestination
import com.morphix.navigation.LibraryDestination
import com.morphix.navigation.SearchDestination
import com.morphix.navigation.SettingsDestination
import com.morphix.navigation.VideoDestination
import kotlinx.coroutines.launch

private enum class AppTab(
    val label: String,
    val icon: ImageVector,
    val root: NavKey,
) {
    Home("Home", Icons.Filled.Home, HomeDestination),
    Search("Search", Icons.Filled.Search, SearchDestination),
    Library("Library", Icons.AutoMirrored.Filled.List, LibraryDestination),
}

@Composable
fun MorphixApp(viewModel: AppViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val pendingLink by viewModel.pendingLink.collectAsStateWithLifecycle()

    val themeProps = ThemeProps(
        darkMode = when (settings.themeMode) {
            ThemeMode.System -> DarkMode.System
            ThemeMode.Light -> DarkMode.Light
            ThemeMode.Dark -> DarkMode.Dark
        },
        dynamicColor = settings.dynamicColor,
    )
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val useDark = when (settings.themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    MorphixTheme(themeProps) {
        val context = LocalContext.current
        val activity = remember(context) { context.findActivity() }
        androidx.compose.runtime.SideEffect {
            val window = activity?.window ?: return@SideEffect
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.isAppearanceLightStatusBars = !useDark
            controller.isAppearanceLightNavigationBars = !useDark
        }
        val homeStack = rememberNavBackStack(HomeDestination)
        val searchStack = rememberNavBackStack(SearchDestination)
        val libraryStack = rememberNavBackStack(LibraryDestination)
        var tab by rememberSaveable { mutableStateOf(AppTab.Home) }
        var fullscreen by remember { mutableStateOf(false) }

        val stack: NavBackStack<NavKey> = when (tab) {
            AppTab.Home -> homeStack
            AppTab.Search -> searchStack
            AppTab.Library -> libraryStack
        }
        val current = stack.lastOrNull()
        val onVideoScreen = current is VideoDestination
        val lifecycleOwner = LocalLifecycleOwner.current
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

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

        LaunchedEffect(pendingLink, tab) {
            val link = pendingLink ?: return@LaunchedEffect
            when (link) {
                is ParsedLink.Video -> stack.add(
                    VideoDestination(link.videoId, link.startMs),
                )
                is ParsedLink.Channel -> stack.add(ChannelDestination(link.url))
            }
            viewModel.consumePendingLink()
        }

        // Navigation actions are rejected unless the shell is resumed and collecting.
        LaunchedEffect(lifecycleOwner, tab) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.uiCommands.collect { command ->
                    when (command) {
                        is UiCommand.Navigate -> when (command.screen) {
                            "home" -> tab = AppTab.Home
                            "search" -> tab = AppTab.Search
                            "library" -> tab = AppTab.Library
                        }

                        is UiCommand.OpenVideo -> stack.add(
                            VideoDestination(command.videoId, command.startMs ?: 0L),
                        )

                        is UiCommand.OpenChannel -> stack.add(ChannelDestination(command.url))

                        UiCommand.Back -> if (stack.size > 1) {
                            stack.removeAt(stack.lastIndex)
                        } else if (tab != AppTab.Home) {
                            tab = AppTab.Home
                        }

                        is UiCommand.ShowMessage -> scope.launch {
                            snackbar.showSnackbar(command.text)
                        }
                    }
                }
            }
        }

        // Autoplay keeps playing in the background; on the video screen the destination follows it.
        LaunchedEffect(lifecycleOwner, tab) {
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
                if (!fullscreen) {
                    Column {
                        if (playback.hasVideo && !onVideoScreen) {
                            MiniPlayerBar(
                                props = MiniPlayerProps(),
                                info = playback,
                                onExpand = {
                                    playback.videoId?.let { stack.add(VideoDestination(it)) }
                                },
                                onPlayPause = viewModel::togglePlayPause,
                                onDismiss = viewModel::stopPlayback,
                            )
                        }
                        NavigationBar {
                            AppTab.entries.forEach { item ->
                                NavigationBarItem(
                                    selected = tab == item,
                                    onClick = {
                                        if (tab == item) {
                                            while (stack.size > 1) stack.removeAt(stack.lastIndex)
                                        } else {
                                            tab = item
                                        }
                                    },
                                    icon = { Icon(item.icon, contentDescription = item.label) },
                                    label = { Text(item.label) },
                                )
                            }
                        }
                    }
                }
            },
        ) { padding ->
            val contentPadding = if (fullscreen) PaddingValues(0.dp) else padding
            Box(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
                NavDisplay(
                    backStack = stack,
                    onBack = {
                        when {
                            stack.size > 1 -> stack.removeAt(stack.lastIndex)
                            tab != AppTab.Home -> tab = AppTab.Home
                            else -> activity?.finish()
                        }
                    },
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                    entryProvider = entryProvider {
                        entry<HomeDestination> {
                            HomeScreen(
                                onVideoClick = { videoId, _ ->
                                    stack.add(VideoDestination(videoId))
                                },
                                onChannelClick = { url -> stack.add(ChannelDestination(url)) },
                                onOpenLibrary = { tab = AppTab.Library },
                            )
                        }
                        entry<SearchDestination> {
                            SearchScreen(
                                onVideoClick = { videoId -> stack.add(VideoDestination(videoId)) },
                                onChannelClick = { url -> stack.add(ChannelDestination(url)) },
                            )
                        }
                        entry<LibraryDestination> {
                            LibraryScreen(
                                onVideoClick = { videoId, startMs ->
                                    stack.add(VideoDestination(videoId, startMs))
                                },
                                onChannelClick = { url -> stack.add(ChannelDestination(url)) },
                                onOpenSettings = { stack.add(SettingsDestination) },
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
                            )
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
                            )
                        }
                        entry<ChannelDestination> { destination ->
                            ChannelScreen(
                                channelUrl = destination.url,
                                onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                onVideoClick = { videoId -> stack.add(VideoDestination(videoId)) },
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun NotificationPermissionRequest() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private fun NavKey.screenId(): String = when (this) {
    HomeDestination -> "home"
    SearchDestination -> "search"
    LibraryDestination -> "library"
    SettingsDestination -> "settings"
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
