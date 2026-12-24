package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY lastWatchedAt DESC")
    fun observeAll(): Flow<List<WatchHistoryEntity>>

    @Query(
        "SELECT * FROM watch_history " +
            "WHERE completedAt IS NULL AND positionMs > 5000 " +
            "AND (durationMs <= 0 OR positionMs < durationMs - 30000) " +
            "AND NOT EXISTS (SELECT 1 FROM videos v WHERE v.id = watch_history.videoId AND v.isShort = 1) " +
            "ORDER BY lastWatchedAt DESC LIMIT 20",
    )
    fun observeContinueWatching(): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM watch_history WHERE videoId = :videoId")
    suspend fun find(videoId: String): WatchHistoryEntity?

    @Query("SELECT positionMs FROM watch_history WHERE videoId = :videoId")
    suspend fun positionOf(videoId: String): Long?

    @Upsert
    suspend fun upsert(row: WatchHistoryEntity)

    @Query(
        "UPDATE watch_history SET completedAt = :at, " +
            "positionMs = CASE WHEN durationMs > 0 THEN durationMs ELSE positionMs END " +
            "WHERE videoId = :videoId",
    )
    suspend fun markCompleted(videoId: String, at: Long): Int

    @Query("UPDATE watch_history SET completedAt = NULL, positionMs = 0 WHERE videoId = :videoId")
    suspend fun markNotCompleted(videoId: String): Int

    @Query(
        "SELECT videoId, positionMs, durationMs, completedAt FROM watch_history " +
            "WHERE videoId IN (:videoIds)",
    )
    suspend fun watchStates(videoIds: List<String>): List<WatchStateRow>

    @Query("DELETE FROM watch_history WHERE videoId = :videoId")
    suspend fun delete(videoId: String): Int

    @Query("DELETE FROM watch_history")
    suspend fun clear()

    @Query("SELECT * FROM watched_spans WHERE videoId = :videoId ORDER BY startMs")
    suspend fun spans(videoId: String): List<WatchedSpanEntity>

    @Query("SELECT * FROM watched_spans WHERE videoId = :videoId ORDER BY startMs")
    fun observeSpans(videoId: String): Flow<List<WatchedSpanEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpans(rows: List<WatchedSpanEntity>)

    @Query("DELETE FROM watched_spans WHERE videoId = :videoId")
    suspend fun clearSpans(videoId: String)

    @Query("DELETE FROM watched_spans")
    suspend fun clearAllSpans()

    @Query("SELECT * FROM watch_time WHERE day = :day AND videoId = :videoId")
    suspend fun watchTime(day: Long, videoId: String): WatchTimeEntity?

    @Upsert
    suspend fun upsertWatchTime(row: WatchTimeEntity)

    @Query("DELETE FROM watch_time WHERE videoId = :videoId")
    suspend fun clearWatchTime(videoId: String)

    @Query("DELETE FROM watch_time")
    suspend fun clearAllWatchTime()

    @Query("UPDATE collection_items SET watchedMs = 0, doneAt = NULL WHERE videoId = :videoId")
    suspend fun clearPartProgress(videoId: String)

    @Query("UPDATE collection_items SET watchedMs = 0, doneAt = NULL")
    suspend fun clearAllPartProgress()
}
