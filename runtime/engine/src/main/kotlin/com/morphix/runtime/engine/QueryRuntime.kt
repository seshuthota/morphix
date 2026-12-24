package com.morphix.runtime.engine

import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.SourceKind
import com.morphix.core.model.SourceError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What a component sees for one data source. [rows] survive re-observation, pagination and
 * expired-cursor restarts; only a successful new result replaces them.
 */
data class SourceState(
    val rows: List<Row> = emptyList(),
    /** True once any result (data or failure) arrived. */
    val hasLoaded: Boolean = false,
    val error: SourceError? = null,
    val canLoadMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** A newer result waiting to be shown ("New videos"); see [DataSourceHandle.applyPending]. */
    val pending: PendingRows? = null,
    /** Not observed: a param the source needs is still blank. Renders nothing, not "empty". */
    val idle: Boolean = false,
    /** Pull-to-refresh is waiting for this source's new result. */
    val isRefreshing: Boolean = false,
) {
    val isInitialLoading: Boolean get() = !hasLoaded && rows.isEmpty()
}

/**
 * A held result: its rows, and the ones near its top that the shown list does not have. Only those
 * earn a "New videos" pill; they go first when it is tapped.
 */
data class PendingRows(val rows: List<Row>, val newRows: List<Row>) {
    /** The list to show: the new rows first, then the rest in their new order. */
    val applied: List<Row>
        get() {
            val first = newRows.map { it.key }.toSet()
            return newRows + rows.filter { it.key !in first }
        }

    companion object {
        /** How far down a held list a row counts as new for the pill. */
        const val NEW_WINDOW = 20
    }
}

/** Stable identity of a row for lazy keys and de-duplication. */
val Row.key: String
    get() = when (this) {
        is Row.Video -> "v:$itemIdentity"
        is Row.Channel -> "c:$id"
        is Row.Playlist -> "p:$id"
        is Row.Collection -> "l:$id"
        is Row.Day -> "d:$day"
    }

/**
 * One live observation of an effective query, shared by every component bound to it.
 *
 * Local sources are live: "load more" re-observes with a larger limit (one data-source page at a
 * time up to the catalog's `maxLimit`) and keeps the previous rows on screen. Remote sources page
 * with `loadMore`; an expired cursor restarts from the first page without clearing the list.
 */
class DataSourceHandle internal constructor(
    val query: Query,
    private val core: MorphixCore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** When a result last came from the source (not last time's saved list); see [resume]. */
    private var fetchedAt = 0L
    private val source = core.catalog.source(query.source)

    /** A list that holds for a day has no more pages, whatever it came from. */
    private val isLocal = source?.kind == SourceKind.Local && query.hold == null
    private val maxLimit = source?.maxLimit ?: query.limit
    private val pageSize = query.limit.coerceAtLeast(1)

    private val _state = MutableStateFlow(SourceState())
    val state: StateFlow<SourceState> = _state.asStateFlow()

    private var limit = query.limit
    private var cursor: String? = null
    private var observeJob: Job? = null
    private var pageJob: Job? = null

    /** The cursor that goes with [SourceState.pending]. */
    private var pendingCursor: String? = null

    /** Set by [refresh]: the user asked, so the next held result is shown at once. */
    private var applyNextHeld = false

    /**
     * Set when a page's cursor expired and the list restarted from the first page. The user
     * scrolled for more, so the restarted rows follow what is shown (held or not) and the
     * spinner at the end stops; they are not offered as "New videos".
     */
    private var restartedForMore = false

    init {
        observe()
    }

    private fun observe() {
        val observed = query.copy(limit = limit)
        observeJob?.cancel()
        observeJob = scope.launch {
            core.observe(observed).collect { result ->
                when (result) {
                    // Keep whatever is on screen while a new observation starts.
                    QueryState.Loading -> Unit

                    is QueryState.Failed -> {
                        applyNextHeld = false
                        restartedForMore = false
                        _state.update {
                            it.copy(
                                hasLoaded = true,
                                error = result.error,
                                isLoadingMore = false,
                                canLoadMore = false,
                                isRefreshing = false
                            )
                        }
                    }

                    is QueryState.Data -> {
                        if (!result.saved) fetchedAt = clock()
                        val rows = result.rows.distinctBy { it.key }
                        rememberPreviews(rows)
                        val shown = _state.value
                        // Last time's list only fills an empty screen; what is shown stays.
                        if (result.saved && shown.rows.isNotEmpty()) return@collect
                        if (restartedForMore) {
                            restartedForMore = false
                            cursor = result.cursor
                            _state.update {
                                it.copy(
                                    rows = (it.rows + rows).distinctBy { row -> row.key },
                                    hasLoaded = true,
                                    error = null,
                                    isLoadingMore = false,
                                    canLoadMore = result.cursor != null,
                                )
                            }
                            return@collect
                        }
                        if (result.held && !applyNextHeld && shown.rows.isNotEmpty() &&
                            shown.rows.map { it.key } != rows.map { it.key }
                        ) {
                            // Arrived in the background: offer it, keep the list as it is.
                            // New means not in the part of the list the user sees first: a refresh
                            // that lifts videos from far down the old list counts as new.
                            val known = shown.rows.take(PendingRows.NEW_WINDOW).map { it.key }.toSet()
                            pendingCursor = result.cursor
                            _state.update {
                                it.copy(pending = PendingRows(rows, rows.take(PendingRows.NEW_WINDOW).filter { row -> row.key !in known }))
                            }
                            return@collect
                        }
                        if (result.held) applyNextHeld = false
                        cursor = result.cursor
                        _state.update {
                            it.copy(
                                rows = rows,
                                hasLoaded = true,
                                error = null,
                                isLoadingMore = false,
                                pending = null,
                                isRefreshing = if (result.saved) it.isRefreshing else false,
                                canLoadMore = if (isLocal) {
                                    limit < maxLimit && rows.size >= limit
                                } else {
                                    result.cursor != null
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        if (!current.canLoadMore || current.isLoadingMore) return
        _state.update { it.copy(isLoadingMore = true) }
        if (isLocal) {
            limit = (limit + pageSize).coerceAtMost(maxLimit)
            observe()
            return
        }
        val token = cursor ?: run {
            _state.update { it.copy(isLoadingMore = false, canLoadMore = false) }
            return
        }
        pageJob?.cancel()
        pageJob = scope.launch {
            when (val page = core.loadMore(query, token)) {
                is PageResult.Page -> {
                    cursor = page.cursor
                    rememberPreviews(page.rows)
                    _state.update {
                        it.copy(
                            rows = (it.rows + page.rows).distinctBy { row -> row.key },
                            isLoadingMore = false,
                            canLoadMore = page.cursor != null,
                            error = null,
                        )
                    }
                }

                is PageResult.Failed -> if (page.code == PageFailureCodes.EXPIRED) {
                    // Restart from the first page; the old rows stay and the new ones follow them.
                    cursor = null
                    restartedForMore = true
                    observe()
                } else {
                    _state.update {
                        it.copy(isLoadingMore = false, canLoadMore = false, error = SourceError.Unknown(page.message))
                    }
                }
            }
        }
    }

    /** Shows the held result in place of the current list. */
    fun applyPending() {
        val pending = _state.value.pending ?: return
        pageJob?.cancel()
        restartedForMore = false
        cursor = pendingCursor
        pendingCursor = null
        _state.update {
            it.copy(rows = pending.applied, pending = null, isLoadingMore = false, canLoadMore = cursor != null, error = null)
        }
    }

    /**
     * Pull-to-refresh: fetches again and shows the result in place of the list as soon as it
     * arrives. A result already waiting behind "New videos" is dropped; the new one replaces it.
     * Local sources are live and ignore it.
     */
    fun refresh() {
        if (isLocal) return
        pageJob?.cancel()
        cursor = null
        pendingCursor = null
        applyNextHeld = true
        restartedForMore = false
        _state.update { it.copy(isRefreshing = true, pending = null) }
        observe()
    }

    /**
     * The app came back to the front. If this remote list was fetched more than [staleAfterMs]
     * ago, a result already waiting is shown (nobody was looking) and a new one is fetched in the
     * background, offered as "New videos" when it differs.
     */
    fun resume(staleAfterMs: Long) {
        if (isLocal || fetchedAt == 0L || clock() - fetchedAt < staleAfterMs) return
        applyPending()
        fetchedAt = clock()
        observe()
    }

    internal fun close() {
        observeJob?.cancel()
        pageJob?.cancel()
    }
}

/**
 * Shares one [DataSourceHandle] per distinct effective [Query] inside [scope] (a screen's
 * lifetime). [retain] closes handles no component uses any more after a definition change.
 */
class QueryRuntime(
    private val core: MorphixCore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val handles = LinkedHashMap<Query, DataSourceHandle>()

    @Synchronized
    fun handle(query: Query): DataSourceHandle =
        handles.getOrPut(query) { DataSourceHandle(query, core, scope, clock) }

    @Synchronized
    fun retain(queries: Set<Query>) {
        val stale = handles.keys - queries
        stale.forEach { handles.remove(it)?.close() }
    }

    @Synchronized
    fun active(): Map<Query, DataSourceHandle> = LinkedHashMap(handles)
}

/** Cards' titles and thumbnails, so a video page can draw them before its details arrive. */
private fun rememberPreviews(rows: List<Row>) = com.morphix.core.model.VideoPreviews.remember(
    rows.filterIsInstance<Row.Video>().map {
        com.morphix.core.model.VideoPreviews.Preview(it.id, it.title, it.channelName, it.channelAvatarUrl, it.thumbnailUrl)
    }
)
