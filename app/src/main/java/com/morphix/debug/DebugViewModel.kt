package com.morphix.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.Action
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryError
import com.morphix.core.api.QueryState
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Hidden proof screen for Contract 1. It is only linked from Settings in debug builds, but the
 * screen itself uses the same public `MorphixCore` surface any future runtime will use.
 */
@HiltViewModel
class DebugViewModel @Inject constructor(
    private val core: MorphixCore,
) : ViewModel() {

    data class State(
        val queryText: String = preset(Sources.FEED),
        val errors: List<QueryError> = emptyList(),
        val rows: List<Row> = emptyList(),
        val cursor: String? = null,
        val failure: String? = null,
        val isLoading: Boolean = false,
        val source: String = Sources.FEED,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    val events = core.events
    val catalog: CapabilityCatalog = core.catalog

    fun setQuery(text: String) {
        _state.update { it.copy(queryText = text, errors = emptyList(), failure = null) }
    }

    fun selectSource(source: String) {
        _state.update {
            it.copy(
                source = source,
                queryText = preset(source),
                errors = emptyList(),
                failure = null,
                rows = emptyList(),
                cursor = null,
            )
        }
    }

    fun validate() {
        val query = decode() ?: return
        _state.update {
            it.copy(errors = QueryValidator.validate(query, catalog), failure = null)
        }
    }

    fun run() {
        val query = decode() ?: return
        val errors = QueryValidator.validate(query, catalog)
        if (errors.isNotEmpty()) {
            _state.update { it.copy(errors = errors, failure = null) }
            return
        }
        _state.update { it.copy(isLoading = true, errors = emptyList(), failure = null) }
        viewModelScope.launch {
            val result = runCatching {
                core.observe(query).firstData()
            }
            _state.update { state ->
                result.fold(
                    onSuccess = { queryState ->
                        when (queryState) {
                            is QueryState.Data -> state.copy(
                                isLoading = false,
                                rows = queryState.rows,
                                cursor = queryState.cursor,
                            )

                            is QueryState.Failed -> state.copy(
                                isLoading = false,
                                rows = emptyList(),
                                cursor = null,
                                failure = queryState.error.toString(),
                            )

                            QueryState.Loading -> state.copy(isLoading = false)
                        }
                    },
                    onFailure = { error ->
                        state.copy(
                            isLoading = false,
                            rows = emptyList(),
                            cursor = null,
                            failure = error.message ?: error.javaClass.simpleName,
                        )
                    },
                )
            }
        }
    }

    /** A real core action, used from the event tab to prove the live tail. */
    fun refreshFeed() {
        viewModelScope.launch { core.perform(Action.FeedRefresh) }
    }

    fun loadMore() {
        val query = decode() ?: return
        val cursor = _state.value.cursor ?: return
        if (_state.value.isLoading) return
        _state.update { it.copy(isLoading = true, failure = null) }
        viewModelScope.launch {
            val result = runCatching { core.loadMore(query, cursor) }
            _state.update { state ->
                result.fold(
                    onSuccess = { pageResult ->
                        when (pageResult) {
                            is PageResult.Page -> state.copy(
                                isLoading = false,
                                rows = state.rows + pageResult.rows,
                                cursor = pageResult.cursor,
                            )

                            is PageResult.Failed -> state.copy(
                                isLoading = false,
                                failure = "${pageResult.code}: ${pageResult.message}",
                            )
                        }
                    },
                    onFailure = { error ->
                        state.copy(
                            isLoading = false,
                            failure = error.message ?: error.javaClass.simpleName,
                        )
                    },
                )
            }
        }
    }

    private fun decode(): Query? = try {
        MorphixJson.decodeFromString<Query>(_state.value.queryText).also { query ->
            _state.update { it.copy(source = query.source) }
        }
    } catch (error: Exception) {
        _state.update {
            it.copy(
                errors = emptyList(),
                failure = "Could not decode this query: ${error.message}",
            )
        }
        null
    }

    private suspend fun Flow<QueryState>.firstData(): QueryState =
        first { it !is QueryState.Loading }

    companion object {
        fun preset(source: String): String = when (source) {
            Sources.COLLECTION ->
                """{"source":"collection","params":{"collectionId":"debug-track"},"limit":20}"""

            Sources.SEARCH ->
                """{"source":"search","params":{"text":"kotlin","kind":"videos"},"limit":20}"""

            Sources.TOPIC ->
                """{"source":"topic","params":{"searches":"rust programming|rust language news"},"limit":20}"""

            Sources.CHANNEL_VIDEOS ->
                """{"source":"channelVideos","params":{"channel":"https://www.youtube.com/@NewPipe"},"limit":20}"""

            Sources.RELATED ->
                """{"source":"related","params":{"videoId":"dQw4w9WgXcQ"},"limit":20}"""

            else -> """{"source":"$source","limit":20}"""
        }
    }
}
