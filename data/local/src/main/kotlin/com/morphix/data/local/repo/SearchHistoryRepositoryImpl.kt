package com.morphix.data.local.repo

import androidx.room.withTransaction
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SearchHistoryDao
import com.morphix.data.local.db.SearchHistoryEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

@Singleton
class SearchHistoryRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: SearchHistoryDao,
) : SearchHistoryRepository {

    override val recent: Flow<List<String>> = dao.observeRecent(MAX_ENTRIES)

    override suspend fun add(query: String): Unit = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext
        database.withTransaction {
            dao.upsert(SearchHistoryEntity(trimmed, System.currentTimeMillis()))
            dao.trim(MAX_ENTRIES)
        }
    }

    override suspend fun delete(query: String): Unit = withContext(Dispatchers.IO) {
        dao.delete(query)
        Unit
    }

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        dao.clear()
    }

    private companion object {
        const val MAX_ENTRIES = 20
    }
}
