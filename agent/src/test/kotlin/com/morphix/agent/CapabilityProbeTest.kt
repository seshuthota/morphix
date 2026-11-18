package com.morphix.agent

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class CapabilityProbeTest {

    /** Answers by the kind of request: tool check, JSON check, or a context-size check. */
    private class FakeModel(
        private val onTool: () -> ChatReply,
        private val onJson: () -> ChatReply = { ChatReply("{\"ok\":true,\"n\":3}") },
        private val onContext: (Int) -> ChatReply = { ChatReply("OK") },
    ) : ChatModel {
        var contextChecks = 0

        override suspend fun complete(request: ChatRequest): ChatReply = when {
            request.tools.isNotEmpty() -> onTool()

            request.messages.any { it is ChatMessage.System } -> {
                contextChecks++
                onContext(contextChecks)
            }

            else -> onJson()
        }
    }

    private fun toolCall() = ChatReply(
        text = null,
        toolCalls = listOf(ToolCall("call_1", "probe", buildJsonObject { put("value", "ok") })),
    )

    @Test
    fun `a capable model is reported as ready with a context lower bound`() = runTest {
        val model = FakeModel(onTool = { toolCall() })
        val report = CapabilityProbe(model, contextSteps = listOf(100, 200)).run()

        assertTrue(report.toolCalling)
        assertTrue(report.jsonReliable)
        assertTrue(report.ready)
        assertEquals(200, report.contextTokens)
        assertNull(report.note)
        assertTrue(report.line().contains("Tools yes"))
        assertTrue(report.line().contains("context at least"))
    }

    @Test
    fun `a model that does not call the tool is not ready`() = runTest {
        val model = FakeModel(onTool = { ChatReply("I would rather answer in text.") })
        val report = CapabilityProbe(model).run()

        assertFalse(report.toolCalling)
        assertFalse(report.ready)
        assertEquals(0, model.contextChecks)
        assertNotNull(report.note)
        assertTrue(report.note.contains("check tool"))
    }

    @Test
    fun `a tool call without the argument does not count`() = runTest {
        val model = FakeModel(
            onTool = { ChatReply(null, listOf(ToolCall("call_1", "probe", buildJsonObject {}))) },
        )
        assertFalse(CapabilityProbe(model).run().toolCalling)
    }

    @Test
    fun `unreliable JSON is reported`() = runTest {
        val model = FakeModel(onTool = { toolCall() }, onJson = { ChatReply("ok") })
        val report = CapabilityProbe(model).run()

        assertTrue(report.toolCalling)
        assertFalse(report.jsonReliable)
        assertTrue(report.note?.contains("JSON") == true)
    }

    @Test
    fun `a rate limit stops the context check but keeps the profile`() = runTest {
        val model = FakeModel(
            onTool = { toolCall() },
            onContext = { attempt ->
                if (attempt == 2) throw ModelException(429, "slow down", retryAfterMs = 3_000) else ChatReply("OK")
            },
        )
        val report = CapabilityProbe(model, contextSteps = listOf(100, 200)).run()

        assertTrue(report.ready)
        assertEquals(100, report.contextTokens)
        assertTrue(report.note?.contains("rate limit") == true)
    }

    @Test
    fun `a prompt that is too large stops the ladder silently`() = runTest {
        val model = FakeModel(
            onTool = { toolCall() },
            onContext = { attempt ->
                if (attempt == 2) throw ModelException(413, "request too large") else ChatReply("OK")
            },
        )
        val report = CapabilityProbe(model, contextSteps = listOf(100, 200)).run()

        assertEquals(100, report.contextTokens)
        assertNull(report.note)
    }

    @Test
    fun `an endpoint failure is reported, not thrown`() = runTest {
        val model = FakeModel(onTool = { throw ModelException(500, "boom") })
        val report = CapabilityProbe(model).run()

        assertFalse(report.toolCalling)
        assertNotNull(report.note)
    }
}
