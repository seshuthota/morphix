package com.morphix.data.local.repo

import androidx.room.withTransaction
import com.morphix.core.model.FeedRefreshResult
import com.morphix.core.model.VideoItem
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.db.FeedDao
import com.morphix.data.local.db.FeedItemEntity
import com.morphix.data.local.db.FeedMetaEntity
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SubscriptionDao
import com.morphix.data.local.db.SubscriptionEntity
import com.morphix.data.local.db.toVideo
import com.morphix.data.local.feed.FeedItemKey
import com.morphix.data.local.feed.FeedPolicy
import com.morphix.data.local.feed.FeedRecord
import com.morphix.data.local.util.mapBounded
import com.morphix.data.youtube.VideoSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class FeedRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val feedDao: FeedDao,
    private val subscriptionDao: SubscriptionDao,
    private val videoSource: VideoSource
) : FeedRepository {
    private var clock: () -> Long = System::currentTimeMillis

    /** Test seam: a controllable clock for the global and per-channel freshness windows. */
    internal constructor(
        database: MorphixDatabase,
        feedDao: FeedDao,
        subscriptionDao: SubscriptionDao,
        videoSource: VideoSource,
        clock: () -> Long
    ) : this(database, feedDao, subscriptionDao, videoSource) {
        this.clock = clock
    }

    private val refreshMutex = Mutex()

    override val feed: Flow<List<VideoItem>> = feedDao.observeAll().map { rows ->
        FeedPolicy.toVideos(rows.map { FeedRecord(it.toVideo(), it.fetchedAt) })
    }

    override val lastUpdated: Flow<Long?> = feedDao.observeLastFetchedAt()

    private val _newUploads = MutableSharedFlow<List<VideoItem>>(extraBufferCapacity = 8)
    override val newUploads: Flow<List<VideoItem>> = _newUploads

    override suspend fun refresh(force: Boolean): FeedRefreshResult = refreshMutex.withLock {
        withContext(Dispatchers.IO) { doRefresh(force) }
    }

    override suspend fun clearCache() = withContext(Dispatchers.IO) {
        database.withTransaction {
            feedDao.deleteAll()
            feedDao.deleteAllMeta()
        }
    }

    private suspend fun doRefresh(force: Boolean): FeedRefreshResult {
        val startedAt = clock()
        if (!force && isFresh(startedAt)) return cachedResult(startedAt)

        val subscriptions = subscriptionDao.getAll()
        if (subscriptions.isEmpty()) {
            database.withTransaction {
                feedDao.deleteAll()
                feedDao.deleteAllMeta()
            }
            return FeedRefreshResult(0, 0, 0, clock() - startedAt)
        }

        // A full refresh (pull to refresh / the feed.refresh action) refetches every channel. An
        // automatic one skips channels that succeeded within CHANNEL_TTL_MS, so a large subscription
        // list costs proportional requests, and a failed channel is retried on the next pass.
        val meta = feedDao.allMeta().associateBy { it.channelId }
        val due = subscriptions.filter { force || channelIsDue(meta[it.channelId], startedAt) }
        if (due.isEmpty()) return cachedResult(startedAt)
        val outcomes = due.mapBounded(MAX_CONCURRENCY) { fetchChannel(it) }
        val fetchedAt = clock()
        val known = feedDao.retentionRows().map { it.videoId }.toSet()
        val uploads = outcomes.flatMap { outcome ->
            // Read since it was followed: one followed again may have been read long ago.
            val readBefore = meta[outcome.subscription.channelId]?.lastFetchedAt
                ?.takeIf { it > 0 && it >= outcome.subscription.subscribedAt } ?: return@flatMap emptyList()
            outcome.items.filter { it.id !in known && (it.uploadedAt ?: 0L) > readBefore - UPLOAD_SLACK_MS }.map { video ->
                video.copy(
                    channelId = outcome.subscription.channelId,
                    channelName = video.channelName ?: outcome.subscription.name
                )
            }
        }.distinctBy { it.id }.sortedBy { it.uploadedAt }.takeLast(MAX_NEW_UPLOADS)
        database.withTransaction {
            val rows = outcomes
                .flatMap { outcome ->
                    outcome.items.map { video ->
                        video.toEntity(outcome.subscription, fetchedAt, outcome.avatarUrl)
                    }
                }
                .distinctBy { it.videoId }
            if (rows.isNotEmpty()) feedDao.upsertAll(rows)
            outcomes.forEach { outcome ->
                val avatar = outcome.avatarUrl
                if (avatar != null && avatar != outcome.subscription.avatarUrl) {
                    subscriptionDao.updateDetails(
                        channelId = outcome.subscription.channelId,
                        url = outcome.subscription.url,
                        name = outcome.subscription.name,
                        avatarUrl = avatar
                    )
                }
            }
            outcomes.forEach { recordMeta(it, fetchedAt) }
            prune(fetchedAt)
        }

        if (uploads.isNotEmpty()) _newUploads.emit(uploads)

        val failed = outcomes.count { it.error != null }
        return FeedRefreshResult(
            fetchedChannels = outcomes.size - failed,
            failedChannels = failed,
            itemCount = feedDao.count(),
            durationMs = clock() - startedAt
        )
    }

    private suspend fun isFresh(now: Long): Boolean {
        val last = feedDao.lastSuccessfulFetchAt() ?: return false
        val elapsed = now - last
        return elapsed in 0 until MIN_REFRESH_INTERVAL_MS
    }

    private fun channelIsDue(meta: FeedMetaEntity?, now: Long): Boolean =
        meta == null || meta.lastError != null || now - meta.lastFetchedAt >= CHANNEL_TTL_MS

    private suspend fun cachedResult(startedAt: Long): FeedRefreshResult = FeedRefreshResult(
        fetchedChannels = feedDao.countHealthyMeta(),
        failedChannels = feedDao.allMeta().count { it.lastError != null },
        itemCount = feedDao.count(),
        durationMs = clock() - startedAt
    )

    private suspend fun fetchChannel(subscription: SubscriptionEntity): ChannelOutcome {
        val fromFeed = attempt(CHANNEL_TIMEOUT_MS) {
            videoSource.channelFeed(subscription.channelId, subscription.name).map { it.video }
        }
        if (fromFeed is Attempt.Success<List<VideoItem>> && fromFeed.value.isNotEmpty()) {
            val items = withTabDurations(subscription, fromFeed.value)
            return ChannelOutcome(
                subscription,
                items,
                null,
                avatarFor(subscription, items)
            )
        }

        val fromVideos = attempt(CHANNEL_TIMEOUT_MS) {
            videoSource.channelVideos(subscription.url).items.take(MAX_FALLBACK_ITEMS)
        }
        if (fromVideos is Attempt.Success<List<VideoItem>> && fromVideos.value.isNotEmpty()) {
            return ChannelOutcome(
                subscription,
                fromVideos.value,
                null,
                avatarFor(subscription, fromVideos.value)
            )
        }

        val reasons = buildList {
            (fromFeed as? Attempt.Failure)?.let { add("feed: ${it.reason}") }
            (fromVideos as? Attempt.Failure)?.let { add("videos: ${it.reason}") }
        }
        return ChannelOutcome(
            subscription = subscription,
            items = emptyList(),
            error = reasons.ifEmpty { listOf("no videos returned") }.joinToString("; ")
        )
    }

    /**
     * The RSS feed has no durations. Fill them from the Videos tab (one extra request per channel);
     * a failure keeps the RSS rows as they are. Shorts are not on the Videos tab and stay unknown
     * until their stream details load (see `VideoRepository.recordDuration`).
     */
    private suspend fun withTabDurations(subscription: SubscriptionEntity, items: List<VideoItem>): List<VideoItem> {
        if (items.all { it.durationSec != null }) return items
        val durations = attempt(CHANNEL_TIMEOUT_MS) {
            videoSource.channelVideoDurations(subscription.channelId)
        }
        val known = (durations as? Attempt.Success<Map<String, Long>>)?.value.orEmpty()
        if (known.isEmpty()) return items
        return items.map { video -> if (video.durationSec != null) video else video.copy(durationSec = known[video.id]) }
    }

    /**
     * Channel feeds usually omit the uploader avatar. Resolve it once and persist it on the
     * subscription so later refreshes (and every feed card) are instant.
     */
    private suspend fun avatarFor(subscription: SubscriptionEntity, items: List<VideoItem>): String? {
        subscription.avatarUrl?.let { return it }
        items.firstNotNullOfOrNull { it.channelAvatarUrl }?.let { return it }
        return attempt(AVATAR_TIMEOUT_MS) {
            videoSource.channel(subscription.url).avatarUrl
        }.let { (it as? Attempt.Success)?.value }
    }

    private suspend fun recordMeta(outcome: ChannelOutcome, fetchedAt: Long) {
        val channelId = outcome.subscription.channelId
        if (outcome.error == null) {
            val updated = feedDao.markFetched(channelId, fetchedAt)
            if (updated == 0) feedDao.insertMeta(FeedMetaEntity(channelId, fetchedAt, null))
        } else {
            val updated = feedDao.markError(channelId, outcome.error)
            if (updated == 0) feedDao.insertMeta(FeedMetaEntity(channelId, 0L, outcome.error))
        }
    }

    private suspend fun prune(now: Long) {
        val rows = feedDao.retentionRows().map {
            FeedItemKey(it.videoId, it.uploadedAt, it.fetchedAt)
        }
        FeedPolicy.staleIds(rows, now)
            .chunked(FeedPolicy.DELETE_CHUNK_SIZE)
            .forEach { ids -> feedDao.deleteByIds(ids) }
    }

    private fun VideoItem.toEntity(subscription: SubscriptionEntity, fetchedAt: Long, avatarUrl: String?): FeedItemEntity = FeedItemEntity(
        videoId = id,
        channelId = subscription.channelId,
        channelName = channelName ?: subscription.name,
        channelUrl = channelUrl ?: subscription.url,
        channelAvatarUrl = channelAvatarUrl ?: avatarUrl ?: subscription.avatarUrl,
        title = title,
        url = url,
        thumbnailUrl = thumbnailUrl,
        durationSec = durationSec,
        uploadedAt = uploadedAt,
        viewCount = viewCount,
        isShort = isShort,
        isLive = isLive,
        fetchedAt = fetchedAt
    )

    private suspend fun <T> attempt(timeoutMs: Long, block: suspend () -> T): Attempt<T> = try {
        val value = withTimeoutOrNull(timeoutMs) { block() }
        if (value == null) Attempt.Failure("timed out") else Attempt.Success(value)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        Attempt.Failure(error.message ?: error.javaClass.simpleName)
    }

    private data class ChannelOutcome(
        val subscription: SubscriptionEntity,
        val items: List<VideoItem>,
        val error: String?,
        val avatarUrl: String? = null
    )

    private sealed interface Attempt<out T> {
        data class Success<T>(val value: T) : Attempt<T>

        data class Failure(val reason: String) : Attempt<Nothing>
    }

    private companion object {
        const val MIN_REFRESH_INTERVAL_MS = 15 * 60 * 1000L

        /** YouTube lists a video a while after its upload time. */
        const val UPLOAD_SLACK_MS = 24 * 60 * 60 * 1000L

        /** After weeks offline only the newest are worth an event each. */
        const val MAX_NEW_UPLOADS = 20

        const val CHANNEL_TTL_MS = 30 * 60 * 1000L
        const val MAX_CONCURRENCY = 8
        const val CHANNEL_TIMEOUT_MS = 20_000L
        const val AVATAR_TIMEOUT_MS = 10_000L
        const val MAX_FALLBACK_ITEMS = 30
    }
}
