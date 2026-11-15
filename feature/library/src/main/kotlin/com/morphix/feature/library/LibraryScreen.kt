package com.morphix.feature.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem

@Composable
fun LibraryScreen(
    onVideoClick: (videoId: String, startPositionMs: Long) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            result.data?.data?.let(viewModel::import)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::export) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    LibraryContent(
        state = state,
        snackbar = snackbar,
        onImportClick = {
            importLauncher.launch(
                android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(
                        android.content.Intent.EXTRA_MIME_TYPES,
                        arrayOf(
                            "application/json",
                            "text/csv",
                            "text/comma-separated-values",
                            "text/plain",
                        ),
                    )
                    putExtra(
                        android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        "content://com.android.externalstorage.documents/document/primary%3ADownload".toUri(),
                    )
                },
            )
        },
        onExportClick = { exportLauncher.launch("morphix-subscriptions.json") },
        onOpenSettings = onOpenSettings,
        onVideoClick = onVideoClick,
        onChannelClick = onChannelClick,
        onDeleteHistory = viewModel::deleteHistory,
        onClearHistory = viewModel::clearHistory,
        onUnsubscribe = viewModel::unsubscribe,
        modifier = modifier,
        menu = menu,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryContent(
    state: LibraryUiState,
    snackbar: SnackbarHostState,
    onImportClick: () -> Unit,
    onExportClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onVideoClick: (videoId: String, startPositionMs: Long) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onUnsubscribe: (String) -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Library") },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                    menu()
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "transfer", contentType = "transfer") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(onClick = onImportClick, enabled = !state.isImporting) {
                        Text(if (state.isImporting) "Importing…" else "Import")
                    }
                    OutlinedButton(
                        onClick = onExportClick,
                        enabled = !state.isExporting && state.subscriptions.isNotEmpty(),
                    ) {
                        Text(if (state.isExporting) "Exporting…" else "Export")
                    }
                }
            }

            state.sections.forEach { section ->
                when (section) {
                    LibrarySectionId.History -> {
                        item(key = "history_header", contentType = "header") {
                            Column {
                                SectionHeader(title = "Watch history")
                                if (state.history.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        TextButton(onClick = onClearHistory) { Text("Clear all") }
                                    }
                                }
                            }
                        }
                        if (state.history.isEmpty()) {
                            item(key = "history_empty", contentType = "empty") {
                                EmptyState(
                                    title = "Nothing watched yet",
                                    message = "Videos you watch appear here, with your position saved.",
                                )
                            }
                        } else {
                            items(
                                state.history,
                                key = { "history_${it.videoId}" },
                                contentType = { "history" },
                            ) { entry ->
                                HistoryRow(
                                    entry = entry,
                                    onClick = { onVideoClick(entry.videoId, entry.positionMs) },
                                    onDelete = { onDeleteHistory(entry.videoId) },
                                )
                            }
                        }
                    }

                    LibrarySectionId.Subscriptions -> {
                        item(key = "subs_header", contentType = "header") {
                            SectionHeader(title = "Subscriptions (${state.subscriptions.size})")
                        }
                        if (state.subscriptions.isEmpty()) {
                            item(key = "subs_empty", contentType = "empty") {
                                EmptyState(
                                    title = "No subscriptions",
                                    message = "Import a NewPipe or YouTube Takeout file, or subscribe " +
                                        "from a channel page.",
                                )
                            }
                        } else {
                            items(
                                state.subscriptions,
                                key = { "sub_${it.channelId}" },
                                contentType = { "subscription" },
                            ) { subscription ->
                                ListItem(
                                    headlineContent = { Text(subscription.name) },
                                    supportingContent = { Text(subscription.url) },
                                    trailingContent = {
                                        TextButton(onClick = { onUnsubscribe(subscription.channelId) }) {
                                            Text("Unsubscribe")
                                        }
                                    },
                                    modifier = Modifier.clickable {
                                        onChannelClick(subscription.url)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VideoCard(
            props = VideoCardProps(style = CardStyle.Compact, showUploadDate = false),
            video = entry.toVideoItem(),
            onClick = onClick,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = "Remove from history")
        }
    }
}

private fun HistoryEntry.toVideoItem(): VideoItem = VideoItem(
    id = videoId,
    url = "https://www.youtube.com/watch?v=$videoId",
    title = title,
    channelName = channelName,
    channelUrl = channelUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationMs / 1000,
)
