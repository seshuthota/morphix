package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FeedDao {
    @Query("SELECT * FROM feed_items ORDER BY uploadedAt DESC, fetchedAt DESC")
    fun observeAll(): Flow<List<FeedItemEntity>>

    @Query("SELECT MAX(fetchedAt) FROM feed_items")
    fun observeLastFetchedAt(): Flow<Long?>

    @Query("SELECT COUNT(*) FROM feed_items")
    suspend fun count(): Int

    @Query("SELECT videoId, uploadedAt, fetchedAt FROM feed_items")
    suspend fun retentionRows(): List<FeedRetentionRow>

    @Upsert
    suspend fun upsertAll(rows: List<FeedItemEntity>)

    @Query("DELETE FROM feed_items WHERE videoId IN (:videoIds)")
    suspend fun deleteByIds(videoIds: List<String>): Int

    @Query("DELETE FROM feed_items")
    suspend fun deleteAll()

    @Query("SELECT MAX(lastFetchedAt) FROM feed_meta WHERE lastFetchedAt > 0")
    suspend fun lastSuccessfulFetchAt(): Long?

    @Query("SELECT * FROM feed_meta")
    suspend fun allMeta(): List<FeedMetaEntity>

    @Query("SELECT COUNT(*) FROM feed_meta WHERE lastFetchedAt > 0 AND lastError IS NULL")
    suspend fun countHealthyMeta(): Int

    @Query("UPDATE feed_meta SET lastFetchedAt = :at, lastError = NULL WHERE channelId = :channelId")
    suspend fun markFetched(channelId: String, at: Long): Int

    @Query("UPDATE feed_meta SET lastError = :error WHERE channelId = :channelId")
    suspend fun markError(channelId: String, error: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMeta(meta: FeedMetaEntity)

    @Query("DELETE FROM feed_meta")
    suspend fun deleteAllMeta()
}
