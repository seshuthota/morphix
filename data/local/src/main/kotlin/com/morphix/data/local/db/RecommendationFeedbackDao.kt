package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RecommendationFeedbackDao {
    @Query("SELECT * FROM recommendation_feedback ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RecommendationFeedbackEntity>>

    @Upsert
    suspend fun upsert(row: RecommendationFeedbackEntity)

    @Query("DELETE FROM recommendation_feedback WHERE kind = :kind AND `key` = :key")
    suspend fun delete(kind: String, key: String): Int

    @Query("DELETE FROM recommendation_feedback WHERE kind = :kind")
    suspend fun deleteKind(kind: String): Int

    @Query("DELETE FROM recommendation_feedback")
    suspend fun clear()
}
