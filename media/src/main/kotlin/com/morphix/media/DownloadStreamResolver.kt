package com.morphix.media

import com.morphix.core.model.DownloadMetadata
import com.morphix.core.model.StreamDetails
import com.morphix.data.youtube.VideoSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Resolves a fresh stream URL for a queued download. Download requests are persisted, but YouTube's
 * signed URLs expire; resolving at the moment a transfer starts (rather than when the user tapped
 * Download) is what lets an interrupted download resume hours later.
 *
 * Extraction is also needed for the second half of a split download, so a short-lived cache makes
 * the video and audio requests share one call without keeping a stale URL for long.
 */
@Singleton
class DownloadStreamResolver @Inject constructor(private val videoSource: VideoSource, private val links: StreamLinks) {
    private val mutex = Mutex()
    private val cache = HashMap<String, CachedDetails>()

    /** The current streams for [videoId], or null when extraction fails (offline, refused). */
    suspend fun details(videoId: String): StreamDetails? = mutex.withLock {
        val now = System.currentTimeMillis()
        cache[videoId]?.takeIf { now - it.at < TTL_MS }?.let { return it.details }
        val details = runCatching { videoSource.streamDetails(videoId) }.getOrNull() ?: return null
        if (cache.size >= MAX_ENTRIES) cache.clear()
        cache[videoId] = CachedDetails(details, now)
        links.remember(details)
        details
    }

    /**
     * The fresh URL for the exact track in [metadata]. The itag is stable while a video is online,
     * so a saved quality keeps resuming into the bytes already on disk. Null means the track is gone.
     */
    suspend fun track(metadata: DownloadMetadata): ResolvedTrack? {
        val details = details(metadata.videoId) ?: return null
        val options: List<ResolvedTrack> = if (metadata.role == "audio") {
            details.audioStreams.map { ResolvedTrack(it.url, it.mimeType, it.itag) }
        } else {
            (details.videoStreams + details.videoOnlyStreams).map {
                ResolvedTrack(it.url, it.mimeType, it.itag)
            }
        }
        return options.firstOrNull { it.itag == metadata.itag }
    }

    data class ResolvedTrack(val url: String, val mimeType: String, val itag: Int)

    private data class CachedDetails(val details: StreamDetails, val at: Long)

    private companion object {
        const val TTL_MS = 10 * 60 * 1000L
        const val MAX_ENTRIES = 16
    }
}
