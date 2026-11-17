package com.morphix.media

import com.morphix.core.model.VideoItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The videos the user asked to watch after the current one ("Play next" / "Add to queue"). It
 * lives in memory for the app's lifetime, like YouTube's queue, and holds each video at most once.
 * Items may arrive with only an id and get their title and thumbnail later through [update].
 */
@Singleton
class PlaybackQueue @Inject constructor() {
    private val _items = MutableStateFlow<List<VideoItem>>(emptyList())
    val items: StateFlow<List<VideoItem>> = _items.asStateFlow()

    /** Puts [item] first; a video already queued moves to the front. */
    fun playNext(item: VideoItem) = _items.update { list -> listOf(item) + list.filterNot { it.id == item.id } }

    /** Appends [item]. Returns false, and changes nothing, when it is already queued. */
    fun add(item: VideoItem): Boolean {
        var added = false
        _items.update { list ->
            if (list.any { it.id == item.id }) {
                list
            } else {
                added = true
                list + item
            }
        }
        return added
    }

    fun remove(videoId: String) = _items.update { list -> list.filterNot { it.id == videoId } }

    fun clear() {
        _items.value = emptyList()
    }

    /** Removes and returns the first queued video. */
    fun poll(): VideoItem? {
        var head: VideoItem? = null
        _items.update { list ->
            head = list.firstOrNull()
            list.drop(1)
        }
        return head
    }

    /** Replaces the queued copy of [item] (same id), for metadata that arrived after queueing. */
    fun update(item: VideoItem) = _items.update { list -> list.map { if (it.id == item.id) item else it } }

    fun contains(videoId: String): Boolean = _items.value.any { it.id == videoId }
}
