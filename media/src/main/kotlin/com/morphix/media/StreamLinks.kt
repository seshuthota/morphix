package com.morphix.media

import android.util.Log
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.StreamKind
import com.morphix.data.youtube.VideoSource
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keeps the links of the videos being played or saved working.
 *
 * For some extractions YouTube hands out links that serve only the first 60 seconds and answer 403
 * for everything after (seen December 2026; it differs between extractions of one video, and all
 * links of one extraction share it). Such a link never recovers, but a new extraction often gives a
 * good one. So a refused link is replaced by the same track of a new extraction, under the player:
 * [RefreshingDataSource] goes on from the same byte, and [verify] finds a bad link while the first
 * minute still plays.
 */
@Singleton
class StreamLinks internal constructor(
    private val fresh: suspend (String) -> StreamDetails?,
    private val refused: suspend (String) -> Boolean,
    private val clock: () -> Long,
) {
    @Inject
    constructor(videoSource: VideoSource, client: OkHttpClient) : this(
        fresh = { videoSource.freshStreamDetails(it) },
        refused = { url -> refusedPastStart(client, url) },
        clock = System::currentTimeMillis,
    )

    /** What stays the same between two extractions. [length] guards against another encoding. */
    private data class Track(val videoId: String, val itag: Int, val audioTrackId: String?, val length: String?)

    private val lock = Any()
    private val mutex = Mutex()

    /** Every link handed out, oldest first, so a player holding an old one can be moved on. */
    private val tracks = LinkedHashMap<String, Track>()
    private val current = HashMap<Track, String>()
    private val refreshes = HashMap<String, MutableList<Long>>()

    fun remember(details: StreamDetails) {
        if (details.streamKind == StreamKind.Live) return
        val links =
            (details.videoStreams + details.videoOnlyStreams).map { it.url to Track(details.video.id, it.itag, null, length(it.url)) } +
                details.audioStreams.map { it.url to Track(details.video.id, it.itag, it.audioTrackId, length(it.url)) }
        synchronized(lock) {
            links.forEach { (url, track) ->
                // Seen before: a replay from remembered details must not bring a refused link back.
                if (track.length != null && tracks.putIfAbsent(url, track) == null) current[track] = url
            }
            while (tracks.size > MAX_LINKS) {
                val (url, track) = tracks.entries.first()
                tracks.remove(url)
                if (current[track] == url) current.remove(track)
            }
        }
    }

    /** The newest link for the track [url] belongs to; [url] itself when it is unknown. */
    fun current(url: String): String = synchronized(lock) { tracks[url]?.let { current[it] } ?: url }

    /**
     * Another link for the track of [refusedUrl], or null when there is none: an unknown link, a
     * track that is gone, or too many tries for this video lately.
     */
    suspend fun replace(refusedUrl: String): String? {
        val track = synchronized(lock) { tracks[refusedUrl] } ?: return null
        return mutex.withLock {
            // The other track's loader, or the check, may have fetched new links meanwhile.
            current(refusedUrl).takeIf { it != refusedUrl }?.let { return@withLock it }
            if (!mayRefresh(track.videoId)) return@withLock null
            val details = try {
                fresh(track.videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@withLock null
            remember(details)
            current(refusedUrl).takeIf { it != refusedUrl }
        }
    }

    /** Checks [url] past its first minute and replaces it until one works or the tries run out. */
    suspend fun verify(url: String) {
        var link = current(url)
        repeat(VERIFY_TRIES) {
            if (length(link) == null || !refused(link)) return
            link = replace(link) ?: return
            delay(VERIFY_PAUSE_MS)
        }
    }

    private fun mayRefresh(videoId: String): Boolean = synchronized(lock) {
        val now = clock()
        val recent = refreshes.getOrPut(videoId) { mutableListOf() }
        recent.removeAll { now - it > REFRESH_WINDOW_MS }
        (recent.size < MAX_REFRESHES).also { if (it) recent += now }
    }

    internal companion object {
        const val MAX_REFRESHES = 8
        private const val REFRESH_WINDOW_MS = 10 * 60 * 1000L
        private const val MAX_LINKS = 600
        private const val VERIFY_TRIES = 5
        private const val VERIFY_PAUSE_MS = 500L
        private const val TAG = "MorphixLinks"

        /** The file's size in bytes, which YouTube puts in the link; null for live and other links. */
        fun length(url: String): String? = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)

        /** Asks for two bytes in the middle of the file. Only a 403 counts; no network is no verdict. */
        private suspend fun refusedPastStart(client: OkHttpClient, url: String): Boolean {
            val middle = (length(url)?.toLongOrNull() ?: return false) / 2
            val request = Request.Builder().url(url)
                .header("User-Agent", StreamCache.USER_AGENT)
                .header("Range", "bytes=$middle-${middle + 1}")
                .build()
            return try {
                val code = runInterruptible(Dispatchers.IO) { client.newCall(request).execute().use { it.code } }
                Log.i(TAG, "link check: $code")
                code == HTTP_REFUSED
            } catch (e: IOException) {
                false
            }
        }

        const val HTTP_REFUSED = 403
    }
}
