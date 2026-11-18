package com.morphix.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.UsageRecorder
import com.morphix.core.model.PagedResult
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.youtube.VideoSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val filter: SearchFilter = SearchFilter.All,
    val suggestions: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val results: List<SearchResultItem> = emptyList(),
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: SourceError? = null,
    val hasSearched: Boolean = false,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val videoSource: VideoSource,
    private val searchHistory: SearchHistoryRepository,
    private val usage: UsageRecorder,
) : ViewModel() {

    private data class Session(
        val query: String = "",
        val filter: SearchFilter = SearchFilter.All,
        val results: List<SearchResultItem> = emptyList(),
        val isSearching: Boolean = false,
        val isLoadingMore: Boolean = false,
        val hasMore: Boolean = false,
        val error: SourceError? = null,
        val hasSearched: Boolean = false,
    )

    private val query = MutableStateFlow("")
    private val suggestions = MutableStateFlow<List<String>>(emptyList())
    private val session = MutableStateFlow(Session())
    private var suggestionJob: Job? = null
    private var searchJob: Job? = null
    private var page: PagedResult<SearchResultItem>? = null

    val uiState: StateFlow<SearchUiState> = combine(
        query,
        suggestions,
        session,
        searchHistory.recent,
    ) { q, sugg, s, recent ->
        SearchUiState(
            query = q,
            submittedQuery = s.query,
            filter = s.filter,
            suggestions = if (q.length >= 2 && q != s.query) sugg else emptyList(),
            recent = recent,
            results = s.results,
            isSearching = s.isSearching,
            isLoadingMore = s.isLoadingMore,
            hasMore = s.hasMore,
            error = s.error,
            hasSearched = s.hasSearched,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

    fun onQueryChange(value: String) {
        query.value = value
        suggestionJob?.cancel()
        if (value.trim().length < 2) {
            suggestions.value = emptyList()
            return
        }
        suggestionJob = viewModelScope.launch {
            delay(250)
            val fetched = runCatching { videoSource.suggestions(value.trim()) }.getOrDefault(emptyList())
            if (query.value == value) suggestions.value = fetched
        }
    }

    fun submit(text: String = query.value) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        query.value = trimmed
        suggestions.value = emptyList()
        viewModelScope.launch { searchHistory.add(trimmed) }
        usage.searched(trimmed)
        runSearch(trimmed, session.value.filter)
    }

    fun setFilter(filter: SearchFilter) {
        if (filter == session.value.filter) return
        session.value = session.value.copy(filter = filter)
        val current = session.value.query
        if (current.isNotBlank()) runSearch(current, filter)
    }

    fun clearRecent() {
        viewModelScope.launch { searchHistory.clear() }
    }

    fun removeRecent(value: String) {
        viewModelScope.launch { searchHistory.delete(value) }
    }

    fun retry() {
        val current = session.value.query
        if (current.isNotBlank()) runSearch(current, session.value.filter)
    }

    fun loadMore() {
        val current = page ?: return
        if (!current.hasMore || session.value.isLoadingMore) return
        session.value = session.value.copy(isLoadingMore = true)
        viewModelScope.launch {
            runCatching { current.nextPage() }
                .onSuccess { next ->
                    page = next
                    session.value = session.value.copy(
                        results = session.value.results + next.items,
                        hasMore = next.hasMore,
                        isLoadingMore = false,
                        error = null,
                    )
                }
                .onFailure { error ->
                    session.value = session.value.copy(
                        isLoadingMore = false,
                        error = (error as? SourceException)?.error ?: SourceError.Unknown(error.message),
                    )
                }
        }
    }

    private fun runSearch(value: String, filter: SearchFilter) {
        searchJob?.cancel()
        page = null
        session.value = Session(query = value, filter = filter, isSearching = true, hasSearched = true)
        searchJob = viewModelScope.launch {
            runCatching { videoSource.search(value, filter) }
                .onSuccess { first ->
                    page = first
                    session.value = session.value.copy(
                        results = first.items,
                        hasMore = first.hasMore,
                        isSearching = false,
                        error = null,
                    )
                }
                .onFailure { error ->
                    session.value = session.value.copy(
                        isSearching = false,
                        results = emptyList(),
                        hasMore = false,
                        error = (error as? SourceException)?.error
                            ?: SourceError.Unknown(error.message),
                    )
                }
        }
    }
}
