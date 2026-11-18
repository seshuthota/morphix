package com.morphix.data.local.repo

import com.morphix.data.local.RecommendationFeedback
import com.morphix.data.local.RecommendationFeedbackRepository
import com.morphix.data.local.db.RecommendationFeedbackDao
import com.morphix.data.local.db.RecommendationFeedbackEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class RecommendationFeedbackRepositoryImpl @Inject constructor(private val dao: RecommendationFeedbackDao) :
    RecommendationFeedbackRepository {

    override val feedback: Flow<RecommendationFeedback> = dao.observeAll().map { rows ->
        val videos = rows.filter { it.kind == KIND_VIDEO }
        RecommendationFeedback(
            notInterested = videos.map { it.key }.toSet(),
            notInterestedChannels = videos.mapNotNull { it.channelKey }.toSet(),
            notInterestedTitles = videos.associate { it.key to it.label },
            hiddenChannels = rows.filter { it.kind == KIND_CHANNEL }.map { it.key }.toSet(),
            hiddenChannelNames = rows.filter { it.kind == KIND_CHANNEL }.associate { it.key to it.label },
            mutedTopics = rows.filter { it.kind == KIND_TOPIC }.map { it.key }.toSet()
        )
    }

    override suspend fun notInterested(videoId: String, channelId: String?, title: String?): Unit = withContext(Dispatchers.IO) {
        dao.upsert(RecommendationFeedbackEntity(KIND_VIDEO, videoId, channelId, title, System.currentTimeMillis()))
    }

    override suspend fun hideChannel(channelId: String, channelName: String?): Unit = withContext(Dispatchers.IO) {
        dao.upsert(RecommendationFeedbackEntity(KIND_CHANNEL, channelId, channelId, channelName, System.currentTimeMillis()))
    }

    override suspend fun unhideChannel(channelId: String): Unit = withContext(Dispatchers.IO) {
        dao.delete(KIND_CHANNEL, channelId)
        Unit
    }

    override suspend fun restoreVideo(videoId: String): Unit = withContext(Dispatchers.IO) {
        dao.delete(KIND_VIDEO, videoId)
        Unit
    }

    override suspend fun muteTopic(label: String): Unit = withContext(Dispatchers.IO) {
        dao.upsert(RecommendationFeedbackEntity(KIND_TOPIC, label, null, label, System.currentTimeMillis()))
    }

    override suspend fun unmuteTopic(label: String): Unit = withContext(Dispatchers.IO) {
        dao.delete(KIND_TOPIC, label)
        Unit
    }

    override suspend fun clearNotInterested(): Unit = withContext(Dispatchers.IO) {
        dao.deleteKind(KIND_VIDEO)
        Unit
    }

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) { dao.clear() }

    private companion object {
        const val KIND_VIDEO = "video"
        const val KIND_CHANNEL = "channel"
        const val KIND_TOPIC = "topic"
    }
}
