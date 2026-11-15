package com.morphix.runtime.ui

import androidx.compose.foundation.layout.Box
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
import com.morphix.core.api.MorphixCore
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.ScreenController
import com.morphix.runtime.engine.ScreenSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One per navigation entry; owns that screen's [ScreenController] and its data handles. */
@HiltViewModel
class DynamicScreenViewModel @Inject constructor(
    private val engine: DefinitionEngine,
    private val core: MorphixCore,
) : ViewModel() {
    private var controller: ScreenController? = null

    /**
     * Scroll position lives with the controller, not the nav entry: switching tabs (for example to
     * the debug panel to apply a patch) must not reset it. Lost on process death, like any scroll.
     */
    val gridState: LazyGridState = LazyGridState()

    fun controller(screenId: String): ScreenController {
        controller?.takeIf { it.screenId == screenId }?.let { return it }
        return ScreenController(
            core = core,
            experience = engine.state.map { it.experience }.distinctUntilChanged(),
            screenId = screenId,
            scope = viewModelScope,
        ).also { controller = it }
    }

    fun actions(controller: ScreenController) = RenderActions(
        onItemClick = { nodeId, row -> viewModelScope.launch { controller.itemClick(nodeId, row) } },
        onEmptyAction = { nodeId -> viewModelScope.launch { controller.emptyAction(nodeId) } },
        onSearch = { text -> viewModelScope.launch { controller.search(text) } },
        onRetry = controller::refresh,
    )
}

/**
 * A definition screen inside the app shell. Pass the activity as [stateOwner] so the screen's data
 * handles and scroll position survive tab switches; by default they follow the nav entry.
 */
@Composable
fun DynamicScreen(
    screenId: String,
    modifier: Modifier = Modifier,
    stateOwner: ViewModelStoreOwner? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    viewModel: DynamicScreenViewModel = if (stateOwner != null) {
        hiltViewModel(viewModelStoreOwner = stateOwner, key = "dynamic:$screenId")
    } else {
        hiltViewModel(key = "dynamic:$screenId")
    },
) {
    val controller = viewModel.controller(screenId)
    val snapshot by controller.snapshot.collectAsStateWithLifecycle()
    ScreenContent(
        snapshot = snapshot,
        actions = viewModel.actions(controller),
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
                    when (val body = ScreenLayout.body(screen, snapshot.sources)) {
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
                        is ScreenBody.Grid -> ScreenGrid(body, snapshot, actions, onLoadMore, gridState)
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
        modifier = Modifier.fillMaxSize().testTag("screen-grid"),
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
