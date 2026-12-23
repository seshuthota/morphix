package com.morphix.agent

import com.morphix.runtime.definition.DefinitionJson
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.defaultExperience
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Runs [SurveyRequests] through a live model and writes what happened to each request to
 * `agent/build/survey.txt`. Nothing is judged here; the report is read and sorted by hand (plan P11).
 *
 *     MORPHIX_SURVEY=1 ./gradlew :agent:test --tests '*SurveyTest*' --rerun-tasks
 *
 * The profile comes from OPENAI_COMPAT_BASE_URL / _API_KEY / _MODEL (environment first, then
 * `.env`). `MORPHIX_SURVEY_WORKERS` sets how many requests run at once (default 3) and
 * `MORPHIX_SURVEY_ONLY` a `|`-separated list of request ids. Like the live eval, the tools see the
 * default definition and canned rows only, so no user data is sent.
 */
class SurveyTest {

    private fun setting(name: String): String? =
        System.getenv(name)?.takeIf { it.isNotBlank() }
            ?: listOf(File("../.env"), File(".env")).firstOrNull { it.exists() }?.readLines()
                ?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.trim()?.trim('"', '\'')?.takeIf { it.isNotBlank() }

    /** Retries a rate limit twice, then gives up. */
    private class Patient(private val model: ChatModel) : ChatModel {
        override suspend fun complete(request: ChatRequest): ChatReply {
            var attempt = 0
            while (true) {
                try {
                    return model.complete(request)
                } catch (e: ModelException) {
                    if (e.status != 429 || attempt >= 2) throw e
                    delay((e.retryAfterMs ?: (10_000L shl attempt)).coerceIn(1_000, 30_000))
                    attempt++
                }
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MORPHIX_SURVEY", matches = "1")
    fun `survey what can be morphed`() = runBlocking {
        val url = setting("OPENAI_COMPAT_BASE_URL") ?: error("OPENAI_COMPAT_BASE_URL is not set")
        val modelName = setting("OPENAI_COMPAT_MODEL") ?: error("OPENAI_COMPAT_MODEL is not set")
        val key = ModelProfile.keys(setting("OPENAI_COMPAT_API_KEY").orEmpty())
        val profile = ModelProfile(url, modelName, key)
        val workers = System.getenv("MORPHIX_SURVEY_WORKERS")?.toIntOrNull() ?: 3
        val only = System.getenv("MORPHIX_SURVEY_ONLY")?.takeIf { it.isNotBlank() }?.split('|')?.map { it.trim() }
        val requests = SurveyRequests.all.filter { only == null || it.id in only }
        val report = File("build/survey.txt").apply {
            parentFile?.mkdirs()
            writeText("model: $modelName · ${requests.size} requests\n\n")
        }
        val next = AtomicInteger()
        coroutineScope {
            repeat(workers) {
                launch(Dispatchers.Default) {
                    val model = Patient(OpenAiCompatChatModel(profile, http = UrlConnectionPost(readTimeoutMs = 180_000)))
                    while (true) {
                        val request = requests.getOrNull(next.getAndIncrement()) ?: break
                        val text = try {
                            val tools = AgentTools(FakeCore(EvalCases.rows + SurveyRequests.playing), { defaultExperience() })
                            describe(request, Agent(model, tools).run(request.text))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            header(request, "ERROR") + "  ${e.message ?: e.javaClass.simpleName}\n"
                        }
                        println("SURVEY ${text.lineSequence().first()}")
                        synchronized(LOCK) { report.appendText(text + "\n") }
                    }
                }
            }
        }
    }

    private fun header(request: SurveyRequests.Request, kind: String) =
        "[$kind] ${request.area} ${request.id}: ${request.text}\n"

    private fun describe(request: SurveyRequests.Request, result: AgentResult): String = buildString {
        when (val outcome = result.outcome) {
            is AgentOutcome.Proposed -> {
                val requirements = outcome.proposal?.requirements ?: outcome.actions?.requirements.orEmpty()
                val missing = requirements.count { !it.status.satisfied }
                val kind = when {
                    requirements.isNotEmpty() && missing == requirements.size -> "CARD-NOTHING"
                    missing > 0 -> "CARD-PARTIAL"
                    else -> "CARD"
                }
                append(header(request, kind))
                outcome.proposal?.let { proposal ->
                    appendLine("  summary: ${proposal.summary}")
                    proposal.patch.ops.forEach { op ->
                        appendLine("  op: ${DefinitionJson.encodeToJsonElement(PatchOp.serializer(), op).toString().take(260)}")
                    }
                }
                outcome.actions?.let { actions ->
                    if (outcome.proposal == null) appendLine("  summary: ${actions.summary}")
                    actions.actions.forEach { appendLine("  action: ${it.toString().take(200)}") }
                }
                requirements.forEach { appendLine("  [${it.status}] ${it.text}${it.reason?.let { r -> " — $r" }.orEmpty()}") }
                outcome.note?.let { appendLine("  note: ${it.take(300)}") }
            }

            is AgentOutcome.Reply -> {
                append(header(request, "REPLY"))
                appendLine("  ${outcome.text.replace('\n', ' ').take(500)}")
            }

            is AgentOutcome.Failed -> {
                append(header(request, "FAILED"))
                appendLine("  ${outcome.reason.take(300)}")
            }
        }
        appendLine("  tool calls: ${result.steps.joinToString(" ") { if (it.ok) it.tool else "${it.tool}(error)" }}")
    }

    private companion object {
        val LOCK = Any()
    }
}
