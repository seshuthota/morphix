package com.morphix.data.local.repo

import androidx.room.withTransaction
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.WatchSnapshot
import com.morphix.data.local.db.HistoryDao
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.VideoDao
import com.morphix.data.local.db.WatchHistoryEntity
import com.morphix.data.local.db.toEntity
import com.morphix.data.local.db.toModel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class HistoryRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: HistoryDao,
    private val videoDao: VideoDao,
) : HistoryRepository {

    override val history: Flow<List<HistoryEntry>> =
        dao.observeAll().map { rows -> rows.map { it.toModel() } }

    override val continueWatching: Flow<List<HistoryEntry>> =
        dao.observeContinueWatching().map { rows -> rows.map { it.toModel() } }

    override suspend fun getPosition(videoId: String): Long? = withContext(Dispatchers.IO) {
        dao.positionOf(videoId)
    }

    override suspend fun record(
        video: VideoItem,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            val existing = dao.find(video.id)
            val duration = when {
                durationMs > 0 -> durationMs
                else -> existing?.durationMs ?: 0L
            }
            val reported = if (completed && duration > 0) duration else positionMs
            // A position below the restart threshold means the user began again from the top.
            val position = when {
                existing == null -> reported
                reported < RESTART_THRESHOLD_MS -> reported
                else -> maxOf(existing.positionMs, reported)
            }
            val reachedEnd = duration > 0 && position * 10 >= duration * 9
            val completedAt = when {
                existing?.completedAt != null -> existing.completedAt
                completed || reachedEnd -> now
                else -> null
            }
            dao.upsert(
                WatchHistoryEntity(
                    videoId = video.id,
                    title = video.title,
                    channelName = video.channelName,
                    channelUrl = video.channelUrl,
                    thumbnailUrl = video.thumbnailUrl,
                    durationMs = duration,
                    positionMs = position.coerceAtLeast(0L),
                    lastWatchedAt = now,
                    completedAt = completedAt,
                ),
            )
            videoDao.upsert(video.toEntity(now))
        }
    }

    override suspend fun markCompleted(videoId: String): Boolean = withContext(Dispatchers.IO) {
        dao.markCompleted(videoId, System.currentTimeMillis()) > 0
    }

    override suspend fun watchStates(videoIds: List<String>): Map<String, WatchSnapshot> =
        withContext(Dispatchers.IO) {
            if (videoIds.isEmpty()) return@withContext emptyMap()
            dao.watchStates(videoIds.distinct()).associate { row ->
                row.videoId to WatchSnapshot(row.positionMs, row.durationMs, row.completedAt)
            }
        }

    override suspend fun delete(videoId: String) = withContext(Dispatchers.IO) {
        dao.delete(videoId)
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        dao.clear()
    }

    private companion object {
        const val RESTART_THRESHOLD_MS = 5_000L
    }
}
