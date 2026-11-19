package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** The batches and rows of a Google Takeout import (v7). */
@Dao
interface ImportedHistoryDao {
    @Query("SELECT * FROM imported_batch ORDER BY importedAt DESC")
    fun observeBatches(): Flow<List<ImportedBatchEntity>>

    @Query("SELECT * FROM imported_batch ORDER BY importedAt DESC")
    suspend fun batches(): List<ImportedBatchEntity>

    @Query("SELECT * FROM imported_batch WHERE id = :id")
    suspend fun batch(id: String): ImportedBatchEntity?

    @Query("SELECT * FROM imported_watch")
    suspend fun watches(): List<ImportedWatchEntity>

    @Query("SELECT * FROM imported_watch WHERE batchId = :batchId")
    suspend fun watchesOf(batchId: String): List<ImportedWatchEntity>

    @Query("SELECT * FROM imported_search")
    suspend fun searches(): List<ImportedSearchEntity>

    @Query("SELECT * FROM imported_search WHERE batchId = :batchId")
    suspend fun searchesOf(batchId: String): List<ImportedSearchEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBatch(row: ImportedBatchEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWatches(rows: List<ImportedWatchEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSearches(rows: List<ImportedSearchEntity>)

    @Query("DELETE FROM imported_watch WHERE batchId = :batchId")
    suspend fun deleteWatches(batchId: String)

    @Query("DELETE FROM imported_search WHERE batchId = :batchId")
    suspend fun deleteSearches(batchId: String)

    @Query("DELETE FROM imported_batch WHERE id = :batchId")
    suspend fun deleteBatch(batchId: String)

    @Query("DELETE FROM imported_watch")
    suspend fun clearWatches()
}
