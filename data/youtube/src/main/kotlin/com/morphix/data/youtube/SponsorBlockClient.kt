package com.morphix.data.youtube

import com.morphix.core.model.SponsorSegment
import com.morphix.core.model.SponsorSegments
import java.net.URLEncoder
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Read-only SponsorBlock lookup. The API is queried by the first four hex characters of the video
 * id's SHA-256, as the project asks, and the response is filtered back to this video. Nothing is
 * submitted and the video title never leaves the device.
 */
@Singleton
class SponsorBlockClient @Inject constructor(private val okHttpClient: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun segments(videoId: String, categories: List<String> = SponsorSegments.DefaultCategories): List<SponsorSegment> =
        withContext(Dispatchers.IO) {
            val prefix = prefix(videoId)
            val wanted = categories.joinToString(",") { "\"$it\"" }
            val url = "$ENDPOINT/$prefix?categories=${encode("[$wanted]")}&actionTypes=${encode("[\"skip\",\"mute\"]")}"
            val request = Request.Builder().url(url).header("Accept", "application/json").build()
            val body = runCatching {
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()
                }
            }.getOrNull() ?: return@withContext emptyList()
            parse(body, videoId)
        }

    internal fun prefix(videoId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
        return digest.take(2).joinToString("") { "%02x".format(it) }
    }

    internal fun parse(jsonText: String, videoId: String): List<SponsorSegment> = runCatching {
        json.decodeFromString(ListSerializer(SponsorBlockEntry.serializer()), jsonText)
            .filter { it.videoID == videoId }
            .flatMap { it.segments }
            .filter { it.segment.size == 2 && it.segment[1] > it.segment[0] }
            .map { raw ->
                SponsorSegment(
                    uuid = raw.UUID ?: "${raw.segment[0]}-${raw.segment[1]}",
                    startMs = (raw.segment[0] * 1000).toLong(),
                    endMs = (raw.segment[1] * 1000).toLong(),
                    category = raw.category,
                    actionType = raw.actionType
                )
            }
    }.getOrDefault(emptyList())

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        const val ENDPOINT = "https://sponsor.ajay.app/api/skipSegments"
    }
}

@Serializable
private data class SponsorBlockEntry(val videoID: String, val segments: List<SponsorBlockRawSegment> = emptyList())

@Serializable
private data class SponsorBlockRawSegment(
    val UUID: String? = null,
    val segment: List<Double> = emptyList(),
    val category: String = "sponsor",
    val actionType: String = "skip"
)
