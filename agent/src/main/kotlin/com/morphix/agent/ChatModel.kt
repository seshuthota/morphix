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

data class ChatRequest(val messages: List<ChatMessage>, val tools: List<ToolSpec>)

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
