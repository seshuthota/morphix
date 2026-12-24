package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
interface VideoDao {
    @Upsert
    suspend fun upsert(row: VideoEntity)

    /**
     * Stores [row] and keeps what was known before where it knows nothing: the player often has no
     * view count or date for a video that came from a list with both.
     */
    @Transaction
    suspend fun merge(row: VideoEntity) {
        val known = find(row.id) ?: return upsert(row)
        upsert(
            row.copy(
                channelId = row.channelId ?: known.channelId,
                channelName = row.channelName ?: known.channelName,
                channelUrl = row.channelUrl ?: known.channelUrl,
                channelAvatarUrl = row.channelAvatarUrl ?: known.channelAvatarUrl,
                thumbnailUrl = row.thumbnailUrl ?: known.thumbnailUrl,
                durationSec = row.durationSec ?: known.durationSec,
                uploadedAt = row.uploadedAt ?: known.uploadedAt,
                viewCount = row.viewCount ?: known.viewCount,
            ),
        )
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: VideoEntity): Long

    @Query("UPDATE videos SET durationSec = :durationSec, updatedAt = :now WHERE id = :id")
    suspend fun updateDuration(id: String, durationSec: Long, now: Long): Int

    @Query("SELECT * FROM videos WHERE id = :id")
    suspend fun find(id: String): VideoEntity?

    @Query("DELETE FROM videos WHERE id = :id")
    suspend fun delete(id: String): Int
}
