package com.morphix.media

import com.morphix.core.model.VideoItem

/**
 * Persists the playback queue across process death. The queue itself stays in memory; this is the
 * small bridge to disk. [None] keeps tests and previews from touching storage.
 */
interface QueueStore {
    fun load(): List<VideoItem>

    fun save(items: List<VideoItem>)

    object None : QueueStore {
        override fun load(): List<VideoItem> = emptyList()

        override fun save(items: List<VideoItem>) = Unit
    }
}
