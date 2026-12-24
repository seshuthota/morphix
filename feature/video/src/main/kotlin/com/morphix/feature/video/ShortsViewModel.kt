package com.morphix.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.PagedResult
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoPreviews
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

/**
 * The Shorts to swipe through: first the ones of the list a Short was opened from, then more from
 * the channel of the one at the end.
 */
@HiltViewModel
class ShortsViewModel @Inject constructor(private val videoSource: VideoSource) : ViewModel() {
    private val _ids = MutableStateFlow<List<String>>(emptyList())
    val ids: StateFlow<List<String>> = _ids.asStateFlow()

    private var job: Job? = null

    /** How far each channel was read. Null once it has no more. */
    private val channels = mutableMapOf<String, PagedResult<VideoItem>?>()

    fun open(listed: List<String>) {
        if (_ids.value.isEmpty()) _ids.value = listed.distinct()
    }

    /** [index] is on screen, by [channelUrl]. Near the end, more is added behind it. */
    fun showing(index: Int, channelUrl: String?) {
        if (channelUrl.isNullOrBlank() || index < _ids.value.size - LOOK_AHEAD || job?.isActive == true) return
        if (channelUrl in channels && channels[channelUrl] == null) return
        job = viewModelScope.launch {
            try {
                // A page can hold only Shorts that are listed already, so a few may be needed.
                repeat(MAX_PAGES) {
                    val read = channels[channelUrl]
                    val page = if (read == null) videoSource.channelTab(channelUrl, ChannelTab.Shorts) else read.nextPage()
                    channels[channelUrl] = page.takeIf { it.hasMore }
                    val fresh = page.items.filter { it.id !in _ids.value }.distinctBy { it.id }
                    VideoPreviews.rememberVideos(fresh)
                    _ids.update { it + fresh.map(VideoItem::id) }
                    if (fresh.isNotEmpty() || !page.hasMore) return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The Shorts already listed still play; the next swipe asks again.
            }
        }
    }

    private companion object {
        const val LOOK_AHEAD = 2
        const val MAX_PAGES = 3
    }
}
