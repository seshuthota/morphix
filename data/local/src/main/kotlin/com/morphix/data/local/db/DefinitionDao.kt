package com.morphix.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DefinitionDao {
    @Query("SELECT versionId FROM definition_head WHERE slot = 0")
    suspend fun headId(): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setHead(head: DefinitionHeadEntity)

    @Query("SELECT * FROM definition_versions WHERE id = :id")
    suspend fun get(id: String): DefinitionVersionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(version: DefinitionVersionEntity)

    @Query("SELECT * FROM definition_versions ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun newest(limit: Int): List<DefinitionVersionEntity>

    @Query("SELECT COUNT(*) FROM definition_versions")
    suspend fun count(): Int

    /** Oldest first: id and parent only, for pruning. */
    @Query("SELECT id, parentId FROM definition_versions ORDER BY createdAt ASC, id ASC")
    suspend fun oldestFirst(): List<VersionLink>

    @Query("DELETE FROM definition_versions WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>)
}

data class VersionLink(val id: String, val parentId: String?)
