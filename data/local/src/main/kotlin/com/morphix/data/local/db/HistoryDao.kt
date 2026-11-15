package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY lastWatchedAt DESC")
    fun observeAll(): Flow<List<WatchHistoryEntity>>

    @Query(
        "SELECT * FROM watch_history " +
            "WHERE positionMs > 5000 AND (durationMs <= 0 OR positionMs < durationMs - 30000) " +
            "ORDER BY lastWatchedAt DESC LIMIT 20",
    )
    fun observeContinueWatching(): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM watch_history WHERE videoId = :videoId")
    suspend fun find(videoId: String): WatchHistoryEntity?

    @Query("SELECT positionMs FROM watch_history WHERE videoId = :videoId")
    suspend fun positionOf(videoId: String): Long?

    @Upsert
    suspend fun upsert(row: WatchHistoryEntity)

    @Query("DELETE FROM watch_history WHERE videoId = :videoId")
    suspend fun delete(videoId: String): Int

    @Query("DELETE FROM watch_history")
    suspend fun clear()
}
