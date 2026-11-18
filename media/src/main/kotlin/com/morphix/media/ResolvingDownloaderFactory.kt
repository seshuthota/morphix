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
 *
 * [createDownloader] runs on the download manager's own thread, which every download shares, so
 * the network lookup happens later, inside [Downloader.download], on that download's worker thread.
 * A slow lookup then delays only its own download, not pausing, removal or the other transfers.
 */
@UnstableApi
internal class ResolvingDownloaderFactory(
    private val resolver: suspend (DownloadMetadata) -> DownloadStreamResolver.ResolvedTrack?,
    private val sources: CacheDataSource.Factory,
    private val executor: Executor,
) : DownloaderFactory {

    constructor(resolver: DownloadStreamResolver, sources: CacheDataSource.Factory, executor: Executor) :
        this({ metadata: DownloadMetadata -> resolver.track(metadata) }, sources, executor)

    override fun createDownloader(request: DownloadRequest): Downloader = ResolvingDownloader(request)

    private inner class ResolvingDownloader(private val request: DownloadRequest) : Downloader {
        @Volatile private var current: Downloader? = null

        @Volatile private var canceled = false

        override fun download(progressListener: Downloader.ProgressListener?) {
            val downloader = resolved()
            current = downloader
            // A cancel that arrived during the lookup must still stop the transfer.
            if (canceled) downloader.cancel()
            downloader.download(progressListener)
        }

        override fun cancel() {
            canceled = true
            current?.cancel()
        }

        /** Removal only drops cache spans by key, so it never needs a fresh URL. */
        override fun remove() = fallback(metadataOf(request)).remove()

        private fun resolved(): Downloader {
            val metadata = metadataOf(request) ?: return fallback(null)
            val track = runBlocking { withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { resolver(metadata) } }
                ?: return fallback(metadata)
            return progressive(track.url, track.mimeType, metadata.cacheKey)
        }

        private fun fallback(metadata: DownloadMetadata?): Downloader =
            progressive(request.uri.toString(), metadata?.mimeType, request.customCacheKey ?: metadata?.cacheKey)
    }

    private fun progressive(uri: String, mimeType: String?, cacheKey: String?): Downloader {
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMimeType(mimeType)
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
