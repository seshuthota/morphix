package com.morphix.agent

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class OpenAiCompatChatModelTest {
    private class FakeHttp(private val replies: MutableList<HttpReply>) : HttpPost {
        val calls = mutableListOf<Triple<String, String?, String>>()
        val sessions = mutableListOf<String?>()
        override suspend fun post(url: String, bearer: String?, json: String, session: String?): HttpReply {
            calls += Triple(url, bearer, json)
            sessions += session
            return replies.removeAt(0)
        }
    }

    private val profile = ModelProfile("https://example.test/v1", "m1", listOf("k1", "k2"))
    private val tool = ToolSpec("get_definition", "Read", buildJsonObject { put("type", "object") })

    private fun ok(message: String) = HttpReply(200, """{"choices":[{"message":$message}]}""")

    @Test
    fun `urls, key lists and toString`() {
        assertEquals("https://example.test/v1/chat/completions", profile.chatUrl)
        assertEquals("https://x/v1/chat/completions", ModelProfile("https://x/v1/chat/completions/", "m", emptyList()).chatUrl)
        assertEquals(listOf("a", "b"), ModelProfile.keys("a, b\n"))
        assertTrue("k1" !in profile.toString())
    }

    @Test
    fun `every request names its conversation, the same on every turn`() = runTest {
        val http = FakeHttp(MutableList(3) { ok("""{"role":"assistant","content":"ok"}""") })
        val client = OpenAiCompatChatModel(profile, http)
        val system = ChatMessage.System("rules")
        val first = listOf(system, ChatMessage.User("make it dark"))
        client.complete(ChatRequest(first, listOf(tool)))
        client.complete(ChatRequest(first + ChatMessage.Assistant("done") + ChatMessage.User("thanks"), listOf(tool)))
        client.complete(ChatRequest(listOf(ChatMessage.System("other rules"), ChatMessage.User("add a tab")), listOf(tool)))

        val (a, b, c) = http.sessions
        assertTrue(a!!.startsWith("morphix-"))
        assertEquals(a, b)
        assertTrue(a != c)
    }

    @Test
    fun `a conversation is encoded in the chat-completions format`() = runTest {
        val http = FakeHttp(mutableListOf(ok("""{"role":"assistant","content":"hi"}""")))
        val call = ToolCall("c1", "get_definition", buildJsonObject { put("scope", "theme") })
        OpenAiCompatChatModel(profile, http).complete(
            ChatRequest(
                listOf(
                    ChatMessage.System("sys"),
                    ChatMessage.User("hello"),
                    ChatMessage.Assistant(null, listOf(call)),
                    ChatMessage.Tool("c1", "get_definition", "{}"),
                ),
                listOf(tool),
            ),
        )
        val (url, bearer, body) = http.calls.single()
        assertEquals(profile.chatUrl, url)
        assertEquals("k1", bearer)
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals("m1", (json["model"] as JsonPrimitive).content)
        val messages = json["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "tool"), messages.map { (it["role"] as JsonPrimitive).content })
        val sent = messages[2]["tool_calls"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject
        assertEquals("{\"scope\":\"theme\"}", (sent["arguments"] as JsonPrimitive).content)
        assertEquals("c1", (messages[3]["tool_call_id"] as JsonPrimitive).content)
        assertEquals(
            "get_definition",
            (json["tools"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject["name"] as JsonPrimitive).content
        )
    }

    @Test
    fun `tool calls are decoded leniently and thinking is stripped`() = runTest {
        val http = FakeHttp(
            mutableListOf(
                ok(
                    """{"role":"assistant","content":"<think>hmm</think> Sure.","tool_calls":[
                    {"id":"a","type":"function","function":{"name":"get_definition","arguments":"{\"scope\":\"outline\"}"}},
                    {"type":"function","function":{"name":"propose_changes","arguments":"not json"}}]}""",
                ),
            ),
        )
        val reply = OpenAiCompatChatModel(profile, http).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        assertEquals("Sure.", reply.text)
        assertEquals("outline", (reply.toolCalls[0].arguments["scope"] as JsonPrimitive).content)
        assertEquals("call_1", reply.toolCalls[1].id)
        assertTrue(reply.toolCalls[1].arguments.isEmpty())
        assertTrue("tools" !in http.calls.single().third)
    }

    @Test
    fun `the next key is tried on 401 and 429, and other errors stop`() = runTest {
        val rotating = FakeHttp(mutableListOf(HttpReply(429, "{}"), ok("""{"content":"ok"}""")))
        assertEquals("ok", OpenAiCompatChatModel(profile, rotating).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList())).text)
        assertEquals(listOf<String?>("k1", "k2"), rotating.calls.map { it.second })

        val limited = FakeHttp(mutableListOf(HttpReply(429, "{}"), HttpReply(429, "{}")))
        val error = assertFailsWith<ModelException> {
            OpenAiCompatChatModel(profile, limited).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        }
        assertEquals(429, error.status)

        val broken = FakeHttp(mutableListOf(HttpReply(500, """{"error":{"message":"boom"}}""")))
        val failure = assertFailsWith<ModelException> {
            OpenAiCompatChatModel(profile, broken).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        }
        assertTrue(failure.message!!.contains("boom"))
        assertEquals(1, broken.calls.size)
        assertTrue("k1" !in failure.message!!)
    }

    @Test
    fun `a provider-side tool validation error is a recoverable exception`() = runTest {
        val http =
            FakeHttp(
                mutableListOf(
                    HttpReply(
                        400,
                        """{"error":{"message":"tool call validation failed: attempted to call tool 'x' which was not in request.tools"}}"""
                    )
                )
            )
        val error = assertFailsWith<InvalidToolCallException> {
            OpenAiCompatChatModel(profile, http).complete(ChatRequest(listOf(ChatMessage.User("x")), listOf(tool)))
        }
        assertTrue(error.message!!.contains("not in request.tools"))
    }

    @Test
    fun `a rate limit carries the wait and usage carries the prompt tokens`() = runTest {
        val fromHeader = FakeHttp(mutableListOf(HttpReply(429, "{}", mapOf("retry-after" to "7"))))
        val headerError = assertFailsWith<ModelException> {
            OpenAiCompatChatModel(profile.copy(apiKeys = listOf("k1")), fromHeader)
                .complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        }
        assertEquals(7_000, headerError.retryAfterMs)

        val fromBody = FakeHttp(
            mutableListOf(HttpReply(429, """{"error":{"message":"Rate limit reached; try again in 12.5s"}}""")),
        )
        val bodyError = assertFailsWith<ModelException> {
            OpenAiCompatChatModel(profile.copy(apiKeys = listOf("k1")), fromBody)
                .complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        }
        assertEquals(12_500, bodyError.retryAfterMs)

        val withUsage = FakeHttp(
            mutableListOf(
                HttpReply(
                    200,
                    """{"choices":[{"message":{"content":"ok"}}],"usage":{"prompt_tokens":1234,"completion_tokens":5}}""",
                ),
            ),
        )
        val reply = OpenAiCompatChatModel(profile, withUsage).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        assertEquals(1_234, reply.promptTokens)
    }

    @Test
    fun `no key sends no authorization and an empty reply has no text`() = runTest {
        val http = FakeHttp(mutableListOf(ok("""{"content":""}""")))
        val reply = OpenAiCompatChatModel(profile.copy(apiKeys = emptyList()), http)
            .complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        assertNull(http.calls.single().second)
        assertNull(reply.text)
    }

    @Test
    fun `a rate limit says which limit it is`() = runTest {
        val body = """{"error":{"message":"Rate limit reached on tokens per day (TPD): Limit 200000, Used 199631."}}"""
        val http = FakeHttp(mutableListOf(HttpReply(429, body), HttpReply(429, body)))
        val error = assertFailsWith<ModelException> {
            OpenAiCompatChatModel(profile, http).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        }
        val message = error.message.orEmpty()
        assertTrue(message.contains("tokens per day"), message)
        assertTrue(message.contains("199631"), message)

        val tooLarge = FakeHttp(
            mutableListOf(
                HttpReply(
                    413,
                    """{"error":{"message":"Request too large on tokens per minute (TPM): Limit 8000, Requested 9000."}}""",
                ),
            ),
        )
        val large = assertFailsWith<ModelException> {
            OpenAiCompatChatModel(profile, tooLarge).complete(ChatRequest(listOf(ChatMessage.User("x")), emptyList()))
        }
        assertTrue(large.message.orEmpty().contains("tokens per minute"), large.message)
    }

    @Test
    fun `gpt-oss gets low reasoning effort and a cut-off reply is marked`() = runTest {
        val http = FakeHttp(
            mutableListOf(
                HttpReply(200, """{"choices":[{"message":{"role":"assistant","content":""},"finish_reason":"length"}]}"""),
                ok("""{"role":"assistant","content":"hi"}"""),
            ),
        )
        val reply = OpenAiCompatChatModel(ModelProfile("https://x/v1", "openai/gpt-oss-20b", listOf("k")), http)
            .complete(ChatRequest(listOf(ChatMessage.User("hi")), listOf(tool)))
        assertTrue(reply.truncated)
        assertTrue("\"reasoning_effort\":\"low\"" in http.calls.single().third)

        OpenAiCompatChatModel(profile, http).complete(ChatRequest(listOf(ChatMessage.User("hi")), listOf(tool)))
        assertTrue("reasoning_effort" !in http.calls.last().third, "other models are left as they are")
    }

    @Test
    fun `a quick question turns thinking off where the model has a switch for it`() = runTest {
        suspend fun sent(model: String, quick: Boolean): String {
            val http = FakeHttp(mutableListOf(ok("""{"role":"assistant","content":"hi"}""")))
            OpenAiCompatChatModel(ModelProfile("https://x/v1", model, listOf("k")), http)
                .complete(ChatRequest(listOf(ChatMessage.User("hi")), listOf(tool), quick = quick))
            return http.calls.single().third
        }
        assertTrue(""""thinking":{"type":"disabled"}""" in sent("deepseek-v4.1-flash", quick = true))
        assertTrue("thinking" !in sent("deepseek-v4.1-flash", quick = false))
        assertTrue("thinking" !in sent("some-other-model", quick = true))
    }
}
