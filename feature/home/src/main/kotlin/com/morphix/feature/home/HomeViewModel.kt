package com.morphix.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.SourceError
import com.morphix.core.model.VideoItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Stable section ids. The future config engine will reorder/filter this list. */
enum class HomeSectionId(val id: String) {
    ContinueWatching("continue_watching"),
    SubscriptionFeed("subscription_feed"),
}

data class HomeUiState(
    val sections: List<HomeSectionId> = listOf(
        HomeSectionId.ContinueWatching,
        HomeSectionId.SubscriptionFeed,
    ),
    val feed: List<VideoItem> = emptyList(),
    val continueWatching: List<HistoryEntry> = emptyList(),
    val hasSubscriptions: Boolean = false,
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val canLoadMore: Boolean = false,
    val error: SourceError? = null,
    val lastUpdated: Long? = null,
)

/**
 * Proof that the runtime can live on Contract 1: Home asks the core for rows and actions and has
 * no repository, Room, extractor or player dependency.
 *
 * Local sources are live across the whole requested window, so "load more" grows the observed
 * limit (50 at a time up to the catalog's 500) instead of fetching pages behind a cursor.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val core: MorphixCore,
) : ViewModel() {

    private data class RefreshState(
        val isRefreshing: Boolean = false,
        val hasLoaded: Boolean = false,
        val error: SourceError? = null,
        val lastUpdated: Long? = null,
    )

    private data class FeedState(
        val rows: List<VideoItem> = emptyList(),
        val error: SourceError? = null,
        val hasLoaded: Boolean = false,
        val isGrowing: Boolean = false,
    )

    private val feedLimit = MutableStateFlow(INITIAL_FEED_LIMIT)
    private val refreshState = MutableStateFlow(RefreshState())
    private val feedState = MutableStateFlow(FeedState())
    private val continueState = MutableStateFlow<List<HistoryEntry>>(emptyList())
    private val subscriptions = MutableStateFlow(false)

    val uiState: StateFlow<HomeUiState> = combine(
        feedState,
        continueState,
        subscriptions,
        refreshState,
        feedLimit,
    ) { feed, history, hasSubscriptions, refresh, limit ->
        HomeUiState(
            feed = feed.rows,
            continueWatching = history,
            hasSubscriptions = hasSubscriptions,
            isInitialLoading = !feed.hasLoaded && feed.rows.isEmpty() && refresh.error == null,
            isRefreshing = refresh.isRefreshing,
            canLoadMore = !feed.isGrowing &&
                limit < LOCAL_MAX_LIMIT &&
                feed.rows.size >= limit - LOAD_MORE_SLACK,
            error = feed.error ?: refresh.error,
            lastUpdated = refresh.lastUpdated,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    init {
        observeFeed()
        observeContinueWatching()
        observeSubscriptions()
        refresh()
    }

    fun refresh() {
        if (refreshState.value.isRefreshing) return
        refreshState.update { it.copy(isRefreshing = true, error = null) }
        viewModelScope.launch {
            val result = core.perform(Action.FeedRefresh)
            refreshState.update { state ->
                state.copy(
                    isRefreshing = false,
                    hasLoaded = true,
                    error = (result as? ActionResult.Rejected)?.let {
                        SourceError.Unknown(it.message)
                    },
                    lastUpdated = System.currentTimeMillis(),
                )
            }
        }
    }

    /** Grows the live window by one page, up to the catalog's local maximum. */
    fun loadMore() {
        val current = feedLimit.value
        if (current >= LOCAL_MAX_LIMIT || feedState.value.isGrowing) return
        if (feedState.value.rows.size < current - LOAD_MORE_SLACK) return
        feedState.update { it.copy(isGrowing = true) }
        feedLimit.value = (current + FEED_PAGE_SIZE).coerceAtMost(LOCAL_MAX_LIMIT)
    }

    private fun observeFeed() {
        viewModelScope.launch {
            feedLimit
                .flatMapLatest { limit -> core.observe(FEED_QUERY.copy(limit = limit)) }
                .collect { state ->
                    when (state) {
                        QueryState.Loading -> Unit
                        is QueryState.Failed -> feedState.update {
                            it.copy(hasLoaded = true, isGrowing = false, error = state.error)
                        }

                        is QueryState.Data -> feedState.update {
                            it.copy(
                                rows = state.rows.filterIsInstance<Row.Video>()
                                    .map { row -> row.toVideoItem() },
                                hasLoaded = true,
                                isGrowing = false,
                                error = null,
                            )
                        }
                    }
                }
        }
    }

    private fun observeContinueWatching() {
        viewModelScope.launch {
            core.observe(CONTINUE_QUERY).collect { state ->
                when (state) {
                    QueryState.Loading -> Unit
                    is QueryState.Failed -> continueState.value = emptyList()
                    is QueryState.Data -> continueState.value =
                        state.rows.filterIsInstance<Row.Video>().map { it.toHistoryEntry() }
                }
            }
        }
    }

    private fun observeSubscriptions() {
        viewModelScope.launch {
            var previous = true
            var first = true
            core.observe(SUBSCRIPTIONS_QUERY)
                .map { state -> (state as? QueryState.Data)?.rows?.isNotEmpty() == true }
                .distinctUntilChanged()
                .collect { hasSubscriptions ->
                    subscriptions.value = hasSubscriptions
                    // Subscribing/importing while Home is open should populate the feed.
                    if (!first && hasSubscriptions && !previous) refresh()
                    previous = hasSubscriptions
                    first = false
                }
        }
    }

    private fun Row.Video.toVideoItem(): VideoItem = VideoItem(
        id = id,
        url = url,
        title = title,
        channelId = channelId,
        channelName = channelName,
        channelUrl = channelUrl,
        channelAvatarUrl = channelAvatarUrl,
        thumbnailUrl = thumbnailUrl,
        durationSec = durationSec,
        uploadedAt = uploadedAt,
        viewCount = viewCount,
        isShort = isShort,
        isLive = isLive,
    )

    private fun Row.Video.toHistoryEntry(): HistoryEntry = HistoryEntry(
        videoId = id,
        title = title,
        channelName = channelName,
        channelUrl = channelUrl,
        thumbnailUrl = thumbnailUrl,
        durationMs = (durationSec ?: 0L) * 1000,
        positionMs = positionMs,
        lastWatchedAt = 0L,
    )

    private companion object {
        val FEED_QUERY = Query(
            source = Sources.FEED,
            sort = SortSpec("uploadedAt"),
            limit = INITIAL_FEED_LIMIT,
        )
        val CONTINUE_QUERY = Query(
            source = Sources.HISTORY,
            filters = VideoFilters(watchState = WatchState.InProgress),
            sort = SortSpec("lastWatchedAt"),
            limit = 20,
        )
        val SUBSCRIPTIONS_QUERY = Query(source = Sources.SUBSCRIPTIONS, limit = 1)

        const val INITIAL_FEED_LIMIT = 50
        const val FEED_PAGE_SIZE = 50
        const val LOCAL_MAX_LIMIT = 500

        /** Start growing when the visible list is within this many rows of the window end. */
        const val LOAD_MORE_SLACK = 5
    }
}
