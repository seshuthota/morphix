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
import com.morphix.data.local.db.WatchTimeEntity
import com.morphix.data.local.db.WatchedSpanEntity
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
        val row = dao.find(videoId) ?: return@withContext null
        // Watched to the end: the next play starts over instead of ending at once.
        if (row.durationMs > 0 && row.positionMs >= row.durationMs - END_MARGIN_MS) 0L else row.positionMs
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
            // The latest report wins, also when it is earlier than the stored one: the user went
            // back, and the next play must resume exactly there.
            val position = if (completed && duration > 0) duration else positionMs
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
            videoDao.merge(video.toEntity(now))
        }
    }

    override suspend fun markCompleted(videoId: String): Boolean = withContext(Dispatchers.IO) {
        dao.markCompleted(videoId, System.currentTimeMillis()) > 0
    }

    override suspend fun markNotCompleted(videoId: String): Boolean = withContext(Dispatchers.IO) {
        dao.markNotCompleted(videoId) > 0
    }

    override suspend fun watchStates(videoIds: List<String>): Map<String, WatchSnapshot> =
        withContext(Dispatchers.IO) {
            if (videoIds.isEmpty()) return@withContext emptyMap()
            dao.watchStates(videoIds.distinct()).associate { row ->
                row.videoId to WatchSnapshot(row.positionMs, row.durationMs, row.completedAt)
            }
        }

    override suspend fun delete(videoId: String) = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.delete(videoId)
            dao.clearSpans(videoId)
            dao.clearWatchTime(videoId)
            dao.clearPartProgress(videoId)
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.clear()
            dao.clearAllSpans()
            dao.clearAllWatchTime()
            dao.clearAllPartProgress()
        }
    }

    override suspend fun addWatchTime(videoId: String, day: Long, playedMs: Long) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val old = dao.watchTime(day, videoId)
            val video = videoDao.find(videoId)
            val seen = dao.find(videoId)
            dao.upsertWatchTime(
                WatchTimeEntity(
                    day = day,
                    videoId = videoId,
                    channelId = video?.channelId ?: old?.channelId,
                    channelName = video?.channelName ?: seen?.channelName ?: old?.channelName,
                    channelUrl = video?.channelUrl ?: seen?.channelUrl ?: old?.channelUrl,
                    playedMs = (old?.playedMs ?: 0L) + playedMs,
                ),
            )
        }
    }

    override suspend fun spans(videoId: String): List<Pair<Long, Long>> = withContext(Dispatchers.IO) {
        dao.spans(videoId).map { it.startMs to it.endMs }
    }

    override fun observeSpans(videoId: String): Flow<List<Pair<Long, Long>>> =
        dao.observeSpans(videoId).map { rows -> rows.map { it.startMs to it.endMs } }

    override suspend fun replaceSpans(videoId: String, spans: List<Pair<Long, Long>>) = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.clearSpans(videoId)
            if (spans.isNotEmpty()) {
                dao.insertSpans(spans.map { (start, end) -> WatchedSpanEntity(videoId, start, end) })
            }
        }
    }

    private companion object {
        /** A saved position this close to the end counts as watched to the end. */
        const val END_MARGIN_MS = 10_000L
    }
}
