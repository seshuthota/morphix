package com.morphix.agent

import kotlinx.coroutines.CancellationException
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
 * What a profile can actually do, measured once when it is added (plan P6: "a capability probe
 * (tool calling, JSON reliability, context size)"). [contextTokens] is a lower bound: the largest
 * prompt the endpoint accepted in this check, not the model's advertised window.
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
 * Checks three things a tool-calling model must be able to do before the Assistant relies on it:
 * call a tool with valid arguments, answer with strict JSON, and accept a moderately large prompt.
 * It is deliberately small: three requests at most for the first two, then a short context ladder.
 *
 * The probe never throws for a bad endpoint; it reports what it found. The caller decides what to
 * do with a profile that fails (the user can still pick it).
 */
class CapabilityProbe(
    private val model: ChatModel,
    /** Prompt sizes to try, in estimated tokens. The last accepted one is the reported lower bound. */
    private val contextSteps: List<Int> = listOf(1_000, 3_000, 6_000),
) {
    suspend fun run(): ProbeReport {
        var report = ProbeReport()
        val started = System.currentTimeMillis()
        val toolCall = toolCalling()
        report = report.copy(toolCalling = toolCall, latencyMs = System.currentTimeMillis() - started)
        if (!toolCall) {
            return report.copy(note = "The model did not call the check tool with valid arguments.")
        }
        val json = jsonReliable()
        report = report.copy(jsonReliable = json)
        if (!json) return report.copy(note = "The model did not answer with the requested JSON.")
        return context(report)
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

    private suspend fun context(report: ProbeReport): ProbeReport {
        var accepted: Int? = null
        for (tokens in contextSteps.sorted()) {
            val estimated = tokens
            try {
                val reply = model.complete(
                    ChatRequest(
                        messages = listOf(
                            ChatMessage.System("This is a context check. " + FILLER.repeat(estimated * 4 / FILLER.length)),
                            ChatMessage.User("Reply with the single word OK."),
                        ),
                        tools = emptyList(),
                    ),
                )
                accepted = maxOf(estimated, reply.promptTokens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelException) {
                val note = when {
                    e.status == 429 -> "The provider's rate limit stopped the context check at about $estimated tokens; try again later."
                    e.status == 413 || tooLarge(e.message) -> null
                    else -> "The context check stopped at about $estimated tokens: ${e.message?.take(120)}"
                }
                return report.copy(contextTokens = accepted, note = note)
            } catch (e: Exception) {
                return report.copy(
                    contextTokens = accepted,
                    note = "The context check stopped at about $estimated tokens: ${(e.message ?: e.javaClass.simpleName).take(120)}",
                )
            }
        }
        return report.copy(contextTokens = accepted)
    }

    private fun tooLarge(message: String?): Boolean =
        message != null &&
            Regex("too large|context length|maximum context|limit exceeded", RegexOption.IGNORE_CASE).containsMatchIn(message)

    private companion object {
        const val FILLER = "The quick brown fox jumps over the lazy dog. "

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
