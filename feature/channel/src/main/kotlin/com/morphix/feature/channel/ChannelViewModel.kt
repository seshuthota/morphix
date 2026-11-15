package com.morphix.feature.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.PagedResult
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.VideoItem
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.youtube.VideoSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChannelUiState(
    val channel: ChannelSummary? = null,
    val videos: List<VideoItem> = emptyList(),
    val isSubscribed: Boolean = false,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: SourceError? = null,
)

@HiltViewModel
class ChannelViewModel @Inject constructor(
    private val videoSource: VideoSource,
    private val subscriptionRepository: SubscriptionRepository,
) : ViewModel() {

    private data class Content(
        val channel: ChannelSummary? = null,
        val videos: List<VideoItem> = emptyList(),
        val isLoading: Boolean = true,
        val isLoadingMore: Boolean = false,
        val hasMore: Boolean = false,
        val error: SourceError? = null,
    )

    private val content = MutableStateFlow(Content())
    private val subscribed = MutableStateFlow(false)
    private val url = MutableStateFlow<String?>(null)
    private var page: PagedResult<VideoItem>? = null

    val uiState: StateFlow<ChannelUiState> = combine(content, subscribed) { c, isSubscribed ->
        ChannelUiState(
            channel = c.channel,
            videos = c.videos,
            isSubscribed = isSubscribed,
            isLoading = c.isLoading,
            isLoadingMore = c.isLoadingMore,
            hasMore = c.hasMore,
            error = c.error,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChannelUiState())

    fun load(channelUrl: String) {
        if (url.value == channelUrl && content.value.channel != null) return
        url.value = channelUrl
        page = null
        content.value = Content(isLoading = true)
        viewModelScope.launch {
            runCatching { videoSource.channel(channelUrl) }
                .onSuccess { channel ->
                    subscribed.collectChannel(channel.id)
                    content.value = Content(channel = channel, isLoading = true)
                    loadVideos(channel.url)
                }
                .onFailure { error ->
                    content.value = Content(
                        isLoading = false,
                        error = (error as? SourceException)?.error
                            ?: SourceError.Unknown(error.message),
                    )
                }
        }
    }

    private fun loadVideos(channelUrl: String) {
        viewModelScope.launch {
            runCatching { videoSource.channelVideos(channelUrl) }
                .onSuccess { first ->
                    page = first
                    content.value = content.value.copy(
                        videos = first.items,
                        isLoading = false,
                        hasMore = first.hasMore,
                        error = null,
                    )
                }
                .onFailure { error ->
                    content.value = content.value.copy(
                        isLoading = false,
                        error = (error as? SourceException)?.error
                            ?: SourceError.Unknown(error.message),
                    )
                }
        }
    }

    fun loadMore() {
        val current = page ?: return
        if (!current.hasMore || content.value.isLoadingMore) return
        content.value = content.value.copy(isLoadingMore = true)
        viewModelScope.launch {
            runCatching { current.nextPage() }
                .onSuccess { next ->
                    page = next
                    content.value = content.value.copy(
                        videos = content.value.videos + next.items,
                        hasMore = next.hasMore,
                        isLoadingMore = false,
                    )
                }
                .onFailure {
                    content.value = content.value.copy(isLoadingMore = false)
                }
        }
    }

    fun retry() {
        val channelUrl = url.value ?: return
        url.value = null
        load(channelUrl)
    }

    fun toggleSubscription() {
        val channel = content.value.channel ?: return
        viewModelScope.launch {
            if (subscribed.value) {
                subscriptionRepository.unsubscribe(channel.id)
            } else {
                subscriptionRepository.subscribe(channel)
            }
        }
    }

    private fun MutableStateFlow<Boolean>.collectChannel(channelId: String) {
        viewModelScope.launch {
            subscriptionRepository.isSubscribed(channelId).collect { value = it }
        }
    }
}
