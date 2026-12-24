package com.morphix.feature.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.PagedResult
import com.morphix.core.model.PlaylistSummary
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.VideoItem
import com.morphix.data.youtube.VideoSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlaylistUiState(
    val playlist: PlaylistSummary? = null,
    val videos: List<VideoItem> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: SourceError? = null,
    /** Reading the rest of the list for Play all, Shuffle or Save. */
    val isCollecting: Boolean = false,
)

@HiltViewModel
class PlaylistViewModel @Inject constructor(private val videoSource: VideoSource) : ViewModel() {
    private val _uiState = MutableStateFlow(PlaylistUiState())
    val uiState: StateFlow<PlaylistUiState> = _uiState.asStateFlow()

    private var playlistId: String? = null
    private var page: PagedResult<VideoItem>? = null
    private var loading: Job? = null

    /** The list is read one page at a time, whoever asks. */
    private val pages = Mutex()

    fun load(id: String) {
        if (playlistId == id && (_uiState.value.playlist != null || loading?.isActive == true)) return
        playlistId = id
        page = null
        _uiState.value = PlaylistUiState()
        loading?.cancel()
        loading = viewModelScope.launch {
            try {
                val contents = videoSource.playlistContents(id)
                page = contents.videos
                _uiState.value = PlaylistUiState(
                    playlist = contents.info,
                    videos = contents.videos.items.distinctBy { it.id },
                    isLoading = false,
                    hasMore = contents.videos.hasMore,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = PlaylistUiState(isLoading = false, error = e.sourceError())
            }
        }
    }

    fun retry() {
        val id = playlistId ?: return
        playlistId = null
        load(id)
    }

    fun loadMore() {
        if (!_uiState.value.hasMore || _uiState.value.isLoadingMore) return
        _uiState.update { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            nextPage()
            _uiState.update { it.copy(isLoadingMore = false) }
        }
    }

    /**
     * Reads the rest of the list, up to [MAX_COLLECTED] videos, and hands it over in order. When a
     * page fails, what was read so far is still used.
     */
    fun collect(use: (PlaylistSummary, List<VideoItem>) -> Unit) {
        val playlist = _uiState.value.playlist ?: return
        if (_uiState.value.isCollecting) return
        _uiState.update { it.copy(isCollecting = true) }
        viewModelScope.launch {
            while (_uiState.value.hasMore && _uiState.value.videos.size < MAX_COLLECTED) {
                if (!nextPage()) break
            }
            _uiState.update { it.copy(isCollecting = false) }
            _uiState.value.videos.takeIf { it.isNotEmpty() }?.let { use(playlist, it) }
        }
    }

    private suspend fun nextPage(): Boolean = pages.withLock {
        val current = page?.takeIf { it.hasMore } ?: return@withLock false
        try {
            val next = current.nextPage()
            page = next
            _uiState.update {
                it.copy(videos = (it.videos + next.items).distinctBy { video -> video.id }, hasMore = next.hasMore)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun Exception.sourceError(): SourceError = (this as? SourceException)?.error ?: SourceError.Unknown(message)

    internal companion object {
        const val MAX_COLLECTED = 500
    }
}
