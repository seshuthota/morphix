package com.morphix.media

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.DownloadMetadata
import com.morphix.core.model.DownloadSelection
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoStreamOption
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Where one download is, as the UI shows it. */
enum class DownloadState { Queued, Downloading, Completed, Failed, Removing }

/** A saved video with its live transfer state. */
data class DownloadItem(
    val metadata: DownloadMetadata,
    val state: DownloadState,
    val bytesDownloaded: Long = 0,
    val contentLength: Long = 0,
    val failureReason: Int = Download.FAILURE_REASON_NONE,
) {
    val percent: Float
        get() = if (contentLength > 0) (bytesDownloaded * 100f / contentLength).coerceIn(0f, 100f) else 0f
}

/**
 * The app-facing download surface. The kernel and the player use it so a saved video can be
 * started, checked and removed without depending on Media3's types.
 */
interface VideoDownloads {
    /** One row per video; a split download's two requests are summed. */
    val videos: StateFlow<List<DownloadItem>>

    fun isSaved(videoId: String): Boolean

    /** The saved tracks, ready to play without extraction; null when not fully saved. */
    fun offlineDetails(videoId: String): StreamDetails?

    /**
     * Saves the best progressive tracks this device can play. [details] is reused when it is the
     * same video (the player already resolved it); otherwise a fresh extraction runs. Returns false
     * when the video has no downloadable pair or downloads are unavailable.
     */
    suspend fun save(videoId: String, details: StreamDetails? = null): Boolean

    fun remove(videoId: String)
}

/**
 * Downloads through Media3's [DownloadManager] into a cache playback reads, so a saved video starts
 * without the network. Requests go through [MorphixDownloadService]; its index survives process
 * death, so the list is restored from disk rather than held in memory.
 *
 * The stored URL is a placeholder: [ResolvingDownloaderFactory] resolves a fresh one at every
 * attempt, because YouTube signatures expire while a download waits.
 */
@UnstableApi
@Singleton
class MediaDownloadStore @Inject constructor(
    @ApplicationContext private val context: Context,
    streamCache: StreamCache,
    private val resolver: DownloadStreamResolver,
    private val settingsRepository: com.morphix.data.local.SettingsRepository,
) : VideoDownloads {
    private val executor = Executors.newFixedThreadPool(MAX_PARALLEL)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Media3 reports state changes, not bytes; this polls the index while a transfer runs. */
    private var progressJob: Job? = null

    private val downloadedParts = MutableStateFlow<List<DownloadItem>>(emptyList())

    /** One row per video: a split download's video and audio requests are summed. */
    private val _videos = MutableStateFlow<List<DownloadItem>>(emptyList())
    override val videos: StateFlow<List<DownloadItem>> = _videos.asStateFlow()

    /** Null when the cache folder could not be opened; downloads are unavailable then. */
    val manager: DownloadManager? = streamCache.downloadDataSourceFactory?.let { sources ->
        runCatching {
            DownloadManager(
                context,
                streamCache.downloadIndex,
                ResolvingDownloaderFactory(resolver, sources, executor),
            ).apply {
                maxParallelDownloads = MAX_PARALLEL
                minRetryCount = 3
                addListener(
                    object : DownloadManager.Listener {
                        // State changes arrive here; byte progress is polled below.
                        override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) =
                            merge(download)

                        override fun onDownloadRemoved(manager: DownloadManager, download: Download) = refresh()

                        override fun onIdle(manager: DownloadManager) = refresh()
                    },
                )
                // Finish anything the process left behind (a killed app has no service).
                resumeDownloads()
            }
        }.getOrNull()
    }

    init {
        refresh()
    }

    override fun isSaved(videoId: String): Boolean =
        _videos.value.any { it.metadata.videoId == videoId && it.state == DownloadState.Completed }

    override fun offlineDetails(videoId: String): StreamDetails? {
        if (!isSaved(videoId)) return null
        val parts = downloadedParts.value
            .filter { it.metadata.videoId == videoId && it.state == DownloadState.Completed }
            .map { it.metadata }
        return metadataFor(videoId)?.toStreamDetails(parts)
    }

    override suspend fun save(videoId: String, details: StreamDetails?): Boolean {
        if (manager == null) return false
        if (isSaved(videoId)) return true
        val fetched = details?.takeIf { it.video.id == videoId } ?: resolver.details(videoId) ?: return false
        // The saved audio is the track playback would pick: the preferred language, else original.
        val language = settingsRepository.settings.first().audioLanguage
        val resolved = fetched.copy(audioStreams = StreamSelector.audioTrackStreams(fetched.audioStreams, null, language))
        val choice = DownloadSelection.pick(resolved, canPlay = DeviceCodecs::canPlay) ?: return false
        enqueue(videoMetadata(videoId, resolved, choice.video, choice.role))
        choice.audio?.let { enqueue(audioMetadata(videoId, resolved, it)) }
        return true
    }

    override fun remove(videoId: String) {
        val manager = manager ?: return
        val requests = runCatching {
            manager.downloadIndex.getDownloads().use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val download = cursor.download
                        if (metadataOf(download)?.videoId == videoId) add(download.request.id)
                    }
                }
            }
        }.getOrDefault(emptyList())
        if (requests.isEmpty()) return
        requests.forEach {
            DownloadService.sendRemoveDownload(context, MorphixDownloadService::class.java, it, false)
        }
        refresh()
    }

    private fun enqueue(metadata: DownloadMetadata) {
        if (downloadedParts.value.any {
                it.metadata.requestId == metadata.requestId &&
                    it.state in setOf(DownloadState.Completed, DownloadState.Downloading, DownloadState.Queued)
            }
        ) {
            return
        }
        val request = DownloadRequest.Builder(metadata.requestId, metadata.url.toUri())
            .setMimeType(metadata.mimeType)
            .setCustomCacheKey(metadata.cacheKey)
            .setData(Json.encodeToString(DownloadMetadata.serializer(), metadata).toByteArray())
            .build()
        DownloadService.sendAddDownload(context, MorphixDownloadService::class.java, request, true)
        refresh()
        startProgressPolling()
    }

    private fun refresh() {
        val manager = manager ?: return
        val items = runCatching {
            manager.downloadIndex.getDownloads().use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val download = cursor.download
                        val metadata = metadataOf(download) ?: continue
                        add(download.toItem(metadata))
                    }
                }
            }
        }.getOrElse { emptyList() }
        downloadedParts.value = items.sortedBy { it.metadata.requestId }
        publishVideos()
        startProgressPolling()
    }

    /**
     * Refreshes the list while anything is transferring. `onDownloadChanged` covers starts, stops
     * and failures; it does not fire often enough to move a percentage. Polling the index is cheap
     * (one small SQLite read) and stops as soon as nothing is queued.
     */
    private fun startProgressPolling() {
        if (progressJob?.isActive == true) return
        val active = downloadedParts.value.any {
            it.state == DownloadState.Downloading || it.state == DownloadState.Queued
        }
        if (!active) return
        progressJob = scope.launch {
            while (isActive) {
                delay(PROGRESS_POLL_MS)
                refresh()
                if (downloadedParts.value.none {
                        it.state == DownloadState.Downloading || it.state == DownloadState.Queued
                    }
                ) {
                    return@launch
                }
            }
        }
    }

    /** Applies one live transfer update without waiting for the index to be written. */
    private fun merge(download: Download) {
        val metadata = metadataOf(download) ?: return
        val item = download.toItem(metadata)
        downloadedParts.update { current ->
            (current.filterNot { it.metadata.requestId == metadata.requestId } + item)
                .sortedBy { it.metadata.requestId }
        }
        publishVideos()
        startProgressPolling()
    }

    private fun publishVideos() {
        _videos.value = downloadedParts.value.groupBy { it.metadata.videoId }.map { (_, parts) ->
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
                    ?: Download.FAILURE_REASON_NONE,
            )
        }
    }

    private fun metadataFor(videoId: String): DownloadMetadata? = downloadedParts.value
        .filter { it.metadata.videoId == videoId }
        .firstOrNull { it.metadata.role != "audio" }
        ?.metadata

    private fun videoMetadata(videoId: String, details: StreamDetails, stream: VideoStreamOption, role: String) = DownloadMetadata(
        videoId = videoId,
        title = details.video.title,
        channelId = details.video.channelId,
        channelName = details.video.channelName,
        channelUrl = details.video.channelUrl,
        thumbnailUrl = details.video.thumbnailUrl,
        durationMs = (details.video.durationSec ?: 0) * 1000,
        url = stream.url,
        mimeType = stream.mimeType,
        width = stream.width,
        height = stream.height,
        itag = stream.itag,
        qualityLabel = stream.qualityLabel,
        role = role,
        chapters = details.chapters,
    )

    private fun audioMetadata(videoId: String, details: StreamDetails, stream: AudioStreamOption) = DownloadMetadata(
        videoId = videoId,
        title = details.video.title,
        channelId = details.video.channelId,
        channelName = details.video.channelName,
        channelUrl = details.video.channelUrl,
        thumbnailUrl = details.video.thumbnailUrl,
        durationMs = (details.video.durationSec ?: 0) * 1000,
        url = stream.url,
        mimeType = stream.mimeType,
        itag = stream.itag,
        qualityLabel = "",
        role = "audio",
        chapters = details.chapters,
    )

    private fun metadataOf(download: Download): DownloadMetadata? {
        val data = download.request.data ?: return null
        return runCatching {
            Json.decodeFromString(DownloadMetadata.serializer(), data.decodeToString())
        }.getOrNull()
    }

    private fun Download.toItem(metadata: DownloadMetadata) = DownloadItem(
        metadata = metadata,
        state = state.toState(),
        bytesDownloaded = bytesDownloaded,
        contentLength = contentLength,
        failureReason = failureReason,
    )

    private fun Int.toState(): DownloadState = when (this) {
        Download.STATE_QUEUED, Download.STATE_STOPPED, Download.STATE_RESTARTING -> DownloadState.Queued
        Download.STATE_DOWNLOADING -> DownloadState.Downloading
        Download.STATE_COMPLETED -> DownloadState.Completed
        Download.STATE_REMOVING -> DownloadState.Removing
        else -> DownloadState.Failed
    }

    private companion object {
        const val MAX_PARALLEL = 3
        const val PROGRESS_POLL_MS = 500L
    }
}
