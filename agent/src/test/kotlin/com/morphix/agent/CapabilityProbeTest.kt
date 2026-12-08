package com.morphix.agent

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class CapabilityProbeTest {

    /** Answers by the kind of request: tool check or JSON check. */
    private class FakeModel(
        private val onTool: suspend () -> ChatReply,
        private val onJson: suspend () -> ChatReply = { ChatReply("{\"ok\":true,\"n\":3}") },
    ) : ChatModel {
        var requests = 0

        override suspend fun complete(request: ChatRequest): ChatReply {
            requests++
            return if (request.tools.isNotEmpty()) onTool() else onJson()
        }
    }

    private fun toolCall() = ChatReply(
        text = null,
        toolCalls = listOf(ToolCall("call_1", "probe", buildJsonObject { put("value", "ok") })),
    )

    @Test
    fun `a capable model is ready after two requests`() = runTest {
        val model = FakeModel(onTool = { toolCall() })
        val report = CapabilityProbe(model).run()

        assertTrue(report.toolCalling)
        assertTrue(report.jsonReliable)
        assertTrue(report.ready)
        assertEquals(2, model.requests)
        assertNull(report.contextTokens)
        assertNull(report.note)
        assertTrue(report.line().contains("Tools yes"))
    }

    @Test
    fun `the two checks run at the same time`() = runTest {
        val model = FakeModel(
            onTool = {
                delay(10_000)
                toolCall()
            },
            onJson = {
                delay(10_000)
                ChatReply("{\"ok\":true,\"n\":3}")
            },
        )
        CapabilityProbe(model).run()

        assertEquals(10_000, testScheduler.currentTime)
    }

    @Test
    fun `a model that does not call the tool is not ready`() = runTest {
        val model = FakeModel(onTool = { ChatReply("I would rather answer in text.") })
        val report = CapabilityProbe(model).run()

        assertFalse(report.toolCalling)
        assertFalse(report.ready)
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
    fun `an endpoint failure is reported, not thrown`() = runTest {
        val model = FakeModel(onTool = { throw ModelException(500, "boom") })
        val report = CapabilityProbe(model).run()

        assertFalse(report.toolCalling)
        assertNotNull(report.note)
    }
}
