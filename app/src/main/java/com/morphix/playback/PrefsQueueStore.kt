package com.morphix.playback

import android.content.Context
import com.morphix.core.model.VideoItem
import com.morphix.media.QueueStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Keeps the small playback queue in preferences: ids plus the metadata needed to draw the row
 * before the video is opened. It deliberately keeps fewer than two items out of storage, so one
 * stale "Play next" does not come back after the process dies.
 */
@Singleton
class PrefsQueueStore @Inject constructor(@ApplicationContext context: Context) : QueueStore {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): List<VideoItem> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }
            .getOrElse { emptyList() }
            .mapNotNull { it.toVideoItem() }
            .distinctBy { it.id }
    }

    override fun save(items: List<VideoItem>) {
        if (items.size < 2) {
            prefs.edit().remove(KEY).apply()
            return
        }
        val stored = items.map(StoredItem::of)
        prefs.edit().putString(KEY, json.encodeToString(serializer, stored)).apply()
    }

    @Serializable
    private data class StoredItem(
        val id: String,
        val url: String,
        val title: String,
        val channelId: String? = null,
        val channelName: String? = null,
        val thumbnailUrl: String? = null,
        val durationSec: Long? = null
    ) {
        fun toVideoItem(): VideoItem? = if (id.isBlank() || url.isBlank()) {
            null
        } else {
            VideoItem(
                id = id,
                url = url,
                title = title,
                channelId = channelId,
                channelName = channelName,
                thumbnailUrl = thumbnailUrl,
                durationSec = durationSec
            )
        }

        companion object {
            fun of(item: VideoItem) = StoredItem(
                id = item.id,
                url = item.url,
                title = item.title,
                channelId = item.channelId,
                channelName = item.channelName,
                thumbnailUrl = item.thumbnailUrl,
                durationSec = item.durationSec
            )
        }
    }

    private companion object {
        const val FILE = "playback_queue"
        const val KEY = "items"
        val json = Json { ignoreUnknownKeys = true }
        val serializer = ListSerializer(StoredItem.serializer())
    }
}
