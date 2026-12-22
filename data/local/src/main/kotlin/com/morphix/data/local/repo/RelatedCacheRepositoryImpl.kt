package com.morphix.data.local.repo

import com.morphix.core.api.MorphixJson
import com.morphix.core.model.VideoItem
import com.morphix.data.local.HeldList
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class RelatedCacheRepositoryImpl @Inject constructor(
    private val dao: RelatedCacheDao,
    private val settingsDao: com.morphix.data.local.db.SettingsDao,
) : RelatedCacheRepository {

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(CachedVideo.serializer())

    private val filteredSerializer = MapSerializer(String.serializer(), serializer)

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

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        dao.clear()
        settingsDao.put(com.morphix.data.local.db.SettingsEntity(LAST_FEED_KEY, "[]"))
        settingsDao.put(com.morphix.data.local.db.SettingsEntity(FILTERED_FEEDS_KEY, "{}"))
        settingsDao.put(com.morphix.data.local.db.SettingsEntity(SHOWN_KEY, "{}"))
        settingsDao.put(com.morphix.data.local.db.SettingsEntity(HELD_KEY, "{}"))
    }

    override suspend fun shownDays(): Map<String, List<Long>> = withContext(Dispatchers.IO) {
        val stored = settingsDao.get(SHOWN_KEY) ?: return@withContext emptyMap()
        runCatching { json.decodeFromString(shownSerializer, stored) }.getOrDefault(emptyMap())
    }

    override suspend fun saveShownDays(days: Map<String, List<Long>>): Unit = withContext(Dispatchers.IO) {
        settingsDao.put(com.morphix.data.local.db.SettingsEntity(SHOWN_KEY, json.encodeToString(shownSerializer, days)))
    }

    override suspend fun saveLastFeed(items: List<VideoItem>, list: String): Unit = withContext(Dispatchers.IO) {
        val videos = items.take(LAST_FEED_SIZE).map(::CachedVideo)
        if (list.isEmpty()) {
            settingsDao.put(com.morphix.data.local.db.SettingsEntity(LAST_FEED_KEY, json.encodeToString(serializer, videos)))
        } else {
            // The newest last, so lists the user removed or changed drop out.
            val kept = (filteredFeeds() - list + (list to videos)).entries.toList().takeLast(FILTERED_FEEDS).associate { it.toPair() }
            settingsDao.put(com.morphix.data.local.db.SettingsEntity(FILTERED_FEEDS_KEY, json.encodeToString(filteredSerializer, kept)))
        }
    }

    private suspend fun filteredFeeds(): Map<String, List<CachedVideo>> {
        val stored = settingsDao.get(FILTERED_FEEDS_KEY) ?: return emptyMap()
        return runCatching { json.decodeFromString(filteredSerializer, stored) }.getOrDefault(emptyMap())
    }

    override suspend fun lastFeed(list: String): List<VideoItem> = withContext(Dispatchers.IO) {
        if (list.isNotEmpty()) return@withContext filteredFeeds()[list].orEmpty().map { it.toItem() }
        val stored = settingsDao.get(LAST_FEED_KEY) ?: return@withContext emptyList()
        runCatching { json.decodeFromString(serializer, stored).map { it.toItem() } }.getOrDefault(emptyList())
    }

    override suspend fun heldLists(): Map<String, HeldList> = withContext(Dispatchers.IO) {
        val stored = settingsDao.get(HELD_KEY) ?: return@withContext emptyMap()
        runCatching { MorphixJson.decodeFromString<Map<String, HeldList>>(stored) }.getOrDefault(emptyMap())
    }

    override suspend fun saveHeldLists(lists: Map<String, HeldList>): Unit = withContext(Dispatchers.IO) {
        settingsDao.put(com.morphix.data.local.db.SettingsEntity(HELD_KEY, MorphixJson.encodeToString(lists)))
    }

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
        const val LAST_FEED_KEY = "for_you_last_feed"
        const val FILTERED_FEEDS_KEY = "for_you_last_filtered"
        const val LAST_FEED_SIZE = 200

        /** Saved lists other than For you itself; the oldest goes first. */
        const val FILTERED_FEEDS = 4
        const val SHOWN_KEY = "for_you_shown"
        const val HELD_KEY = "held_lists"
        val shownSerializer: kotlinx.serialization.KSerializer<Map<String, List<Long>>> =
            kotlinx.serialization.serializer<Map<String, List<Long>>>()
    }
}
