package com.morphix.media

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import com.morphix.core.model.DownloadMetadata
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/**
 * Builds each download attempt with a freshly resolved stream URL. Media3 persists the request, so
 * without this a download queued before the app was killed would resume against an expired YouTube
 * signature and fail. The cache key is still `videoId:itag`, so the bytes already written are reused.
 */
@UnstableApi
internal class ResolvingDownloaderFactory(
    private val resolver: DownloadStreamResolver,
    private val sources: CacheDataSource.Factory,
    private val executor: Executor,
) : DownloaderFactory {

    override fun createDownloader(request: DownloadRequest): Downloader {
        val metadata = metadataOf(request)
        val track = metadata?.let { runBlocking { withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { resolver.track(it) } } }
        // A fallback keeps removal working when extraction fails: the downloader removes cache spans
        // by key without touching the network.
        val uri = track?.url ?: request.uri.toString()
        val cacheKey = track?.let { metadata?.cacheKey } ?: request.customCacheKey
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMimeType(track?.mimeType ?: metadata?.mimeType)
            .apply { cacheKey?.let { setCustomCacheKey(it) } }
            .build()
        return ProgressiveDownloader(item, sources, executor)
    }

    private fun metadataOf(request: DownloadRequest): DownloadMetadata? {
        val data = request.data ?: return null
        return runCatching {
            Json.decodeFromString(DownloadMetadata.serializer(), data.decodeToString())
        }.getOrNull()
    }

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 30_000L
    }
}
