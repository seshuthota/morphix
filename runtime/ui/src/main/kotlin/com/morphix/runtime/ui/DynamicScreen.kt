package com.morphix.runtime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.Row
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.runtime.engine.ScreenController
import com.morphix.runtime.engine.ScreenSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * One per navigation entry; owns that screen's scroll position. The data runtime itself lives in
 * the activity-scoped [com.morphix.runtime.engine.ScreenStateRegistry], keyed by screen and params.
 */
@HiltViewModel
class DynamicScreenViewModel @Inject constructor() : ViewModel() {
    /** Scroll position survives tab switches; lost on process death, like any scroll. */
    val gridState: LazyGridState = LazyGridState()

    fun actions(
        controller: ScreenController,
        onAddToCollection: ((Row.Video) -> Unit)? = null,
        onManageCollection: ((Row.Collection, CollectionChangeKind) -> Unit)? = null,
    ) = RenderActions(
        onItemClick = { nodeId, row -> viewModelScope.launch { controller.itemClick(nodeId, row) } },
        onItemAction = { nodeId, index, row -> viewModelScope.launch { controller.itemAction(nodeId, index, row) } },
        onEmptyAction = { nodeId -> viewModelScope.launch { controller.emptyAction(nodeId) } },
        onButtonAction = { nodeId -> viewModelScope.launch { controller.buttonAction(nodeId) } },
        onSearch = { text -> viewModelScope.launch { controller.search(text) } },
        onRetry = controller::refresh,
        onSelectTab = controller::selectTab,
        onAddToCollection = onAddToCollection,
        onManageCollection = onManageCollection,
    )
}

/**
 * A definition screen inside the app shell. [controller] comes from the shell's registry, so data
 * handles and screen state are shared and released with the back stacks.
 */
@Composable
fun DynamicScreen(
    controller: ScreenController,
    modifier: Modifier = Modifier,
    stateOwner: ViewModelStoreOwner? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    onAddToCollection: ((Row.Video) -> Unit)? = null,
    onManageCollection: ((Row.Collection, CollectionChangeKind) -> Unit)? = null,
    viewModel: DynamicScreenViewModel = if (stateOwner != null) {
        hiltViewModel(viewModelStoreOwner = stateOwner, key = "dynamic:${controller.screenId}:${controller.params}")
    } else {
        hiltViewModel(key = "dynamic:${controller.screenId}:${controller.params}")
    },
) {
    val snapshot by controller.snapshot.collectAsStateWithLifecycle()
    ScreenContent(
        snapshot = snapshot,
        actions = viewModel.actions(controller, onAddToCollection, onManageCollection),
        onRefresh = controller::refresh,
        onLoadMore = controller::loadMore,
        modifier = modifier,
        gridState = viewModel.gridState,
        topBarActions = topBarActions,
    )
}

/**
 * Stateless renderer: one lazy vertical grid per screen (12 tracks), pull-to-refresh, and the
 * full-page states owned by the paginating list. [gridState] is hoisted so a definition patch, or a
 * switch to a full-page state and back, never resets the scroll position.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenContent(
    snapshot: ScreenSnapshot,
    actions: RenderActions,
    onRefresh: () -> Unit,
    onLoadMore: (nodeId: String) -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    topBarActions: @Composable RowScope.() -> Unit = {},
) {
    val screen = snapshot.screen
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(screen?.title ?: "Morphix") },
                actions = {
                    topBarActions()
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = snapshot.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                !snapshot.loaded -> LoadingState(Modifier.fillMaxSize())
                screen == null -> EmptyState(
                    title = "Screen not found",
                    message = "This tab points at a screen the current experience does not define.",
                    modifier = Modifier.fillMaxSize().testTag("missing-screen"),
                )
                else -> CompositionLocalProvider(LocalSources provides snapshot.sources) {
                    when (val body = ScreenLayout.body(screen, snapshot.sources, snapshot.selectedTabId)) {
                        ScreenBody.FullLoading -> LoadingState(Modifier.fillMaxSize().testTag("full-loading"))
                        is ScreenBody.FullError -> ErrorState(
                            error = body.error,
                            onRetry = actions.onRetry,
                            modifier = Modifier.fillMaxSize().testTag("full-error"),
                        )
                        is ScreenBody.FullEmpty -> EmptyState(
                            title = "Nothing here yet",
                            message = body.message,
                            actionLabel = body.actionLabel,
                            onAction = body.actionLabel?.let { { actions.onEmptyAction(body.nodeId) } },
                            modifier = Modifier.fillMaxSize().testTag("full-empty"),
                        )
                        is ScreenBody.Grid -> Column(Modifier.fillMaxSize()) {
                            if (body.tabs.isNotEmpty()) {
                                TabRow(selectedTabIndex = body.tabs.indexOfFirst { it.id == body.selectedTabId }.coerceAtLeast(0)) {
                                    body.tabs.forEach { tab ->
                                        Tab(
                                            selected = tab.id == body.selectedTabId,
                                            onClick = { actions.onSelectTab(tab.id) },
                                            text = { Text(tab.title) },
                                            modifier = Modifier.testTag("tab:${tab.id}"),
                                        )
                                    }
                                }
                            }
                            ScreenGrid(body, snapshot, actions, onLoadMore, gridState, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenGrid(
    body: ScreenBody.Grid,
    snapshot: ScreenSnapshot,
    actions: RenderActions,
    onLoadMore: (String) -> Unit,
    state: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val paginating = body.paginatingNodeId
    val canLoadMore = paginating?.let { snapshot.sources[it]?.canLoadMore } == true
    val latestLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state, paginating, canLoadMore) {
        if (paginating == null || !canLoadMore) return@LaunchedEffect
        snapshotFlow {
            val info = state.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 4
        }.distinctUntilChanged().collect { nearEnd -> if (nearEnd) latestLoadMore(paginating) }
    }
    // Lazy grids keep the first visible item by key. That is what keeps scroll across a patch,
    // but at the very top it would hide content that loads above (a "Continue watching" section
    // arriving after "Latest"). A user at the top stays at the top.
    val firstKey = body.items.firstOrNull()?.key
    val lastFirstKey = remember { arrayOfNulls<Any>(1) }
    if (lastFirstKey[0] != firstKey) {
        if (lastFirstKey[0] != null && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) {
            state.requestScrollToItem(0)
        }
        lastFirstKey[0] = firstKey
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(GRID_TRACKS),
        state = state,
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = modifier.fillMaxSize().testTag("screen-grid"),
    ) {
        snapshot.refreshError?.takeIf { paginating != null }?.let { message ->
            item(key = "refresh-error", span = { GridItemSpan(GRID_TRACKS) }, contentType = "banner") {
                Text(
                    text = "Showing cached videos. Pull to retry. ($message)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        body.items.forEach { gridItem ->
            item(key = gridItem.key, span = { GridItemSpan(gridItem.span) }, contentType = gridItem.contentType) {
                RenderedGridItem(gridItem, actions)
            }
        }
    }
}
