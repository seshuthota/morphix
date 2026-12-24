package com.morphix.data.local.repo

import androidx.room.withTransaction
import com.morphix.core.model.BuiltInCollections
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CollectionRef
import com.morphix.core.model.LikedVideo
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.LessonPath
import com.morphix.data.local.SavedPart
import com.morphix.data.local.db.CollectionChannelEntity
import com.morphix.data.local.db.CollectionDao
import com.morphix.data.local.db.CollectionEntity
import com.morphix.data.local.db.CollectionItemEntity
import com.morphix.data.local.db.ItemFieldEntity
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.VideoDao
import com.morphix.data.local.db.VideoEntity
import com.morphix.data.local.db.toVideo
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class CollectionRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: CollectionDao,
    private val videoDao: VideoDao,
) : CollectionRepository {

    override suspend fun create(
        name: String,
        type: String?,
        parentId: String?,
        id: String?,
        position: Int?,
    ): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val newId = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val nextPosition = position ?: ((dao.maxPosition() ?: -1) + 1)
        dao.insert(
            CollectionEntity(
                id = newId,
                name = name,
                type = type,
                parentId = parentId,
                position = nextPosition,
                createdAt = now,
            ),
        )
        newId
    }

    override suspend fun exists(collectionId: String): Boolean = withContext(Dispatchers.IO) {
        dao.find(collectionId) != null
    }

    override suspend fun firstForVideo(videoId: String): CollectionRef? = withContext(Dispatchers.IO) {
        dao.firstForVideo(videoId)?.let { CollectionRef(it.id, it.type) }
    }

    override fun lessonPath(videoId: String): Flow<LessonPath?> = dao.lessons(videoId).map { rows ->
        rows.firstOrNull()?.let { first ->
            LessonPath(
                first.collectionId,
                first.collectionName,
                rows.mapIndexed { at, row ->
                    // A video just added has no title until it is looked up.
                    val title = row.title?.takeIf { it.isNotBlank() && it != row.videoId } ?: "Lesson ${at + 1}"
                    LessonPath.Lesson(row.videoId, title, row.topic, row.durationSec?.takeIf { it > 0 }, row.done)
                },
            )
        }
    }.distinctUntilChanged()

    override suspend fun containsItem(collectionId: String, videoId: String): Boolean =
        withContext(Dispatchers.IO) {
            dao.findItem(collectionId, videoId) != null
        }

    override suspend fun containsEntry(collectionId: String, itemId: String): Boolean =
        withContext(Dispatchers.IO) {
            dao.findItem(collectionId, itemId) != null
        }

    override suspend fun rename(collectionId: String, name: String): Boolean =
        withContext(Dispatchers.IO) {
            dao.updateName(collectionId, name) > 0
        }

    override suspend fun delete(collectionId: String): Boolean = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.deleteCollectionFields(collectionId)
            dao.deleteItems(collectionId)
            dao.deleteChannels(collectionId)
            dao.delete(collectionId) > 0
        }
    }

    override suspend fun addItem(
        collectionId: String,
        videoId: String,
        position: Int?,
    ): Boolean = withContext(Dispatchers.IO) {
        database.withTransaction {
            if (dao.find(collectionId) == null) return@withTransaction false
            val now = System.currentTimeMillis()
            videoDao.insertIfAbsent(placeholderVideo(videoId, now))
            val nextPosition = position ?: ((dao.maxItemPosition(collectionId) ?: -1) + 1)
            dao.insertItem(
                CollectionItemEntity(
                    collectionId = collectionId,
                    itemId = videoId,
                    videoId = videoId,
                    position = nextPosition,
                    addedAt = now,
                ),
            )
            true
        }
    }

    override suspend fun addPart(
        collectionId: String,
        videoId: String,
        startMs: Long,
        endMs: Long?,
        title: String?,
        position: Int?,
    ): Boolean = withContext(Dispatchers.IO) {
        database.withTransaction {
            if (dao.find(collectionId) == null) return@withTransaction false
            val itemId = "$videoId@$startMs"
            if (dao.findItem(collectionId, itemId) != null) return@withTransaction false
            val now = System.currentTimeMillis()
            videoDao.insertIfAbsent(placeholderVideo(videoId, now))
            val nextPosition = position ?: ((dao.maxItemPosition(collectionId) ?: -1) + 1)
            dao.insertItem(
                CollectionItemEntity(
                    collectionId = collectionId,
                    itemId = itemId,
                    videoId = videoId,
                    position = nextPosition,
                    addedAt = now,
                    startMs = startMs,
                    endMs = endMs,
                    title = title,
                ),
            )
            true
        }
    }

    override fun channels(collectionId: String): Flow<List<ChannelSummary>> = dao.observeChannels(collectionId).map { rows ->
        rows.map { ChannelSummary(id = it.channelId, url = it.url, name = it.name, avatarUrl = it.avatarUrl) }
    }

    override suspend fun addChannel(collectionId: String, channel: ChannelSummary): Boolean = withContext(Dispatchers.IO) {
        database.withTransaction {
            if (dao.find(collectionId) == null || dao.hasChannel(collectionId, channel.id) > 0) return@withTransaction false
            dao.insertChannel(
                CollectionChannelEntity(
                    collectionId = collectionId,
                    channelId = channel.id,
                    url = channel.url,
                    name = channel.name,
                    avatarUrl = channel.avatarUrl,
                    position = (dao.maxChannelPosition(collectionId) ?: -1) + 1,
                    addedAt = System.currentTimeMillis(),
                ),
            )
            true
        }
    }

    override suspend fun removeChannel(collectionId: String, channelId: String): Boolean = withContext(Dispatchers.IO) {
        dao.deleteChannel(collectionId, channelId) > 0
    }

    override suspend fun removeItem(collectionId: String, videoId: String, itemId: String?): Boolean =
        withContext(Dispatchers.IO) {
            val id = itemId ?: videoId
            database.withTransaction {
                val removed = dao.deleteItem(collectionId, id) > 0
                if (removed) dao.deleteFields(collectionId, id)
                removed
            }
        }

    override suspend fun moveItem(
        collectionId: String,
        videoId: String,
        position: Int,
        itemId: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val id = itemId ?: videoId
        database.withTransaction {
            val items = dao.items(collectionId)
            val currentIndex = items.indexOfFirst { it.itemId == id }
            if (currentIndex < 0) return@withTransaction false
            val reordered = items.toMutableList()
            val moved = reordered.removeAt(currentIndex)
            val target = position.coerceIn(0, reordered.size)
            reordered.add(target, moved)
            reordered.forEachIndexed { index, item ->
                if (item.position != index) {
                    dao.updateItemPosition(collectionId, item.itemId, index)
                }
            }
            true
        }
    }

    override suspend fun arrange(collectionId: String, items: List<Pair<String, Map<String, String>>>): Boolean =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val stored = dao.items(collectionId)
                val byId = stored.associateBy { it.itemId }
                val first = items.map { byId[it.first] ?: return@withTransaction false }.distinctBy { it.itemId }
                (first + (stored - first.toSet())).forEachIndexed { index, item ->
                    if (item.position != index) dao.updateItemPosition(collectionId, item.itemId, index)
                }
                items.forEach { (id, fields) ->
                    fields.forEach { (key, value) -> dao.upsertField(ItemFieldEntity(collectionId, id, id, key, value)) }
                }
                true
            }
        }

    override suspend fun setField(
        collectionId: String,
        videoId: String,
        key: String,
        value: String,
        itemId: String?,
    ) = withContext(Dispatchers.IO) {
        dao.upsertField(ItemFieldEntity(collectionId, itemId ?: videoId, videoId, key, value))
    }

    override suspend fun fields(collectionId: String, videoId: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            dao.fields(collectionId, videoId).associate { it.key to it.value }
        }

    override suspend fun containedVideoIds(
        collectionId: String,
        videoIds: List<String>,
    ): Set<String> = withContext(Dispatchers.IO) {
        if (videoIds.isEmpty()) {
            emptySet()
        } else {
            dao.containedVideoIds(collectionId, videoIds.distinct()).toSet()
        }
    }

    override suspend fun nextVideoId(
        collectionId: String,
        afterVideoId: String?,
    ): String? = withContext(Dispatchers.IO) {
        val items = dao.items(collectionId).filter { it.startMs == null }
        if (items.isEmpty()) return@withContext null
        val index = items.indexOfFirst { it.itemId == afterVideoId }
        // Not in the collection starts at the first whole video; the last one has no next.
        items.getOrNull(index + 1)?.videoId
    }

    override suspend fun findEntry(collectionId: String, itemId: String): SavedPart? = withContext(Dispatchers.IO) {
        val item = dao.findItem(collectionId, itemId) ?: return@withContext null
        val collection = dao.find(collectionId) ?: return@withContext null
        item.toSaved(collection.type)
    }

    override suspend fun itemAfter(collectionId: String, afterItemId: String): SavedPart? = withContext(Dispatchers.IO) {
        val items = dao.items(collectionId)
        val index = items.indexOfFirst { it.itemId == afterItemId }
        if (index < 0) return@withContext null
        val next = items.getOrNull(index + 1) ?: return@withContext null
        val collection = dao.find(collectionId) ?: return@withContext null
        next.toSaved(collection.type)
    }

    override fun observeDonePartStarts(videoId: String): Flow<List<Long>> = dao.observeDonePartStarts(videoId)

    override suspend fun partsOf(videoId: String): List<SavedPart> = withContext(Dispatchers.IO) {
        dao.partsOf(videoId).map { row ->
            SavedPart(row.collectionId, row.collectionType, row.itemId, row.videoId, row.startMs, row.endMs, row.doneAt)
        }
    }

    override suspend fun setPartProgress(collectionId: String, itemId: String, watchedMs: Long, done: Boolean) {
        withContext(Dispatchers.IO) {
            val item = dao.findItem(collectionId, itemId) ?: return@withContext
            val doneAt = when {
                !done -> null
                item.doneAt != null -> item.doneAt
                else -> System.currentTimeMillis()
            }
            dao.updatePartProgress(collectionId, itemId, watchedMs, doneAt)
        }
    }

    override suspend fun setPartDone(collectionId: String, itemId: String, done: Boolean) {
        withContext(Dispatchers.IO) {
            val item = dao.findItem(collectionId, itemId) ?: return@withContext
            val doneAt = when {
                !done -> null
                item.doneAt != null -> item.doneAt
                else -> System.currentTimeMillis()
            }
            dao.updatePartProgress(collectionId, itemId, item.watchedMs, doneAt)
        }
    }

    private fun CollectionItemEntity.toSaved(type: String?) = SavedPart(
        collectionId,
        type,
        itemId,
        videoId,
        startMs,
        endMs,
        doneAt,
    )

    override val likedIds: Flow<Set<String>> =
        dao.itemIds(BuiltInCollections.LIKED).map { it.toSet() }.distinctUntilChanged()

    override suspend fun liked(limit: Int): List<LikedVideo> = withContext(Dispatchers.IO) {
        dao.newestItems(BuiltInCollections.LIKED, limit)
            .mapNotNull { item -> videoDao.find(item.videoId)?.let { LikedVideo(it.toVideo(), item.addedAt) } }
    }

    private fun placeholderVideo(videoId: String, now: Long) = VideoEntity(
        id = videoId,
        url = "https://www.youtube.com/watch?v=$videoId",
        title = videoId,
        channelId = null,
        channelName = null,
        channelUrl = null,
        channelAvatarUrl = null,
        thumbnailUrl = null,
        durationSec = null,
        uploadedAt = null,
        viewCount = null,
        isShort = false,
        isLive = false,
        updatedAt = now,
    )
}
