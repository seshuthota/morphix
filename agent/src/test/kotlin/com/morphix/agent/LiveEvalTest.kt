package com.morphix.agent

import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Scores a real model on the request suite. Off by default, so the normal build never touches the
 * network or needs a key:
 *
 *     MORPHIX_LIVE_EVAL=1 ./gradlew :agent:test --tests '*LiveEvalTest*' --rerun-tasks
 *
 * The profile comes from OPENAI_COMPAT_BASE_URL / _API_KEY / _MODEL, in the environment or in the
 * git-ignored `.env` at the repo root. The report is written to `agent/build/live-eval.txt`.
 * What is sent: the system prompt, each test request, and tool results built from the *default*
 * definition and an empty fake core, so no user data leaves the machine.
 */
class LiveEvalTest {

    private fun setting(name: String): String? =
        System.getenv(name)?.takeIf { it.isNotBlank() }
            ?: listOf(File("../.env"), File(".env")).firstOrNull { it.exists() }?.readLines()
                ?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.trim()?.trim('"', '\'')?.takeIf { it.isNotBlank() }

    /** Waits out a short rate limit, then gives up; it never retries for ever. */
    private class Patient(private val model: ChatModel) : ChatModel {
        override suspend fun complete(request: ChatRequest): ChatReply {
            var attempt = 0
            while (true) {
                try {
                    return model.complete(request)
                } catch (e: ModelException) {
                    if (e.status != 429 || attempt >= 2) throw e
                    // The provider usually says how long to wait; otherwise back off from 10 s.
                    val wait = e.retryAfterMs ?: (10_000L shl attempt)
                    delay(wait.coerceIn(1_000, 30_000))
                    attempt++
                }
            }
        }
    }

    /**
     * Keeps requests under the provider's tokens-per-minute tier. It estimates the request size
     * (roughly four characters per token), waits when the last minute is full, and replaces the
     * estimate with the provider's own prompt-token count after each reply. This is throttling for
     * the eval only; the app relies on the client's key rotation and retry.
     */
    private class Pacer(
        private val model: ChatModel,
        private val tokensPerMinute: Int = System.getenv("MORPHIX_EVAL_TPM")?.toIntOrNull() ?: 6_000,
    ) : ChatModel {
        private class Sent(val at: Long, var tokens: Int)

        private val sent = mutableListOf<Sent>()
        private val seen = mutableSetOf<String>()

        override suspend fun complete(request: ChatRequest): ChatReply {
            request.messages.lastOrNull { it is ChatMessage.User }?.let { message ->
                val text = (message as ChatMessage.User).text.take(60)
                if (seen.add(text)) progress("case: $text")
            }
            val cost = estimate(request)
            val slot = reserve(cost)
            progress("request: about $cost tokens, ${used()}/$tokensPerMinute used in the last minute")
            val reply = model.complete(request)
            if (reply.promptTokens > 0) slot.tokens = reply.promptTokens
            progress("reply: ${reply.promptTokens} prompt tokens, ${reply.toolCalls.size} tool call(s)")
            return reply
        }

        private suspend fun reserve(cost: Int): Sent {
            while (true) {
                val now = System.currentTimeMillis()
                sent.removeAll { now - it.at > 60_000 }
                if (sent.isEmpty() || used() + cost <= tokensPerMinute) {
                    return Sent(now, cost).also { sent += it }
                }
                delay((60_000 - (now - sent.first().at) + 500).coerceAtLeast(500))
            }
        }

        private fun used() = sent.sumOf { it.tokens }

        private fun progress(text: String) {
            println("EVAL $text")
            File("build").mkdirs()
            File("build/live-eval-progress.txt").appendText("$text\n")
        }

        private fun estimate(request: ChatRequest): Int {
            var chars = 0
            request.messages.forEach { message ->
                chars += when (message) {
                    is ChatMessage.System -> message.text.length
                    is ChatMessage.User -> message.text.length
                    is ChatMessage.Assistant ->
                        (message.text?.length ?: 0) + message.toolCalls.sumOf { it.name.length + it.arguments.toString().length + 40 }
                    is ChatMessage.Tool -> message.content.length + 20
                }
            }
            request.tools.forEach { chars += it.name.length + it.description.length + it.parameters.toString().length }
            return chars / 4 + 100
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MORPHIX_LIVE_EVAL", matches = "1")
    fun `score the configured model`() = runBlocking {
        val profile = ModelProfile(
            baseUrl = setting("OPENAI_COMPAT_BASE_URL") ?: error("OPENAI_COMPAT_BASE_URL is not set"),
            model = setting("OPENAI_COMPAT_MODEL") ?: error("OPENAI_COMPAT_MODEL is not set"),
            apiKeys = ModelProfile.keys(setting("OPENAI_COMPAT_API_KEY").orEmpty()),
        )
        val only = System.getenv("MORPHIX_EVAL_ONLY")?.takeIf { it.isNotBlank() }?.split('|')?.map { it.trim() }
        val cases = EvalCases.all.filter { only == null || only.any { text -> text in it.name } }
        val reportFile = File("build/live-eval.txt")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText("model: ${profile.model}\n")
        // One pacer for the whole run: its budget is per provider, not per case.
        val model = Patient(Pacer(OpenAiCompatChatModel(profile)))
        val report = AgentEval.run(
            cases,
            FakeCore(EvalCases.rows),
            checkWording = false,
            onResult = { result ->
                val line = "${if (result.passed) "PASS" else "FAIL"} ${result.case.name} [${result.steps} tool calls] ${result.detail}"
                println("EVAL $line")
                val trace = if (result.passed) "" else result.trace.joinToString("\n") { "\n     $it" }
                // Append as we go, so an interrupted run still leaves a report.
                reportFile.appendText("$line$trace\n")
            },
        ) { model }
        reportFile.appendText(report.summary())
        println("EVAL ${report.summary()}")
    }
}
