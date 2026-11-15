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

    /** Waits out rate limits instead of failing the case. */
    private class Patient(private val model: ChatModel) : ChatModel {
        override suspend fun complete(request: ChatRequest): ChatReply {
            var wait = 15_000L
            repeat(4) {
                try {
                    return model.complete(request)
                } catch (e: ModelException) {
                    if (e.status != 429) throw e
                    delay(wait)
                    wait *= 2
                }
            }
            return model.complete(request)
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
        val only = System.getenv("MORPHIX_EVAL_ONLY")?.takeIf { it.isNotBlank() }
        val cases = EvalCases.all.filter { only == null || only in it.name }
        val lines = mutableListOf("model: ${profile.model}")
        val report = AgentEval.run(
            cases,
            FakeCore(),
            checkWording = false,
            onResult = { result ->
                val line = "${if (result.passed) "PASS" else "FAIL"} ${result.case.name} [${result.steps} tool calls] ${result.detail}"
                println("EVAL $line")
                lines += line
            },
        ) { Patient(OpenAiCompatChatModel(profile)) }
        lines += report.summary()
        File("build").mkdirs()
        File("build/live-eval.txt").writeText(lines.joinToString("\n"))
        println("EVAL ${report.summary()}")
    }
}
