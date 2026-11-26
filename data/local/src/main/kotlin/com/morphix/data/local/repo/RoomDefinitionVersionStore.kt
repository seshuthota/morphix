package com.morphix.data.local.repo

import androidx.room.withTransaction
import com.morphix.data.local.db.DefinitionDao
import com.morphix.data.local.db.DefinitionHeadEntity
import com.morphix.data.local.db.DefinitionVersionEntity
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.definition.VersionSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Room implementation of the definition store port (review R1). It owns the atomic
 * "insert version + move head" transaction and pruning; it never decodes the JSON.
 */
@Singleton
class RoomDefinitionVersionStore @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: DefinitionDao,
) : DefinitionVersionStore {

    override suspend fun head(): StoredVersion? = io {
        dao.headId()?.let { dao.get(it) }?.toStored()
    }

    override suspend fun get(id: String): StoredVersion? = io { dao.get(id)?.toStored() }

    override suspend fun commit(version: StoredVersion) = io {
        database.withTransaction {
            dao.insert(version.toEntity())
            dao.setHead(DefinitionHeadEntity(versionId = version.id))
            prune(version.id)
        }
    }

    override suspend fun moveHead(id: String): Boolean = io {
        database.withTransaction {
            if (dao.get(id) == null) {
                false
            } else {
                dao.setHead(DefinitionHeadEntity(versionId = id))
                true
            }
        }
    }

    override suspend fun list(limit: Int): List<StoredVersion> = io {
        dao.newest(limit.coerceIn(1, DefinitionVersionStore.MAX_VERSIONS)).map { it.toStored() }
    }

    /** Keeps the head and its parent (the one step Undo goes back to); deletes every other version. */
    private suspend fun prune(headId: String) {
        val links = dao.oldestFirst()
        val keep = setOfNotNull(headId, links.firstOrNull { it.id == headId }?.parentId)
        val victims = links.map { it.id }.filterNot { it in keep }
        victims.chunked(500).forEach { dao.delete(it) }
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun DefinitionVersionEntity.toStored() = StoredVersion(
        id = id,
        parentId = parentId,
        json = json,
        source = VersionSource.fromWire(source),
        summary = summary,
        request = request,
        createdAt = createdAt,
    )

    private fun StoredVersion.toEntity() = DefinitionVersionEntity(
        id = id,
        parentId = parentId,
        json = json,
        source = source.wire,
        summary = summary,
        request = request,
        createdAt = createdAt,
    )
}
