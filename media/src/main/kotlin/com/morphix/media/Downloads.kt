package com.morphix.media

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import com.morphix.core.model.DownloadMetadata
import com.morphix.core.model.StreamDetails
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/** Where one download is, as the UI shows it. */
enum class DownloadState { Queued, Downloading, Completed, Failed, Removing }

/** A saved video with its live transfer state. */
data class DownloadItem(
    val metadata: DownloadMetadata,
    val state: DownloadState,
    val bytesDownloaded: Long = 0,
    val contentLength: Long = 0,
    val failureReason: Int = Download.FAILURE_REASON_NONE
) {
    val percent: Float
        get() = if (contentLength > 0) (bytesDownloaded * 100f / contentLength).coerceIn(0f, 100f) else 0f
}

/**
 * Downloads through Media3's [DownloadManager] into the same [StreamCache] playback reads, so a
 * saved video starts without the network. Requests go through [MorphixDownloadService]; its index
 * survives process death, so the list is restored from disk rather than held in memory.
 */
@UnstableApi
@Singleton
class MediaDownloadStore @Inject constructor(
    @ApplicationContext private val context: Context,
    streamCache: StreamCache,
    okHttpClient: OkHttpClient
) {
    private val executor = Executors.newFixedThreadPool(MAX_PARALLEL)

    /** Null when the cache folder could not be opened; downloads are unavailable then. */
    val manager: DownloadManager? = streamCache.downloadCache?.let { cache ->
        runCatching {
            // The same key factory as playback: a saved span must answer a signed URL's cache key.
            val sources = CacheDataSource.Factory()
                .setCache(cache)
                .setCacheKeyFactory(VideoCacheKeyFactory())
                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(okHttpClient).setUserAgent(USER_AGENT))
            DownloadManager(
                context,
                streamCache.downloadIndex,
                DefaultDownloaderFactory(sources, executor)
            ).apply {
                maxParallelDownloads = MAX_PARALLEL
                minRetryCount = 3
                addListener(
                    object : DownloadManager.Listener {
                        override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) = refresh()

                        override fun onDownloadRemoved(manager: DownloadManager, download: Download) = refresh()

                        override fun onIdle(manager: DownloadManager) = refresh()
                    }
                )
                // Finish anything the process left behind (a killed app has no service).
                resumeDownloads()
            }
        }.getOrNull()
    }

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    /** One row per video: a split download's video and audio requests are summed. */
    private val _videos = MutableStateFlow<List<DownloadItem>>(emptyList())
    val videos: StateFlow<List<DownloadItem>> = _videos.asStateFlow()

    init {
        refresh()
    }

    /** A completed download for [videoId], with every split part present. */
    fun find(videoId: String): DownloadMetadata? {
        if (_videos.value.none { it.metadata.videoId == videoId && it.state == DownloadState.Completed }) return null
        return metadataFor(videoId)
    }

    fun offlineDetails(videoId: String): StreamDetails? {
        find(videoId) ?: return null
        val parts = _items.value
            .filter { it.metadata.videoId == videoId && it.state == DownloadState.Completed }
            .map { it.metadata }
        return metadataFor(videoId)?.toStreamDetails(parts)
    }

    private fun metadataFor(videoId: String): DownloadMetadata? = _items.value
        .filter { it.metadata.videoId == videoId }
        .firstOrNull { it.metadata.role != "audio" }
        ?.metadata

    fun enqueue(metadata: DownloadMetadata) {
        val manager = manager ?: return
        if (_items.value.any {
                it.metadata.videoId == metadata.videoId &&
                    it.metadata.role == metadata.role &&
                    it.state in setOf(DownloadState.Completed, DownloadState.Downloading, DownloadState.Queued)
            }
        ) {
            return
        }
        val requestId = "${metadata.videoId}:${metadata.role}:${metadata.itag}"
        val request = DownloadRequest.Builder(requestId, metadata.url.toUri())
            .setMimeType(metadata.mimeType)
            .setCustomCacheKey(metadata.cacheKey)
            .setData(Json.encodeToString(DownloadMetadata.serializer(), metadata).toByteArray())
            .build()
        DownloadService.sendAddDownload(context, MorphixDownloadService::class.java, request, true)
        refresh()
    }

    fun remove(videoId: String) {
        val ids = _items.value.filter { it.metadata.videoId == videoId }.map { it.metadata }
        if (ids.isEmpty()) return
        _items.value.forEach { item ->
            if (item.metadata.videoId == videoId) {
                val requestId = "${item.metadata.videoId}:${item.metadata.role}:${item.metadata.itag}"
                DownloadService.sendRemoveDownload(context, MorphixDownloadService::class.java, requestId, false)
            }
        }
        refresh()
    }

    private fun refresh() {
        val manager = manager ?: return
        val items = runCatching {
            manager.downloadIndex.getDownloads().use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val download = cursor.download
                        val metadata = metadataOf(download) ?: continue
                        add(
                            DownloadItem(
                                metadata = metadata,
                                state = download.state.toState(),
                                bytesDownloaded = download.bytesDownloaded,
                                contentLength = download.contentLength,
                                failureReason = download.failureReason
                            )
                        )
                    }
                }
            }
        }.getOrElse { emptyList() }
        _items.value = items
        _videos.value = items.groupBy { it.metadata.videoId }.map { (_, parts) ->
            val state = when {
                parts.any { it.state == DownloadState.Removing } -> DownloadState.Removing
                parts.any { it.state == DownloadState.Failed } -> DownloadState.Failed
                parts.all { it.state == DownloadState.Completed } -> DownloadState.Completed
                parts.any { it.state == DownloadState.Downloading } -> DownloadState.Downloading
                else -> DownloadState.Queued
            }
            val shown = parts.firstOrNull { it.metadata.role != "audio" } ?: parts.first()
            DownloadItem(
                metadata = shown.metadata,
                state = state,
                bytesDownloaded = parts.sumOf { it.bytesDownloaded },
                contentLength = parts.sumOf { it.contentLength },
                failureReason = parts.firstOrNull { it.failureReason != Download.FAILURE_REASON_NONE }?.failureReason
                    ?: Download.FAILURE_REASON_NONE
            )
        }
    }

    private fun metadataOf(download: Download): DownloadMetadata? {
        val data = download.request.data ?: return null
        return runCatching {
            Json.decodeFromString(DownloadMetadata.serializer(), data.decodeToString())
        }.getOrNull()
    }

    private fun Int.toState(): DownloadState = when (this) {
        Download.STATE_QUEUED, Download.STATE_STOPPED, Download.STATE_RESTARTING -> DownloadState.Queued
        Download.STATE_DOWNLOADING -> DownloadState.Downloading
        Download.STATE_COMPLETED -> DownloadState.Completed
        Download.STATE_REMOVING -> DownloadState.Removing
        else -> DownloadState.Failed
    }

    private companion object {
        const val MAX_PARALLEL = 3
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
    }
}
