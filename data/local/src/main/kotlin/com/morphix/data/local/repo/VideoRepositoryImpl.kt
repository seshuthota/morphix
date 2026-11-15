package com.morphix.data.local.repo

import com.morphix.core.model.VideoItem
import com.morphix.data.local.VideoRepository
import com.morphix.data.local.db.VideoDao
import com.morphix.data.local.db.toEntity
import com.morphix.data.local.db.toVideo
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
class VideoRepositoryImpl @Inject constructor(
    private val dao: VideoDao,
) : VideoRepository {

    override suspend fun upsert(video: VideoItem) = withContext(Dispatchers.IO) {
        dao.upsert(video.toEntity(System.currentTimeMillis()))
    }

    override suspend fun recordDuration(video: VideoItem) = withContext(Dispatchers.IO) {
        val duration = video.durationSec?.takeIf { it > 0 } ?: return@withContext
        val now = System.currentTimeMillis()
        if (dao.updateDuration(video.id, duration, now) == 0) dao.insertIfAbsent(video.toEntity(now))
    }

    override suspend fun find(videoId: String): VideoItem? = withContext(Dispatchers.IO) {
        dao.find(videoId)?.toVideo()
    }
}
