package com.morphix.runtime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.Row
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.runtime.definition.CardStyleSpec
import com.morphix.runtime.definition.ListLayout
import com.morphix.runtime.definition.components
import com.morphix.runtime.engine.ScreenController
import com.morphix.runtime.engine.ScreenSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * One per navigation entry; owns that screen's scroll position. The data runtime itself lives in
 * the activity-scoped [com.morphix.runtime.engine.ScreenStateRegistry], keyed by screen and params.
 */
@HiltViewModel
class DynamicScreenViewModel @Inject constructor() : ViewModel() {
    private val gridStates = mutableMapOf<String?, LazyGridState>()

    /**
     * The scroll position of one inner tab ([tabId] null: a screen without them). Each has its own,
     * so scrolling Gaming leaves Home where it was. Lost on process death, like any scroll.
     */
    fun gridState(tabId: String?): LazyGridState = gridStates.getOrPut(tabId) { LazyGridState() }

    fun actions(
        controller: ScreenController,
        onAddToCollection: ((Row.Video) -> Unit)? = null,
        onManageCollection: ((Row.Collection, CollectionChangeKind) -> Unit)? = null,
        onQueue: ((Row.Video, Boolean) -> Unit)? = null,
        onAddChannel: ((Row.Channel) -> Unit)? = null,
        onArrange: ((String) -> Unit)? = null
    ) = RenderActions(
        onArrange = onArrange,
        onItemClick = { nodeId, row -> viewModelScope.launch { controller.itemClick(nodeId, row) } },
        onItemAction = { nodeId, index, row -> viewModelScope.launch { controller.itemAction(nodeId, index, row) } },
        onEmptyAction = { nodeId -> viewModelScope.launch { controller.emptyAction(nodeId) } },
        onButtonAction = { nodeId -> viewModelScope.launch { controller.buttonAction(nodeId) } },
        onSearch = { text -> viewModelScope.launch { controller.search(text) } },
        onParam = controller::setParam,
        onRetry = controller::refresh,
        onSelectTab = controller::selectTab,
        onApplyUpdates = controller::applyUpdates,
        onAddToCollection = onAddToCollection,
        onManageCollection = onManageCollection,
        onQueue = onQueue,
        onAddChannel = onAddChannel,
        onSetNote = { nodeId, row, text -> viewModelScope.launch { controller.setNote(nodeId, row, text) } },
        onMarkPart = { nodeId, row, done -> viewModelScope.launch { controller.markPart(nodeId, row, done) } },
        showsCollection = controller::showsCollection,
        onToggleSubscription = { row -> viewModelScope.launch { controller.toggleSubscription(row) } }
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
    showBrand: Boolean = false,
    /** A back arrow before the title, for screens pushed onto a tab. */
    onBack: (() -> Unit)? = null,
    onAddToCollection: ((Row.Video) -> Unit)? = null,
    onManageCollection: ((Row.Collection, CollectionChangeKind) -> Unit)? = null,
    /** "Play next" ([Boolean] true) and "Add to queue" in video menus; null hides them. */
    onQueue: ((Row.Video, Boolean) -> Unit)? = null,
    /** "Add to folder" in channel menus and the channel header; null hides it. */
    onAddChannel: ((Row.Channel) -> Unit)? = null,
    /** A section's title was held; null turns that off. */
    onArrange: ((String) -> Unit)? = null,
    /** The shell's tabs, under the title; null on a page opened from a tab. */
    tabRow: (@Composable () -> Unit)? = null,
    /** False when [tabRow] already has this screen's own tabs. */
    showInnerTabs: Boolean = true,
    /** Drawn above the content and scrolled away with it. */
    header: (@Composable () -> Unit)? = null,
    viewModel: DynamicScreenViewModel = if (stateOwner != null) {
        hiltViewModel(viewModelStoreOwner = stateOwner, key = "dynamic:${controller.screenId}:${controller.params}")
    } else {
        hiltViewModel(key = "dynamic:${controller.screenId}:${controller.params}")
    }
) {
    val snapshot by controller.snapshot.collectAsStateWithLifecycle()
    // A tap on the tab (see ScreenController.showLatest) brings the list back to its top.
    val scrollRequest by controller.scrollToTop.collectAsState()
    var seenRequest by remember { mutableStateOf(scrollRequest) }
    LaunchedEffect(scrollRequest) {
        if (scrollRequest != seenRequest) {
            seenRequest = scrollRequest
            viewModel.gridState(scrollRequest.tabId).animateScrollToItem(0)
        }
    }
    ScreenContent(
        snapshot = snapshot,
        actions = viewModel.actions(controller, onAddToCollection, onManageCollection, onQueue, onAddChannel, onArrange),
        onRefresh = controller::refresh,
        onLoadMore = controller::loadMore,
        modifier = modifier,
        gridState = viewModel.gridState(snapshot.selectedTabId),
        topBarActions = topBarActions,
        showBrand = showBrand,
        onBack = onBack,
        tabRow = tabRow,
        showInnerTabs = showInnerTabs,
        header = header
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
    /** The accent play mark before the title: for a tab's first screen, not for pushed ones. */
    showBrand: Boolean = false,
    onBack: (() -> Unit)? = null,
    tabRow: (@Composable () -> Unit)? = null,
    showInnerTabs: Boolean = true,
    header: (@Composable () -> Unit)? = null
) {
    val screen = snapshot.screen
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // A channel page is titled with the channel's name once its header has loaded.
    val headerName = screen?.root?.components()
        ?.firstOrNull { it.component == com.morphix.runtime.definition.ComponentNames.CHANNEL_HEADER }
        ?.let { node -> snapshot.sources[node.id]?.rows?.filterIsInstance<com.morphix.core.api.Row.Channel>()?.firstOrNull()?.name }
    // The top bar slides away while scrolling down and comes back on the first scroll up.
    val topBarScroll = TopAppBarDefaults.enterAlwaysScrollBehavior().takeIf { LocalHideBarsOnScroll.current }
    // Another inner tab opens at a place of its own: bars hidden by the last one's scrolling come back.
    LaunchedEffect(snapshot.selectedTabId) { topBarScroll?.state?.heightOffset = 0f }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalScreenParams provides snapshot.params,
        LocalOpenedOnTop provides (onBack != null)
    ) {
        Scaffold(
            modifier = if (topBarScroll != null) modifier.nestedScroll(topBarScroll.nestedScrollConnection) else modifier,
            topBar = {
                // Pull down to refresh; the bar keeps only the title and the shell's actions.
                Column {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (showBrand) BrandMark(Modifier.padding(end = 6.dp))
                                Text(
                                    text = headerName ?: screen?.title ?: "Morphix",
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.5).sp,
                                    maxLines = 1
                                )
                            }
                        },
                        navigationIcon = {
                            if (onBack != null) {
                                androidx.compose.material3.IconButton(onClick = onBack) {
                                    androidx.compose.material3.Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back"
                                    )
                                }
                            }
                        },
                        actions = { topBarActions() },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            scrolledContainerColor = MaterialTheme.colorScheme.surface
                        ),
                        scrollBehavior = topBarScroll
                    )
                    tabRow?.let { row -> Box(Modifier.collapsingWith(topBarScroll)) { row() } }
                }
            }
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = snapshot.isRefreshing,
                onRefresh = onRefresh,
                // The list runs on behind the system's bar and ends above it.
                modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
            ) {
                val bottomInset = padding.calculateBottomPadding()
                when {
                    !snapshot.loaded -> LoadingState(Modifier.fillMaxSize())

                    screen == null -> EmptyState(
                        title = "Screen not found",
                        message = "This tab points at a screen the current experience does not define.",
                        modifier = Modifier.fillMaxSize().testTag("missing-screen")
                    )

                    else -> CompositionLocalProvider(LocalSources provides snapshot.sources) {
                        when (val body = ScreenLayout.body(screen, snapshot.sources, snapshot.selectedTabId)) {
                            ScreenBody.FullLoading -> UnderHeader(header) {
                                LoadingState(Modifier.fillMaxSize().testTag("full-loading"))
                            }

                            is ScreenBody.FullError -> UnderHeader(header) {
                                ErrorState(
                                    error = body.error,
                                    onRetry = actions.onRetry,
                                    modifier = Modifier.fillMaxSize().testTag("full-error")
                                )
                            }

                            is ScreenBody.FullEmpty -> UnderHeader(header) {
                                EmptyState(
                                    title = "Nothing here yet",
                                    message = body.message,
                                    actionLabel = body.actionLabel,
                                    onAction = body.actionLabel?.let { { actions.onEmptyAction(body.nodeId) } },
                                    modifier = Modifier.fillMaxSize().testTag("full-empty")
                                )
                            }

                            is ScreenBody.Grid -> Column(Modifier.fillMaxSize()) {
                                if (body.tabs.isNotEmpty() && showInnerTabs) {
                                    InnerTabs(body.tabs, body.selectedTabId, actions.onSelectTab)
                                }
                                Box(Modifier.weight(1f)) {
                                    ScreenGrid(body, snapshot, actions, onLoadMore, gridState, bottomInset, header, Modifier.fillMaxSize())
                                    // Below the tabs, so it never covers one.
                                    NewItemsOffer(
                                        snapshot = snapshot,
                                        onShow = {
                                            actions.onApplyUpdates()
                                            scope.launch { gridState.animateScrollToItem(0) }
                                        },
                                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Slides away with the title bar, and comes back with it. */
@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.collapsingWith(bar: TopAppBarScrollBehavior?): Modifier = if (bar == null) {
    this
} else {
    clipToBounds().layout { measurable, constraints ->
        val row = measurable.measure(constraints)
        val shown = (row.height * (1f - bar.state.collapsedFraction)).roundToInt()
        layout(row.width, shown) { row.place(0, shown - row.height) }
    }
}

@Composable
private fun UnderHeader(header: (@Composable () -> Unit)?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        header?.invoke()
        Box(Modifier.weight(1f)) { content() }
    }
}

/** A screen's own tabs, as chips: the row of names above them is the app's. */
@Composable
private fun InnerTabs(tabs: List<GridTab>, selectedId: String?, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tabs.forEach { tab ->
            FilterChip(
                selected = tab.id == selectedId,
                onClick = { onSelect(tab.id) },
                label = { Text(tab.title, style = MaterialTheme.typography.labelLarge) },
                modifier = Modifier.testTag("tab:${tab.id}")
            )
        }
    }
}

/** The pill, when a list on this screen has something new near its top; a reshuffle waits for a refresh. */
@Composable
private fun NewItemsOffer(snapshot: ScreenSnapshot, onShow: () -> Unit, modifier: Modifier = Modifier) {
    val waiting = snapshot.sources.values.mapNotNull { it.pending }.filter { it.newRows.isNotEmpty() }
    NewItemsPill(
        visible = waiting.isNotEmpty(),
        avatars = waiting.flatMap { it.newRows }
            .filterIsInstance<com.morphix.core.api.Row.Video>()
            .mapNotNull { it.channelAvatarUrl }
            .distinct()
            .take(3),
        onClick = onShow,
        modifier = modifier
    )
}

/**
 * "New videos": a newer list arrived in the background. The list on screen stays as it is until
 * this is tapped, so nothing moves while the user reads.
 */
@Composable
private fun NewItemsPill(visible: Boolean, avatars: List<String>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it },
        modifier = modifier
    ) {
        val accent = LocalThemeTokens.current.accent
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .shadow(6.dp, RoundedCornerShape(50))
                .background(accent, RoundedCornerShape(50))
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onClick)
                .padding(start = 12.dp, end = if (avatars.isEmpty()) 14.dp else 6.dp, top = 6.dp, bottom = 6.dp)
                .testTag("new-items")
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.size(18.dp)
            )
            if (avatars.isEmpty()) {
                Text(
                    "New videos",
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 6.dp)
                )
            } else {
                Row(modifier = Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    avatars.forEach { url ->
                        com.morphix.core.designsystem.image.MorphixAsyncImage(
                            url = url,
                            contentDescription = null,
                            modifier = Modifier
                                .size(30.dp)
                                .border(2.dp, accent, CircleShape)
                                .clip(CircleShape)
                        )
                    }
                }
            }
        }
    }
}

/** A small rounded play mark in the accent colour, shown before a top-level screen's title. */
@Composable
private fun BrandMark(modifier: Modifier = Modifier) {
    val accent = LocalThemeTokens.current.accent
    // The Morphix mark, as on the launcher icon: a rounded hexagon in the accent with a play triangle.
    androidx.compose.foundation.Canvas(modifier = modifier.size(26.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension / 2f
        // Corners rounded with a quadratic curve through each vertex, as in ic_launcher_foreground.
        val corners = (0 until 6).map { i ->
            val angle = Math.toRadians(-90.0 + 60.0 * i)
            androidx.compose.ui.geometry.Offset(
                cx + radius * kotlin.math.cos(angle).toFloat(),
                cy + radius * kotlin.math.sin(angle).toFloat()
            )
        }
        val round = radius * 0.23f
        fun toward(from: androidx.compose.ui.geometry.Offset, to: androidx.compose.ui.geometry.Offset) =
            from + (to - from) * (round / (to - from).getDistance())
        val hexagon = androidx.compose.ui.graphics.Path().apply {
            corners.forEachIndexed { i, corner ->
                val start = toward(corner, corners[(i + 5) % 6])
                val end = toward(corner, corners[(i + 1) % 6])
                if (i == 0) moveTo(start.x, start.y) else lineTo(start.x, start.y)
                quadraticTo(corner.x, corner.y, end.x, end.y)
            }
            close()
        }
        drawPath(hexagon, accent)
        val play = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - radius * 0.23f, cy - radius * 0.42f)
            lineTo(cx - radius * 0.23f, cy + radius * 0.42f)
            lineTo(cx + radius * 0.48f, cy)
            close()
        }
        drawPath(play, Color.White)
    }
}

private const val HEADER_KEY = "screen-header"

@Composable
private fun ScreenGrid(
    body: ScreenBody.Grid,
    snapshot: ScreenSnapshot,
    actions: RenderActions,
    onLoadMore: (String) -> Unit,
    state: LazyGridState,
    bottomInset: Dp,
    header: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier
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
    // arriving after "Latest"). A user at the top stays at the top. The state outlives this page
    // and knows what it showed last, so this holds too for content that came while away.
    val firstKey = if (header != null) HEADER_KEY else body.items.firstOrNull()?.key
    Snapshot.withoutReadObservation {
        val shownFirst = state.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        val atTop = state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0
        if (atTop && shownFirst != null && shownFirst != firstKey) state.requestScrollToItem(0)
    }
    val feedColumns = feedColumnsFor(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)
    LazyVerticalGrid(
        columns = GridCells.Fixed(GRID_TRACKS),
        contentPadding = PaddingValues(
            start = if (feedColumns > 1) 8.dp else 0.dp,
            end = if (feedColumns > 1) 8.dp else 0.dp,
            bottom = 24.dp + bottomInset
        ),
        state = state,
        modifier = modifier.fillMaxSize().testTag("screen-grid")
    ) {
        if (header != null) item(key = HEADER_KEY, span = { GridItemSpan(GRID_TRACKS) }, contentType = "header") { header() }
        snapshot.refreshError?.takeIf { paginating != null }?.let { message ->
            item(key = "refresh-error", span = { GridItemSpan(GRID_TRACKS) }, contentType = "banner") {
                Text(
                    text = "Showing cached videos. Pull to retry. ($message)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
        }
        body.items.forEach { original ->
            val gridItem = original.inFeedColumns(feedColumns)
            item(key = gridItem.key, span = { GridItemSpan(gridItem.span) }, contentType = gridItem.contentType) {
                RenderedGridItem(gridItem, actions)
            }
        }
    }
}

/**
 * How many columns a feed list uses at this width: one on a phone held upright, two on a small
 * tablet, three on a phone in landscape or a large screen, so a row fits between the bars.
 */
internal fun feedColumnsFor(widthDp: Int): Int = when {
    widthDp >= 840 -> 3
    widthDp >= 600 -> 2
    else -> 1
}

/** A full-width feed card becomes one cell of [columns]; everything else is unchanged. */
internal fun GridItem.inFeedColumns(columns: Int): GridItem = if (columns > 1 && this is GridItem.Video && spec.layout == ListLayout.List &&
    spec.cardStyle == CardStyleSpec.Feed && span == GRID_TRACKS
) {
    copy(span = GRID_TRACKS / columns)
} else {
    this
}
