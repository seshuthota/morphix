package com.morphix.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.ChannelRow
import com.morphix.core.designsystem.component.ChannelRowProps
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.FilterChipRow
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

private val filterLabels = listOf("All", "Videos", "Channels")
private val filters = listOf(SearchFilter.All, SearchFilter.Videos, SearchFilter.Channels)

@Composable
fun SearchScreen(
    onVideoClick: (videoId: String) -> Unit,
    onChannelClick: (channelUrl: String) -> Unit,
    modifier: Modifier = Modifier,
    /** A query handed over by a SearchBar elsewhere; submitted once, then consumed. */
    initialQuery: String? = null,
    onInitialQueryConsumed: () -> Unit = {},
    menu: @Composable () -> Unit = {},
    /** Shows a back arrow before the field; null when Search is the first screen of its stack. */
    onBack: (() -> Unit)? = null,
    /** Entries for a video's ⋮ menu (queue, collection); empty hides the menu. */
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>> = { emptyList() },
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(initialQuery) {
        if (!initialQuery.isNullOrBlank()) {
            viewModel.submit(initialQuery)
            onInitialQueryConsumed()
        }
    }
    var text by remember(state.query) { mutableStateOf(state.query) }

    SearchContent(
        state = state,
        text = text,
        onTextChange = {
            text = it
            viewModel.onQueryChange(it)
        },
        onClear = {
            text = ""
            viewModel.onQueryChange("")
        },
        onSubmit = {
            viewModel.submit(text)
        },
        onFilterSelect = { viewModel.setFilter(filters[it]) },
        onSuggestionSelect = {
            text = it
            viewModel.submit(it)
        },
        onRecentSelect = { viewModel.submit(it) },
        onRecentRemove = viewModel::removeRecent,
        onRecentClear = viewModel::clearRecent,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onVideoClick = onVideoClick,
        onChannelClick = onChannelClick,
        modifier = modifier,
        menu = menu,
        onBack = onBack,
        videoMenu = videoMenu,
    )
}

@Composable
internal fun SearchContent(
    state: SearchUiState,
    text: String,
    onTextChange: (String) -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    onFilterSelect: (Int) -> Unit,
    onSuggestionSelect: (String) -> Unit,
    onRecentSelect: (String) -> Unit,
    onRecentRemove: (String) -> Unit,
    onRecentClear: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onVideoClick: (String) -> Unit,
    onChannelClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
    onBack: (() -> Unit)? = null,
    /** Entries for a video's ⋮ menu (queue, collection); empty hides the menu. */
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>> = { emptyList() },
) {
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    LaunchedEffect(listState, state.results.size, state.hasMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= state.results.size - 3 }
            .collect { onLoadMore() }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                    // A filled pill, like the YouTube search field; no underline or box outline.
                    TextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Search YouTube") },
                        singleLine = true,
                        shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (text.isNotEmpty()) {
                                IconButton(onClick = onClear) {
                                    Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            focusManager.clearFocus()
                            onSubmit()
                        }),
                    )
                    menu()
                }
                FilterChipRow(
                    labels = filterLabels,
                    selectedIndex = filters.indexOf(state.filter),
                    onSelect = onFilterSelect,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.suggestions.isNotEmpty() -> SuggestionList(
                    suggestions = state.suggestions,
                    onSelect = {
                        focusManager.clearFocus()
                        onSuggestionSelect(it)
                    },
                )

                state.isSearching -> LoadingState(Modifier.fillMaxSize())

                state.error != null -> ErrorState(
                    error = state.error,
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxSize(),
                )

                !state.hasSearched -> RecentSearches(
                    recent = state.recent,
                    onSelect = onRecentSelect,
                    onRemove = onRecentRemove,
                    onClear = onRecentClear,
                )

                state.results.isEmpty() -> EmptyState(
                    title = "No results",
                    message = "Nothing matched \"${state.submittedQuery}\". Try different words.",
                    modifier = Modifier.fillMaxSize(),
                )

                else -> SearchResults(
                    state = state,
                    listState = listState,
                    onVideoClick = onVideoClick,
                    onChannelClick = onChannelClick,
                    videoMenu = videoMenu,
                )
            }
        }
    }
}

@Composable
private fun SearchResults(
    state: SearchUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onVideoClick: (String) -> Unit,
    onChannelClick: (String) -> Unit,
    videoMenu: (videoId: String) -> List<Pair<String, () -> Unit>>,
) {
    val channels = state.results.filterIsInstance<SearchResultItem.Channel>()
    val videos = state.results.filterIsInstance<SearchResultItem.Video>()
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (channels.isNotEmpty()) {
            item(key = "channels_header", contentType = "header") {
                SectionHeader(title = "Channels")
            }
            items(channels, key = { "channel_${it.item.id}" }, contentType = { "channel" }) { result ->
                ChannelRow(
                    props = ChannelRowProps(showSubscribeButton = false, showSubscriberCount = true),
                    channel = result.item,
                    onClick = { onChannelClick(result.item.url) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (videos.isNotEmpty()) {
            item(key = "videos_header", contentType = "header") {
                SectionHeader(title = "Videos")
            }
            items(videos, key = { "video_${it.item.id}" }, contentType = { "video" }) { result ->
                VideoCard(
                    props = VideoCardProps(style = CardStyle.Compact),
                    video = result.item,
                    onClick = { onVideoClick(result.item.id) },
                    onChannelClick = result.item.channelUrl?.let { url -> { onChannelClick(url) } },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    menu = videoMenu(result.item.id).takeIf { it.isNotEmpty() }?.let { entries ->
                        { com.morphix.core.designsystem.component.VideoItemMenu(entries) }
                    },
                )
            }
        }
        if (state.isLoadingMore) {
            item(key = "loading_more", contentType = "loading") {
                LoadingState()
            }
        }
    }
}

@Composable
private fun SuggestionList(
    suggestions: List<String>,
    onSelect: (String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(suggestions, key = { it }, contentType = { "suggestion" }) { suggestion ->
            ListItem(
                headlineContent = { Text(suggestion) },
                leadingContent = { Icon(Icons.Filled.Search, contentDescription = null) },
                modifier = Modifier.clickable { onSelect(suggestion) },
            )
        }
    }
}

@Composable
private fun RecentSearches(
    recent: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (recent.isEmpty()) {
        EmptyState(
            title = "Search",
            message = "Find videos and channels. Suggestions appear as you type.",
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Recent searches", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClear) { Text("Clear") }
        }
        LazyColumn {
            items(recent, key = { it }, contentType = { "recent" }) { query ->
                ListItem(
                    headlineContent = { Text(query) },
                    leadingContent = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingContent = {
                        TextButton(onClick = { onRemove(query) }) { Text("Remove") }
                    },
                    modifier = Modifier.clickable { onSelect(query) },
                )
                HorizontalDivider()
            }
        }
    }
}
