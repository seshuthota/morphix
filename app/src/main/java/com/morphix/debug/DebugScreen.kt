package com.morphix.debug

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.Row

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DebugViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val events = remember { mutableStateListOf<String>() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            events.add(0, "${event.at}  $event")
            while (events.size > MAX_EVENTS) events.removeAt(events.lastIndex)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Capability API") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Query") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Events (${events.size})") })
            }
            if (tab == 0) {
                QueryTab(state = state, viewModel = viewModel)
            } else {
                EventTab(events = events, onRefreshFeed = viewModel::refreshFeed)
            }
        }
    }
}

@Composable
private fun QueryTab(state: DebugViewModel.State, viewModel: DebugViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                viewModel.catalog.sources.forEach { source ->
                    FilterChip(
                        selected = state.source == source.name,
                        onClick = { viewModel.selectSource(source.name) },
                        label = { Text(source.name) },
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = state.queryText,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth().height(170.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                ),
                label = { Text("Query JSON") },
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = viewModel::validate) { Text("Validate") }
                Button(onClick = viewModel::run, enabled = !state.isLoading) { Text("Run") }
                TextButton(
                    onClick = viewModel::loadMore,
                    enabled = state.cursor != null && !state.isLoading,
                ) {
                    Text("Load more")
                }
            }
        }
        if (state.isLoading) {
            item { CircularProgressIndicator() }
        }
        if (state.failure != null) {
            item {
                Text(
                    text = state.failure,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        state.errors.forEach { error ->
            item(key = "error_${error.code}_${error.field}") {
                Text(
                    text = "${error.code} · ${error.field}\n${error.message}\n${error.hint}",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        item {
            Text(
                text = "${state.rows.size} row(s)" + (state.cursor?.let { " · cursor present" } ?: ""),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        item { HorizontalDivider() }
        items(state.rows, key = { rowKey(it) }) { row ->
            Text(
                text = MorphixJson.encodeToString(Row.serializer(), row),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                ),
            )
        }
    }
}

@Composable
private fun EventTab(events: List<String>, onRefreshFeed: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onRefreshFeed) { Text("Refresh feed (feed.refreshed)") }
                Text(
                    "The tail shows every application-scoped event, including background playback.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (events.isEmpty()) {
            item { Text("No events yet. Play a video or open a screen.") }
        }
        items(events) { event ->
            Text(
                text = event,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                ),
            )
        }
    }
}

private fun rowKey(row: Row): String = when (row) {
    is Row.Video -> "video_${row.itemIdentity}"
    is Row.Channel -> "channel_${row.id}"
    is Row.Playlist -> "playlist_${row.id}"
    is Row.Collection -> "collection_${row.id}"
    is Row.Day -> "day_${row.day}"
}

private const val MAX_EVENTS = 100
