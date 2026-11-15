package com.morphix.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.ImportResult
import com.morphix.core.model.Subscription
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SubscriptionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibrarySectionId(val id: String) {
    History("history"),
    Subscriptions("subscriptions"),
}

data class LibraryUiState(
    val sections: List<LibrarySectionId> = listOf(
        LibrarySectionId.History,
        LibrarySectionId.Subscriptions,
    ),
    val history: List<HistoryEntry> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val isImporting: Boolean = false,
    val isExporting: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val subscriptionRepository: SubscriptionRepository,
) : ViewModel() {

    private data class Busy(
        val isImporting: Boolean = false,
        val isExporting: Boolean = false,
        val message: String? = null,
    )

    private val busy = MutableStateFlow(Busy())

    val uiState: StateFlow<LibraryUiState> = combine(
        historyRepository.history,
        subscriptionRepository.subscriptions,
        busy,
    ) { history, subscriptions, state ->
        LibraryUiState(
            history = history,
            subscriptions = subscriptions,
            isImporting = state.isImporting,
            isExporting = state.isExporting,
            message = state.message,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun import(uri: Uri) {
        if (busy.value.isImporting) return
        busy.value = busy.value.copy(isImporting = true, message = null)
        viewModelScope.launch {
            val result = runCatching { subscriptionRepository.importFrom(uri) }
            busy.value = busy.value.copy(
                isImporting = false,
                message = result.fold(
                    onSuccess = { describe(it) },
                    onFailure = { "Import failed: ${it.message ?: "unreadable file"}" },
                ),
            )
        }
    }

    fun export(uri: Uri) {
        if (busy.value.isExporting) return
        busy.value = busy.value.copy(isExporting = true, message = null)
        viewModelScope.launch {
            val result = runCatching { subscriptionRepository.exportTo(uri) }
            busy.value = busy.value.copy(
                isExporting = false,
                message = result.fold(
                    onSuccess = { "Exported $it subscriptions" },
                    onFailure = { "Export failed: ${it.message ?: "could not write file"}" },
                ),
            )
        }
    }

    fun deleteHistory(videoId: String) {
        viewModelScope.launch { historyRepository.delete(videoId) }
    }

    fun clearHistory() {
        viewModelScope.launch { historyRepository.clear() }
    }

    fun unsubscribe(channelId: String) {
        viewModelScope.launch { subscriptionRepository.unsubscribe(channelId) }
    }

    fun consumeMessage() {
        busy.value = busy.value.copy(message = null)
    }

    private fun describe(result: ImportResult): String = buildString {
        append("Imported ${result.imported}")
        if (result.skipped > 0) append(", skipped ${result.skipped}")
        if (result.failed > 0) append(", ${result.failed} invalid")
        result.errors.firstOrNull()?.let { append(". $it") }
    }
}
