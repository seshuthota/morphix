package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface WorkflowRunDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(run: WorkflowRunEntity)

    @Query("SELECT * FROM workflow_runs ORDER BY at DESC, id DESC LIMIT :limit")
    suspend fun newest(limit: Int): List<WorkflowRunEntity>

    @Query("DELETE FROM workflow_runs WHERE id NOT IN (SELECT id FROM workflow_runs ORDER BY at DESC, id DESC LIMIT :keep)")
    suspend fun prune(keep: Int)

    @Query("DELETE FROM workflow_runs")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM workflow_runs")
    suspend fun count(): Int

    @Transaction
    suspend fun insertAndPrune(run: WorkflowRunEntity, keep: Int) {
        insert(run)
        prune(keep)
    }
}
