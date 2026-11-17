package com.morphix.data.local.repo

import com.morphix.core.model.VideoItem
import com.morphix.data.local.RelatedCacheRepository
import com.morphix.data.local.VideoSignals
import com.morphix.data.local.db.RelatedCacheDao
import com.morphix.data.local.db.RelatedCacheEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Singleton
class RelatedCacheRepositoryImpl @Inject constructor(
    private val dao: RelatedCacheDao,
) : RelatedCacheRepository {

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(CachedVideo.serializer())

    private val tagsSerializer = ListSerializer(String.serializer())

    override suspend fun get(videoIds: List<String>, maxAgeMs: Long): Map<String, VideoSignals> =
        withContext(Dispatchers.IO) {
            if (videoIds.isEmpty()) return@withContext emptyMap()
            val cutoff = System.currentTimeMillis() - maxAgeMs
            dao.find(videoIds)
                .filter { it.fetchedAt >= cutoff }
                .mapNotNull { row ->
                    val related = runCatching { json.decodeFromString(serializer, row.itemsJson) }.getOrNull()
                        ?: return@mapNotNull null
                    val tags = runCatching { json.decodeFromString(tagsSerializer, row.tagsJson) }.getOrDefault(emptyList())
                    row.videoId to VideoSignals(related.map(CachedVideo::toItem), row.category, tags, row.topic)
                }
                .toMap()
        }

    override suspend fun put(videoId: String, signals: VideoSignals): Unit = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.upsert(
            RelatedCacheEntity(
                videoId = videoId,
                fetchedAt = now,
                itemsJson = json.encodeToString(serializer, signals.related.map(::CachedVideo)),
                category = signals.category,
                tagsJson = json.encodeToString(tagsSerializer, signals.tags),
                topic = signals.topic,
            ),
        )
        dao.deleteOlderThan(now - KEEP_MS)
        Unit
    }

    override suspend fun setTopics(topics: Map<String, String>): Unit = withContext(Dispatchers.IO) {
        topics.forEach { (videoId, topic) -> dao.setTopic(videoId, topic) }
    }

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) { dao.clear() }

    @Serializable
    private data class CachedVideo(
        val id: String,
        val url: String,
        val title: String,
        val channelId: String? = null,
        val channelName: String? = null,
        val channelUrl: String? = null,
        val channelAvatarUrl: String? = null,
        val thumbnailUrl: String? = null,
        val durationSec: Long? = null,
        val uploadedAt: Long? = null,
        val uploadDateText: String? = null,
        val viewCount: Long? = null,
        val isShort: Boolean = false,
        val isLive: Boolean = false,
    ) {
        constructor(item: VideoItem) : this(
            item.id, item.url, item.title, item.channelId, item.channelName, item.channelUrl,
            item.channelAvatarUrl, item.thumbnailUrl, item.durationSec, item.uploadedAt,
            item.uploadDateText, item.viewCount, item.isShort, item.isLive,
        )

        fun toItem() = VideoItem(
            id = id, url = url, title = title, channelId = channelId, channelName = channelName,
            channelUrl = channelUrl, channelAvatarUrl = channelAvatarUrl, thumbnailUrl = thumbnailUrl,
            durationSec = durationSec, uploadedAt = uploadedAt, uploadDateText = uploadDateText,
            viewCount = viewCount, isShort = isShort, isLive = isLive,
        )
    }

    private companion object {
        /** Rows nobody asked for in a month are dropped. */
        const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
    }
}
