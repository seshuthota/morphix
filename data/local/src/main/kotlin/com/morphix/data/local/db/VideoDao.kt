package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface VideoDao {
    @Upsert
    suspend fun upsert(row: VideoEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: VideoEntity): Long

    @Query("SELECT * FROM videos WHERE id = :id")
    suspend fun find(id: String): VideoEntity?

    @Query("DELETE FROM videos WHERE id = :id")
    suspend fun delete(id: String): Int
}
