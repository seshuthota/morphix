package com.morphix.agent

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * One turn of a tool-calling conversation, in the shape every OpenAI-compatible API shares.
 * Serializable so a conversation can be saved and resumed after the app is killed.
 */
@Serializable
sealed interface ChatMessage {
    @Serializable
    @SerialName("system")
    data class System(val text: String) : ChatMessage

    @Serializable
    @SerialName("user")
    data class User(val text: String) : ChatMessage

    @Serializable
    @SerialName("assistant")
    data class Assistant(val text: String?, val toolCalls: List<ToolCall> = emptyList()) : ChatMessage

    /** The result of one [ToolCall], always JSON text. */
    @Serializable
    @SerialName("tool")
    data class Tool(val callId: String, val name: String, val content: String) : ChatMessage
}

@Serializable
data class ToolCall(val id: String, val name: String, val arguments: JsonObject)

/** A tool the model may call. [parameters] is a JSON Schema object. */
data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)

data class ChatRequest(
    val messages: List<ChatMessage>,
    val tools: List<ToolSpec>,
    /**
     * Names the conversation for providers that route and cache by it (OpenCode Go refuses a
     * request without one). It comes from the first user message, which every later turn and a
     * resumed conversation still start with, so it stays the same for the whole conversation.
     */
    val session: String = sessionOf(messages),
    /** One small choice: a model that can answer without reasoning first should. */
    val quick: Boolean = false,
) {
    companion object {
        fun sessionOf(messages: List<ChatMessage>): String {
            val first = messages.firstNotNullOfOrNull { (it as? ChatMessage.User)?.text }.orEmpty()
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(first.toByteArray(Charsets.UTF_8))
            return "morphix-" + digest.take(16).joinToString("") { "%02x".format(it) }
        }
    }
}

data class ChatReply(
    val text: String?,
    val toolCalls: List<ToolCall> = emptyList(),
    /** Prompt tokens the provider reported, for pacing an eval. Zero when unknown. */
    val promptTokens: Int = 0,
    /** The provider stopped at its output limit (finish_reason "length"), often mid-reasoning. */
    val truncated: Boolean = false,
)

/**
 * The only thing the agent knows about a language model. The scripted model implements it today;
 * an OpenAI-compatible HTTP client implements it later, and nothing else in the agent changes.
 */
fun interface ChatModel {
    suspend fun complete(request: ChatRequest): ChatReply
}

/**
 * The endpoint refused the model's own output: a tool that does not exist, or arguments that do
 * not match the tool's schema. Some providers validate this themselves and answer with an error
 * instead of passing the call through. The agent tells the model what was wrong and lets it retry.
 */
class InvalidToolCallException(message: String) : Exception(message)
