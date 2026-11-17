package com.morphix.assistant

import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatRequest
import com.morphix.agent.OpenAiCompatChatModel
import com.morphix.core.kernel.InterestLabeler
import com.morphix.core.kernel.LabelInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Names "For you" interests with the Assistant's model. It only runs when a real model is
 * configured (never the scripted stand-in), and sends each video's title, channel, YouTube
 * category and a few tags; no ids beyond the video id, no watch times.
 */
class ModelInterestLabeler(private val store: ModelProfileStore) : InterestLabeler {

    override suspend fun label(videos: List<LabelInput>, known: List<String>): Map<String, String> {
        if (videos.isEmpty()) return emptyMap()
        val profile = store.profile() ?: return emptyMap()
        val reply = OpenAiCompatChatModel(profile).complete(
            ChatRequest(
                messages = listOf(ChatMessage.System(SYSTEM_PROMPT), ChatMessage.User(request(videos, known))),
                tools = emptyList(),
            ),
        )
        return parseLabels(reply.text.orEmpty(), videos.map { it.videoId }.toSet())
    }

    internal companion object {
        val SYSTEM_PROMPT = """
            You group a person's watched YouTube videos into interests, like the topic chips on YouTube's home page.
            For each video, give one interest name of 1 to 3 words, in English, Title Case.
            Name the broad area a person follows, not the video's specific subject: "Rust Programming" (not "Rust Web Development" or "Axum"), "Cooking" (not "Masala Pasta"), "Baking", "Fitness", "Formula 1", "Personal Finance".
            Reuse a name from "known" whenever the video belongs to the same area, even if your own name would be a little different. Only create a new name for a clearly different area.
            Answer with only a JSON object mapping each video id to its interest name.
        """.trimIndent()

        fun request(videos: List<LabelInput>, known: List<String>): String = buildJsonObject {
            put("known", buildJsonArray { known.forEach { add(JsonPrimitive(it)) } })
            put("videos", buildJsonArray {
                videos.forEach { video ->
                    add(buildJsonObject {
                        put("id", video.videoId)
                        put("title", video.title)
                        video.channel?.let { put("channel", it) }
                        video.category?.let { put("category", it) }
                        if (video.tags.isNotEmpty()) put("tags", buildJsonArray { video.tags.forEach { add(JsonPrimitive(it)) } })
                    })
                }
            })
        }.toString()

        /** The first JSON object in [text]; only ids that were asked about and short string values. */
        fun parseLabels(text: String, ids: Set<String>): Map<String, String> {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyMap()
            val obj = runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) as? JsonObject }.getOrNull()
                ?: return emptyMap()
            return obj.mapNotNull { (id, value) ->
                val label = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
                if (id in ids && !label.isNullOrEmpty() && label.length <= 40) id to label else null
            }.toMap()
        }
    }
}
