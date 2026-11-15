package com.morphix.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.FeedRefreshResult
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.SourceError
import com.morphix.core.model.VideoItem
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SubscriptionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
    val error: SourceError? = null,
    val lastUpdated: Long? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val historyRepository: HistoryRepository,
    private val subscriptionRepository: SubscriptionRepository,
) : ViewModel() {

    private data class RefreshState(
        val isRefreshing: Boolean = false,
        val hasLoaded: Boolean = false,
        val error: SourceError? = null,
        val lastUpdated: Long? = null,
    )

    private val refreshState = MutableStateFlow(RefreshState())

    val uiState: StateFlow<HomeUiState> = combine(
        feedRepository.feed,
        historyRepository.continueWatching,
        subscriptionRepository.subscriptions,
        refreshState,
    ) { feed, history, subscriptions, refresh ->
        HomeUiState(
            feed = feed,
            continueWatching = history,
            hasSubscriptions = subscriptions.isNotEmpty(),
            isInitialLoading = !refresh.hasLoaded && feed.isEmpty(),
            isRefreshing = refresh.isRefreshing,
            error = refresh.error,
            lastUpdated = refresh.lastUpdated,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    init {
        refresh()
        // Subscribing/importing while Home is open should populate the feed without a manual pull.
        viewModelScope.launch {
            subscriptionRepository.subscriptions
                .map { it.isNotEmpty() }
                .distinctUntilChanged()
                .collect { hasSubscriptions ->
                    if (hasSubscriptions) refresh()
                }
        }
    }

    fun refresh(force: Boolean = false) {
        if (refreshState.value.isRefreshing) return
        refreshState.update { it.copy(isRefreshing = true, error = null) }
        viewModelScope.launch {
            val result = runCatching { feedRepository.refresh(force) }
            refreshState.update { state ->
                val error = result.exceptionOrNull()?.let { SourceError.Network }
                    ?: result.getOrNull()?.let { errorFor(it) }
                state.copy(
                    isRefreshing = false,
                    hasLoaded = true,
                    error = error,
                    lastUpdated = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun errorFor(result: FeedRefreshResult): SourceError? = when {
        result.fetchedChannels == 0 && result.failedChannels > 0 -> SourceError.Network
        else -> null
    }
}
