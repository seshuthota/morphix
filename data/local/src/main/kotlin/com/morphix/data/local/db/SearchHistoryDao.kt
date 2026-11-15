package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SearchHistoryDao {
    @Query("SELECT query FROM search_history ORDER BY searchedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<String>>

    @Upsert
    suspend fun upsert(row: SearchHistoryEntity)

    @Query(
        "DELETE FROM search_history WHERE query NOT IN " +
            "(SELECT query FROM search_history ORDER BY searchedAt DESC LIMIT :keep)",
    )
    suspend fun trim(keep: Int): Int

    @Query("DELETE FROM search_history WHERE query = :query")
    suspend fun delete(query: String): Int

    @Query("DELETE FROM search_history")
    suspend fun clear()
}
