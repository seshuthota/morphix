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
) {
    val isInitialLoading: Boolean get() = !hasLoaded && rows.isEmpty()
}

/** Stable identity of a row for lazy keys and de-duplication. */
val Row.key: String
    get() = when (this) {
        is Row.Video -> "v:$id"
        is Row.Channel -> "c:$id"
        is Row.Collection -> "l:$id"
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
) {
    private val source = core.catalog.source(query.source)
    private val isLocal = source?.kind == SourceKind.Local
    private val maxLimit = source?.maxLimit ?: query.limit
    private val pageSize = query.limit.coerceAtLeast(1)

    private val _state = MutableStateFlow(SourceState())
    val state: StateFlow<SourceState> = _state.asStateFlow()

    private var limit = query.limit
    private var cursor: String? = null
    private var observeJob: Job? = null
    private var pageJob: Job? = null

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
                    is QueryState.Failed -> _state.update {
                        it.copy(hasLoaded = true, error = result.error, isLoadingMore = false, canLoadMore = false)
                    }
                    is QueryState.Data -> {
                        cursor = result.cursor
                        val rows = result.rows.distinctBy { it.key }
                        _state.update {
                            it.copy(
                                rows = rows,
                                hasLoaded = true,
                                error = null,
                                isLoadingMore = false,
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
                    // Restart from the first page; the old rows stay until new ones arrive.
                    cursor = null
                    observe()
                } else {
                    _state.update {
                        it.copy(isLoadingMore = false, canLoadMore = false, error = SourceError.Unknown(page.message))
                    }
                }
            }
        }
    }

    /** Re-runs a remote observation (pull-to-refresh). Local sources are live and ignore it. */
    fun refresh() {
        if (isLocal) return
        pageJob?.cancel()
        cursor = null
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
) {
    private val handles = LinkedHashMap<Query, DataSourceHandle>()

    @Synchronized
    fun handle(query: Query): DataSourceHandle =
        handles.getOrPut(query) { DataSourceHandle(query, core, scope) }

    @Synchronized
    fun retain(queries: Set<Query>) {
        val stale = handles.keys - queries
        stale.forEach { handles.remove(it)?.close() }
    }

    @Synchronized
    fun active(): Map<Query, DataSourceHandle> = LinkedHashMap(handles)
}
