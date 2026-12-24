package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.morphix.core.model.BuiltInCollections
import com.morphix.data.local.LessonPath
import kotlinx.coroutines.flow.Flow

@Dao
interface CollectionDao {
    @Query("SELECT * FROM collections WHERE id = :id")
    suspend fun find(id: String): CollectionEntity?

    @Query("SELECT * FROM collections ORDER BY position ASC, createdAt ASC")
    suspend fun all(): List<CollectionEntity>

    @Query(
        "SELECT c.* FROM collections c INNER JOIN collection_items i ON i.collectionId = c.id " +
            "WHERE i.videoId = :videoId AND i.itemId = i.videoId AND c.id != '" + BuiltInCollections.LIKED +
            "' ORDER BY EXISTS(SELECT 1 FROM item_fields f WHERE f.collectionId = c.id AND f.itemId = i.itemId " +
            "AND f.key = '" + LessonPath.TOPIC + "') DESC, c.position ASC, c.createdAt ASC LIMIT 1",
    )
    suspend fun firstForVideo(videoId: String): CollectionEntity?

    /** Every whole video, in order, of the first collection in which [videoId] has a topic. */
    @Query(
        "SELECT c.id AS collectionId, c.name AS collectionName, i.videoId AS videoId, v.title AS title, " +
            "f.value AS topic, v.durationSec AS durationSec, h.completedAt IS NOT NULL AS done " +
            "FROM collection_items i INNER JOIN collections c ON c.id = i.collectionId " +
            "LEFT JOIN item_fields f ON f.collectionId = i.collectionId AND f.itemId = i.itemId " +
            "AND f.key = '" + LessonPath.TOPIC + "' " +
            "LEFT JOIN videos v ON v.id = i.videoId LEFT JOIN watch_history h ON h.videoId = i.videoId " +
            "WHERE i.itemId = i.videoId AND i.collectionId = (" +
            "SELECT t.collectionId FROM item_fields t INNER JOIN collections o ON o.id = t.collectionId " +
            "WHERE t.itemId = :videoId AND t.key = '" + LessonPath.TOPIC + "' AND o.id != '" + BuiltInCollections.LIKED +
            "' ORDER BY o.position ASC, o.createdAt ASC LIMIT 1) ORDER BY i.position ASC",
    )
    fun lessons(videoId: String): Flow<List<LessonRow>>

    /** Whole videos only. A part does not stand in for its video. */
    @Query(
        "SELECT videoId FROM collection_items WHERE collectionId = :collectionId AND itemId = videoId",
    )
    fun itemIds(collectionId: String): Flow<List<String>>

    @Query(
        "SELECT * FROM collection_items WHERE collectionId = :collectionId AND itemId = videoId " +
            "ORDER BY addedAt DESC LIMIT :limit",
    )
    suspend fun newestItems(collectionId: String, limit: Int): List<CollectionItemEntity>

    @Query("SELECT COUNT(*) FROM collections")
    suspend fun count(): Int

    @Query("SELECT MAX(position) FROM collections")
    suspend fun maxPosition(): Int?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: CollectionEntity)

    @Query("UPDATE collections SET name = :name WHERE id = :id")
    suspend fun updateName(id: String, name: String): Int

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT * FROM collection_items WHERE collectionId = :collectionId ORDER BY position ASC")
    suspend fun items(collectionId: String): List<CollectionItemEntity>

    @Query("SELECT * FROM collection_items WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun findItem(collectionId: String, itemId: String): CollectionItemEntity?

    @Query("SELECT MAX(position) FROM collection_items WHERE collectionId = :collectionId")
    suspend fun maxItemPosition(collectionId: String): Int?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItem(row: CollectionItemEntity)

    @Query("DELETE FROM collection_items WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun deleteItem(collectionId: String, itemId: String): Int

    @Query("DELETE FROM collection_items WHERE collectionId = :collectionId")
    suspend fun deleteItems(collectionId: String): Int

    @Query("UPDATE collection_items SET position = :position WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun updateItemPosition(collectionId: String, itemId: String, position: Int): Int

    /** Whole-video rows only, so a part does not make its video count as collected. */
    @Query(
        "SELECT videoId FROM collection_items WHERE collectionId = :collectionId " +
            "AND itemId = videoId AND videoId IN (:videoIds)",
    )
    suspend fun containedVideoIds(collectionId: String, videoIds: List<String>): List<String>

    @Query("SELECT * FROM collection_channels WHERE collectionId = :collectionId ORDER BY position ASC")
    fun observeChannels(collectionId: String): Flow<List<CollectionChannelEntity>>

    @Query("SELECT COUNT(*) FROM collection_channels WHERE collectionId = :collectionId AND channelId = :channelId")
    suspend fun hasChannel(collectionId: String, channelId: String): Int

    @Query("SELECT MAX(position) FROM collection_channels WHERE collectionId = :collectionId")
    suspend fun maxChannelPosition(collectionId: String): Int?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertChannel(row: CollectionChannelEntity)

    @Query("DELETE FROM collection_channels WHERE collectionId = :collectionId AND channelId = :channelId")
    suspend fun deleteChannel(collectionId: String, channelId: String): Int

    @Query("DELETE FROM collection_channels WHERE collectionId = :collectionId")
    suspend fun deleteChannels(collectionId: String): Int

    @Upsert
    suspend fun upsertField(row: ItemFieldEntity)

    @Query("SELECT * FROM item_fields WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun fields(collectionId: String, itemId: String): List<ItemFieldEntity>

    @Query(
        "SELECT * FROM item_fields WHERE collectionId = :collectionId " +
            "AND itemId IN (:itemIds)",
    )
    suspend fun fieldsFor(collectionId: String, itemIds: List<String>): List<ItemFieldEntity>

    @Query("DELETE FROM item_fields WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun deleteFields(collectionId: String, itemId: String): Int

    @Query("DELETE FROM item_fields WHERE collectionId = :collectionId")
    suspend fun deleteCollectionFields(collectionId: String): Int

    @Query(
        "SELECT i.collectionId AS collectionId, c.type AS collectionType, i.itemId AS itemId, " +
            "i.videoId AS videoId, i.startMs AS startMs, i.endMs AS endMs, i.doneAt AS doneAt " +
            "FROM collection_items i INNER JOIN collections c ON c.id = i.collectionId " +
            "WHERE i.videoId = :videoId AND i.startMs IS NOT NULL",
    )
    suspend fun partsOf(videoId: String): List<PartRow>

    @Query(
        "SELECT startMs FROM collection_items WHERE videoId = :videoId " +
            "AND startMs IS NOT NULL AND doneAt IS NOT NULL",
    )
    fun observeDonePartStarts(videoId: String): Flow<List<Long>>

    @Query(
        "UPDATE collection_items SET watchedMs = :watchedMs, doneAt = :doneAt " +
            "WHERE collectionId = :collectionId AND itemId = :itemId",
    )
    suspend fun updatePartProgress(collectionId: String, itemId: String, watchedMs: Long, doneAt: Long?)
}

/** One lesson of a course, with the course's name. */
data class LessonRow(
    val collectionId: String,
    val collectionName: String,
    val videoId: String,
    val title: String?,
    val topic: String?,
    val durationSec: Long?,
    val done: Boolean,
)

/** A part row joined to its collection, for progress and part.finished. */
data class PartRow(
    val collectionId: String,
    val collectionType: String?,
    val itemId: String,
    val videoId: String,
    val startMs: Long,
    val endMs: Long?,
    val doneAt: Long?,
)
