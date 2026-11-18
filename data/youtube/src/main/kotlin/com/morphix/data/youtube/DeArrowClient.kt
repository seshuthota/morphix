package com.morphix.data.youtube

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** A community title and thumbnail from DeArrow, when one has enough votes to be useful. */
data class DeArrowBranding(val title: String?, val thumbnailUrl: String?)

/**
 * Read-only DeArrow lookup. Negative answers are cached too, because most videos have no community
 * submission; the cache is bounded and entries expire after an hour.
 */
@Singleton
class DeArrowClient @Inject constructor(private val okHttpClient: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, CachedBranding>()

    suspend fun branding(videoId: String): DeArrowBranding? = withContext(Dispatchers.IO) {
        cache[videoId]?.takeIf { System.currentTimeMillis() - it.at < TTL_MS }?.let { return@withContext it.value }
        // The service accepts the same anonymised prefix as SponsorBlock; the response still names
        // the full video id, so the filter below keeps only this video's row.
        val url = requestUrl(videoId)
        val body = runCatching {
            okHttpClient.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
                .execute()
                .use { response -> if (response.isSuccessful) response.body?.string() else null }
        }.getOrNull()
        val value = body?.let { parse(it, videoId) }
        if (cache.size >= MAX_ENTRIES) cache.clear()
        cache[videoId] = CachedBranding(value, System.currentTimeMillis())
        value
    }

    internal fun requestUrl(videoId: String): String = "$ENDPOINT?videoID=${videoIdHashPrefix(videoId)}"

    internal fun parse(jsonText: String, videoId: String): DeArrowBranding? = runCatching {
        val entry = json.decodeFromString(ListSerializer(Entry.serializer()), jsonText)
            .firstOrNull { it.videoID == videoId }
            ?: return@runCatching null
        val title = entry.titles
            .filter { !it.original && it.title.isNotBlank() }
            .maxByOrNull { it.votes }
            ?.title
        val thumbnail = entry.thumbnails
            .filter { !it.original }
            .maxByOrNull { it.votes }
            ?.let { "$THUMBNAIL_ENDPOINT?videoID=$videoId&time=${it.timestamp}" }
        if (title == null && thumbnail == null) null else DeArrowBranding(title, thumbnail)
    }.getOrNull()

    private data class CachedBranding(val value: DeArrowBranding?, val at: Long)

    @Serializable
    private data class Entry(val videoID: String, val titles: List<Title> = emptyList(), val thumbnails: List<Thumbnail> = emptyList())

    @Serializable
    private data class Title(val title: String = "", val original: Boolean = false, val votes: Int = 0)

    @Serializable
    private data class Thumbnail(val timestamp: Double = 0.0, val original: Boolean = false, val votes: Int = 0)

    private companion object {
        const val ENDPOINT = "https://sponsor.ajay.app/api/branding"
        const val THUMBNAIL_ENDPOINT = "https://dearrow-thumb.ajay.app/api/v1/getThumbnail"
        const val TTL_MS = 60 * 60 * 1000L
        const val MAX_ENTRIES = 100
    }
}
