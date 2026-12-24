package com.morphix.agent

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where a model lives. [apiKeys] may hold several keys; the next is tried on 401 or 429. */
data class ModelProfile(
    val baseUrl: String,
    val model: String,
    val apiKeys: List<String>,
) {
    /** Accepts a base (`…/v1`) or the full `…/chat/completions` URL. */
    val chatUrl: String
        get() = baseUrl.trim().trimEnd('/').let { if (it.endsWith("/chat/completions")) it else "$it/chat/completions" }

    val isComplete: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()

    // Never print keys, not even in a crash log.
    override fun toString(): String = "ModelProfile(baseUrl=$baseUrl, model=$model, keys=${apiKeys.size})"

    companion object {
        /** Splits a comma- or whitespace-separated key list. */
        fun keys(raw: String): List<String> = raw.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

data class HttpReply(val status: Int, val body: String, val headers: Map<String, String> = emptyMap())

/**
 * The one network call the agent makes. Replaceable so the client is tested without a network.
 * [session] is sent as `x-opencode-session`; providers that do not use it ignore the header.
 */
fun interface HttpPost {
    suspend fun post(url: String, bearer: String?, json: String, session: String?): HttpReply
}

class ModelException(val status: Int, message: String, val retryAfterMs: Long? = null) : Exception(message)

/**
 * A chat-completions client for any OpenAI-compatible endpoint (plan P6; no vendor SDK). It maps
 * [ChatRequest] to the wire format and back, and nothing else: no retries beyond key rotation, no
 * streaming. Tool arguments arrive as a JSON string and are parsed leniently.
 */
class OpenAiCompatChatModel(
    private val profile: ModelProfile,
    private val http: HttpPost = UrlConnectionPost(),
    private val temperature: Double = 0.0,
) : ChatModel {

    override suspend fun complete(request: ChatRequest): ChatReply {
        val body = encode(request).toString()
        val keys = profile.apiKeys.ifEmpty { listOf("") }
        var last: HttpReply? = null
        for (key in keys) {
            val reply = http.post(profile.chatUrl, key.ifEmpty { null }, body, request.session)
            if (reply.status in 200..299) return decode(reply.body)
            last = reply
            if (reply.status != 401 && reply.status != 429) break
        }
        val detail = errorDetail(last!!)
        if (last.status == 400 && detail != null && TOOL_ERROR.containsMatchIn(detail)) {
            throw InvalidToolCallException(detail.take(300))
        }
        throw ModelException(last.status, errorMessage(last), retryAfter(last))
    }

    internal fun encode(request: ChatRequest): JsonObject = buildJsonObject {
        put("model", profile.model)
        put("temperature", temperature)
        put(
            "messages",
            buildJsonArray {
                request.messages.forEach { message ->
                    add(
                        when (message) {
                            is ChatMessage.System -> text("system", message.text)

                            is ChatMessage.User -> text("user", message.text)

                            is ChatMessage.Tool -> buildJsonObject {
                                put("role", "tool")
                                put("tool_call_id", message.callId)
                                put("content", message.content)
                            }

                            is ChatMessage.Assistant -> buildJsonObject {
                                put("role", "assistant")
                                put("content", message.text.orEmpty())
                                if (message.toolCalls.isNotEmpty()) {
                                    put(
                                        "tool_calls",
                                        buildJsonArray {
                                            message.toolCalls.forEach { call ->
                                                add(
                                                    buildJsonObject {
                                                        put("id", call.id)
                                                        put("type", "function")
                                                        put(
                                                            "function",
                                                            buildJsonObject {
                                                                put("name", call.name)
                                                                put("arguments", call.arguments.toString())
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        },
                    )
                }
            }
        )
        // gpt-oss reasons before it answers. At its default effort it plans a whole workspace in
        // hidden reasoning and can spend the provider's output limit before making one tool call
        // (finish_reason "length", no content). The agent builds in small parts, so low is enough.
        if (REASONING_EFFORT_MODELS.containsMatchIn(profile.model)) put("reasoning_effort", "low")
        // Reasoning over a choice between videos took DeepSeek 30 s once, and 2 s without it.
        if (request.quick && THINKING_SWITCH_MODELS.containsMatchIn(profile.model)) {
            put("thinking", buildJsonObject { put("type", "disabled") })
        }
        if (request.tools.isNotEmpty()) {
            put("tool_choice", "auto")
            put(
                "tools",
                buildJsonArray {
                    request.tools.forEach { tool ->
                        add(
                            buildJsonObject {
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", tool.name)
                                        put("description", tool.description)
                                        put("parameters", tool.parameters)
                                    }
                                )
                            }
                        )
                    }
                }
            )
        }
    }

    internal fun decode(body: String): ChatReply {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: throw ModelException(200, "The model endpoint did not return JSON.")
        val message = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
            ?: throw ModelException(200, "The model endpoint returned no message.")
        val calls = (message["tool_calls"] as? JsonArray).orEmpty().mapIndexedNotNull { index, element ->
            val call = element as? JsonObject ?: return@mapIndexedNotNull null
            val function = call["function"] as? JsonObject ?: return@mapIndexedNotNull null
            val name = function.text("name") ?: return@mapIndexedNotNull null
            ToolCall(call.text("id") ?: "call_$index", name, arguments(function["arguments"]))
        }
        val text = message.text("content")?.let(::stripThinking)?.trim()?.ifEmpty { null }
        val usage = root["usage"] as? JsonObject
        val finish = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.text("finish_reason")
        return ChatReply(
            text,
            calls,
            promptTokens = (usage?.get("prompt_tokens") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            truncated = finish == "length",
        )
    }

    /** A JSON string, an object, or garbage: garbage becomes `{}` and the tool reports what is missing. */
    private fun arguments(element: JsonElement?): JsonObject = element.asObject() ?: JsonObject(emptyMap())

    private fun errorDetail(reply: HttpReply): String? = runCatching {
        ((Json.parseToJsonElement(reply.body) as? JsonObject)?.get("error") as? JsonObject)?.text("message")
    }.getOrNull()

    /** A `Retry-After` header, or the provider's "try again in 3.2s" wording. */
    private fun retryAfter(reply: HttpReply): Long? {
        val header = reply.headers["retry-after"]?.trim()?.toDoubleOrNull()
        if (header != null) return (header * 1000).toLong().coerceAtLeast(0)
        val detail = errorDetail(reply) ?: return null
        val match = RETRY_IN.find(detail) ?: return null
        return (match.groupValues[1].toDouble() * 1000).toLong().coerceAtLeast(0)
    }

    private fun errorMessage(reply: HttpReply): String {
        val detail = errorDetail(reply)
        return when (reply.status) {
            401 -> "The model rejected the API key."

            // Say whether it is a per-minute or per-day limit; the provider puts that in the body.
            429 -> "The model is rate limited right now." + (detail?.let { " ${it.take(240)}" } ?: " Try again in a minute.")

            413 ->
                "That request was too large for this model's limit. Try a smaller change, or a model with a higher limit." +
                    (detail?.let { " ${it.take(200)}" } ?: "")

            else -> "The model answered HTTP ${reply.status}" + (detail?.let { ": ${it.take(200)}" } ?: ".")
        }
    }

    private fun text(role: String, content: String) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    companion object {
        private val TOOL_ERROR =
            Regex("tool call|tool_use_failed|which was not in request.tools|did not match schema", RegexOption.IGNORE_CASE)
        private val RETRY_IN = Regex("try again in ([0-9.]+)\\s*s", RegexOption.IGNORE_CASE)
        private val THINKING = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)

        /** Models that take an OpenAI-style `reasoning_effort` (low, medium, high). */
        private val REASONING_EFFORT_MODELS = Regex("gpt-oss", RegexOption.IGNORE_CASE)

        /** Models that take DeepSeek's `thinking` switch; others may refuse a field they do not know. */
        private val THINKING_SWITCH_MODELS = Regex("deepseek", RegexOption.IGNORE_CASE)

        /** Reasoning models may inline their scratch work; the user should not see it. */
        fun stripThinking(text: String): String = text.replace(THINKING, "")
    }
}

/** `HttpURLConnection` exists on both the JVM and Android, so the agent needs no HTTP library. */
class UrlConnectionPost(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 90_000,
) : HttpPost {
    override suspend fun post(url: String, bearer: String?, json: String, session: String?): HttpReply =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", "morphix-agent")
                bearer?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
                session?.let { connection.setRequestProperty("x-opencode-session", it) }
                connection.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val headers = connection.headerFields.entries
                    .filter { it.key != null }
                    .associate { it.key.lowercase() to it.value.orEmpty().joinToString(", ") }
                HttpReply(status, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty(), headers)
            } finally {
                connection.disconnect()
            }
        }
}
