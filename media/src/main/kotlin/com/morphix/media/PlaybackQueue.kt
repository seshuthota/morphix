package com.morphix.media

import com.morphix.core.model.VideoItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The videos the user asked to watch after the current one ("Play next" / "Add to queue"). It
 * holds each video at most once and survives process death through [QueueStore] (a single stale
 * item is not kept, so the queue does not resurrect itself after a one-off "Play next").
 *
 * Items may arrive with only an id and get their title and thumbnail later through [update].
 */
@Singleton
class PlaybackQueue @Inject constructor(private val store: QueueStore) {
    /** For tests and previews; nothing is persisted. */
    constructor() : this(QueueStore.None)

    private val _items = MutableStateFlow(store.load().distinctBy { it.id })
    val items: StateFlow<List<VideoItem>> = _items.asStateFlow()

    /** Puts [item] first; a video already queued moves to the front. */
    @Synchronized
    fun playNext(item: VideoItem) = set(listOf(item) + _items.value.filterNot { it.id == item.id })

    /** Appends [item]. Returns false, and changes nothing, when it is already queued. */
    @Synchronized
    fun add(item: VideoItem): Boolean {
        if (_items.value.any { it.id == item.id }) return false
        set(_items.value + item)
        return true
    }

    /** Puts [items] at the front in this order; those already queued move there. */
    @Synchronized
    fun putFirst(items: List<VideoItem>) {
        val ids = items.map { it.id }.toSet()
        set(items.distinctBy { it.id } + _items.value.filterNot { it.id in ids })
    }

    /** Puts [items] at the end in this order; those already queued move there. */
    @Synchronized
    fun putLast(items: List<VideoItem>) {
        val ids = items.map { it.id }.toSet()
        set(_items.value.filterNot { it.id in ids } + items.distinctBy { it.id })
    }

    @Synchronized
    fun remove(videoId: String) = set(_items.value.filterNot { it.id == videoId })

    /**
     * Moves the queued [videoId] to [toIndex] (clamped to the queue). Returns false, and changes
     * nothing, when the video is not queued.
     */
    @Synchronized
    fun move(videoId: String, toIndex: Int): Boolean {
        val list = _items.value
        val from = list.indexOfFirst { it.id == videoId }
        if (from < 0) return false
        val to = toIndex.coerceIn(0, list.lastIndex)
        if (from == to) return true
        set(list.toMutableList().apply { add(to, removeAt(from)) })
        return true
    }

    @Synchronized
    fun clear() = set(emptyList())

    /** Removes and returns the first queued video. */
    @Synchronized
    fun poll(): VideoItem? {
        val head = _items.value.firstOrNull() ?: return null
        set(_items.value.drop(1))
        return head
    }

    /** Replaces the queued copy of [item] (same id), for metadata that arrived after queueing. */
    @Synchronized
    fun update(item: VideoItem) = set(_items.value.map { if (it.id == item.id) item else it })

    fun contains(videoId: String): Boolean = _items.value.any { it.id == videoId }

    private fun set(items: List<VideoItem>) {
        _items.value = items
        store.save(items)
    }
}
