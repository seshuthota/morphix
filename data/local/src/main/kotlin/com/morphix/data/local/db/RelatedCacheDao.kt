package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface RelatedCacheDao {
    @Query("SELECT * FROM related_cache WHERE videoId IN (:videoIds)")
    suspend fun find(videoIds: List<String>): List<RelatedCacheEntity>

    @Upsert
    suspend fun upsert(row: RelatedCacheEntity)

    @Query("UPDATE related_cache SET topic = :topic WHERE videoId = :videoId")
    suspend fun setTopic(videoId: String, topic: String): Int

    @Query("DELETE FROM related_cache WHERE fetchedAt < :before")
    suspend fun deleteOlderThan(before: Long): Int

    @Query("DELETE FROM related_cache")
    suspend fun clear()
}
