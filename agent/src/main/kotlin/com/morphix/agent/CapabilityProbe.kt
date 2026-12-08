package com.morphix.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What a profile can actually do, measured once when it is added (plan P6: "a capability probe").
 * [contextTokens] only appears in reports saved by older builds, which also measured prompt size.
 */
@Serializable
data class ProbeReport(
    val toolCalling: Boolean = false,
    val jsonReliable: Boolean = false,
    val contextTokens: Int? = null,
    val latencyMs: Long = 0,
    val note: String? = null,
) {
    val ready: Boolean get() = toolCalling && jsonReliable

    /** One line for the model dialog; never contains the endpoint's key. */
    fun line(): String = buildString {
        append(if (toolCalling) "Tools yes" else "Tools no")
        append(" · ")
        append(if (jsonReliable) "JSON yes" else "JSON no")
        contextTokens?.let { append(" · context at least ${formatTokens(it)}") }
        if (latencyMs > 0) append(" · $latencyMs ms")
        note?.let { append(" · $it") }
    }

    private fun formatTokens(tokens: Int): String =
        if (tokens >= 1000) "${"%.1f".format(tokens / 1000.0)}k tokens" else "$tokens tokens"
}

/**
 * Checks the two things a tool-calling model must be able to do before the Assistant relies on it:
 * call a tool with valid arguments, and answer with strict JSON. The two requests run at the same
 * time, so the check takes about one model reply (a reasoning model can spend 15 s on each).
 *
 * There is no context-size ladder: it cost three more replies and nothing acted on it. A provider
 * that rejects a real request as too large is handled where it happens (the agent switches to a
 * tighter budget). [ProbeReport.contextTokens] is only filled by checks from older builds.
 *
 * The probe never throws for a bad endpoint; it reports what it found. The caller decides what to
 * do with a profile that fails (the user can still pick it).
 */
class CapabilityProbe(private val model: ChatModel) {
    suspend fun run(): ProbeReport {
        val started = System.currentTimeMillis()
        val (toolCall, json) = coroutineScope {
            val tool = async { toolCalling() }
            val json = async { jsonReliable() }
            tool.await() to json.await()
        }
        val report = ProbeReport(
            toolCalling = toolCall,
            jsonReliable = json,
            latencyMs = System.currentTimeMillis() - started,
        )
        return when {
            !toolCall -> report.copy(note = "The model did not call the check tool with valid arguments.")
            !json -> report.copy(note = "The model did not answer with the requested JSON.")
            else -> report
        }
    }

    private suspend fun toolCalling(): Boolean = try {
        val reply = model.complete(
            ChatRequest(
                messages = listOf(ChatMessage.User("Use the probe tool with value \"ok\". Do not reply in text.")),
                tools = listOf(PROBE_TOOL),
            ),
        )
        val call = reply.toolCalls.firstOrNull { it.name == PROBE_TOOL.name }
        val value = (call?.arguments?.get("value") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        value.equals("ok", ignoreCase = true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private suspend fun jsonReliable(): Boolean = try {
        val reply = model.complete(
            ChatRequest(
                messages = listOf(
                    ChatMessage.User("Reply with only this JSON object, no code fences and no other text: {\"ok\":true,\"n\":3}")
                ),
                tools = emptyList(),
            ),
        )
        val text = reply.text.orEmpty()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return false
        val obj = runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) as? JsonObject }.getOrNull()
            ?: return false
        obj["ok"]?.jsonPrimitive?.booleanOrNull == true && obj["n"]?.jsonPrimitive?.intOrNull == 3
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private companion object {
        val PROBE_TOOL = ToolSpec(
            name = "probe",
            description = "Report the value you were asked for.",
            parameters = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("value", buildJsonObject { put("type", "string") })
                    }
                )
            },
        )
    }
}
