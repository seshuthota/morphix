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
 *
 * A comma-separated key list runs one worker per key: the provider limits tokens per key, so two
 * keys are two budgets. `MORPHIX_EVAL_TPM` is the budget of **each** worker, default 6,000.
 * What is sent: the system prompt, each test request, and tool results built from the *default*
 * definition and a fake core with canned rows, so no user data leaves the machine.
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
     * Keeps one worker under its key's tokens-per-minute tier. It estimates the request size
     * (roughly four characters per token), waits when the last minute is full, and replaces the
     * estimate with the provider's own prompt-token count after each reply.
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
                delay((60_000 - (now - sent.first().at) + 5_000).coerceAtLeast(1_000))
            }
        }

        private fun used() = sent.sumOf { it.tokens }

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

        private fun progress(text: String) {
            println("EVAL $text")
            synchronized(LiveEvalTest.LOG_LOCK) {
                File("build").mkdirs()
                File("build/live-eval-progress.txt").appendText("$text\n")
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MORPHIX_LIVE_EVAL", matches = "1")
    fun `score the configured model`() = runBlocking {
        val url = setting("OPENAI_COMPAT_BASE_URL") ?: error("OPENAI_COMPAT_BASE_URL is not set")
        val modelName = setting("OPENAI_COMPAT_MODEL") ?: error("OPENAI_COMPAT_MODEL is not set")
        val keys = ModelProfile.keys(setting("OPENAI_COMPAT_API_KEY").orEmpty())
        // One worker per key: provider rate limits are per key. A keyless local endpoint gets one.
        val profiles = keys.map { ModelProfile(url, modelName, listOf(it)) }.ifEmpty { listOf(ModelProfile(url, modelName, emptyList())) }
        val only = System.getenv("MORPHIX_EVAL_ONLY")?.takeIf { it.isNotBlank() }?.split('|')?.map { it.trim() }
        // Repeating a few cases tells a real regression from one unlucky answer.
        val repeat = System.getenv("MORPHIX_EVAL_REPEAT")?.toIntOrNull()?.coerceIn(1, 10) ?: 1
        val picked = EvalCases.all.filter { only == null || only.any { text -> text in it.name } }
        val cases = List(repeat) { picked }.flatten()
        val reportFile = File("build/live-eval.txt")
        reportFile.parentFile?.mkdirs()
        val budget = System.getenv("MORPHIX_EVAL_TPM")?.toIntOrNull() ?: 6_000
        // A slow free endpoint (NVIDIA Mistral) can exceed the app's 90 s read timeout; the eval
        // waits longer by default so a slow answer is not scored as a model failure.
        val readTimeout = System.getenv("MORPHIX_EVAL_TIMEOUT_MS")?.toIntOrNull() ?: 180_000
        reportFile.writeText("model: $modelName (${profiles.size} worker(s), $budget tokens/min each)\n")

        val models = profiles.map { profile ->
            Patient(Pacer(OpenAiCompatChatModel(profile, http = UrlConnectionPost(readTimeoutMs = readTimeout)), budget)) as ChatModel
        }
        val report = AgentEval.runParallel(
            cases = cases,
            core = { FakeCore(EvalCases.rows) },
            checkWording = false,
            models = models.map { model -> { model } },
            onResult = { result ->
                val line = "${if (result.passed) "PASS" else "FAIL"} ${result.case.name} [${result.steps} tool calls] ${result.detail}"
                println("EVAL $line")
                // The calls behind a pass too, short: how many a request takes is what a small model feels.
                val trace = result.trace.filter {
                    it.isNotEmpty()
                }.joinToString("") { "\n     ${it.take(if (result.passed) 110 else 700)}" }
                // Append as we go, so an interrupted run still leaves a report.
                synchronized(LOG_LOCK) { reportFile.appendText("$line$trace\n") }
            },
        )
        synchronized(LOG_LOCK) { reportFile.appendText(report.summary()) }
        println("EVAL ${report.summary()}")
    }

    private companion object {
        /** Serialises the two workers' appends to the progress and report files. */
        val LOG_LOCK = Any()
    }
}
