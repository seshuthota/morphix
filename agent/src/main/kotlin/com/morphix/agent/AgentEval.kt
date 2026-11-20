package com.morphix.agent

import com.morphix.core.api.MorphixCore
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.defaultExperience
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What a request should lead to. Cases assert on the resulting definition, never on a golden patch. */
sealed interface Expectation {
    /** A proposal whose preview satisfies [check]. */
    class Changes(val check: (before: Experience, after: Experience) -> Boolean) : Expectation

    /** A list of data actions, not yet run, that satisfies [check]. */
    class Actions(val check: (List<com.morphix.core.api.Action>) -> Boolean) : Expectation

    /** No proposal: a question back, or "that is not possible". [mentions] must appear in the reply. */
    class NoChange(val mentions: String? = null) : Expectation
}

/** Which acceptance demo a case belongs to (plan §0). The eval reports each family separately. */
enum class DemoFamily(val label: String) {
    Layout("Demo 1"),
    Create("Demo 2"),
    Behave("Demo 3"),
}

data class EvalCase(
    val name: String,
    val family: DemoFamily,
    val request: String,
    val expect: Expectation,
    val start: Experience = defaultExperience(),
    /**
     * False when the keyword stand-in ([ScriptedChatModel]) has no rule for this request, so the
     * scripted eval skips it. A real model always runs every case.
     */
    val scripted: Boolean = true,
)

data class EvalResult(val case: EvalCase, val passed: Boolean, val detail: String, val steps: Int, val trace: List<String> = emptyList())

data class EvalReport(val results: List<EvalResult>) {
    val passed: Int get() = results.count { it.passed }
    val passRate: Double get() = if (results.isEmpty()) 0.0 else passed.toDouble() / results.size

    fun summary(): String = buildString {
        appendLine("$passed/${results.size} passed (${"%.0f".format(passRate * 100)}%)")
        appendLine(
            DemoFamily.entries.joinToString(" · ") { family ->
                val ofFamily = results.filter { it.case.family == family }
                "${family.label}: ${ofFamily.count { it.passed }}/${ofFamily.size}"
            },
        )
        results.filterNot { it.passed }.forEach { appendLine("  FAIL ${it.case.name}: ${it.detail}") }
    }
}

/**
 * Runs requests through the real agent loop and tools against a model. The same cases run against
 * the scripted model in CI and, later, against a real provider profile to score it.
 */
object AgentEval {
    /**
     * [checkWording] off skips [Expectation.NoChange.mentions]: a real model words its replies
     * freely, so only "it did not propose a change" is judged.
     */
    suspend fun run(
        cases: List<EvalCase>,
        core: MorphixCore,
        checkWording: Boolean = true,
        onResult: (EvalResult) -> Unit = {},
        model: () -> ChatModel,
    ): EvalReport = EvalReport(
        cases.map { case -> runOne(case, core, checkWording, model()).also(onResult) },
    )

    /**
     * Runs the suite over several models (one per provider key) at once. Each worker takes the next
     * case from a shared queue, so a slow case does not hold the others; results keep the case
     * order. [core] is a factory because each worker needs its own stateless core instance.
     */
    suspend fun runParallel(
        cases: List<EvalCase>,
        core: () -> MorphixCore,
        checkWording: Boolean = true,
        onResult: (EvalResult) -> Unit = {},
        models: List<() -> ChatModel>,
    ): EvalReport {
        require(models.isNotEmpty()) { "at least one model" }
        val next = java.util.concurrent.atomic.AtomicInteger()
        val results = java.util.concurrent.ConcurrentHashMap<Int, EvalResult>()
        coroutineScope {
            models.forEach { model ->
                launch(Dispatchers.Default) {
                    while (true) {
                        val index = next.getAndIncrement()
                        if (index >= cases.size) break
                        val case = cases[index]
                        val result = try {
                            runOne(case, core(), checkWording, model())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            EvalResult(case, false, "runner error: ${e.message ?: e.javaClass.simpleName}", 0)
                        }
                        results[index] = result
                        onResult(result)
                    }
                }
            }
        }
        return EvalReport((0 until cases.size).mapNotNull { results[it] })
    }

    /** Runs one case through a fresh agent and judges the outcome. */
    suspend fun runOne(
        case: EvalCase,
        core: MorphixCore,
        checkWording: Boolean = true,
        model: ChatModel,
    ): EvalResult {
        val agent = Agent(model, AgentTools(core, { case.start }))
        val result = agent.run(case.request)
        val (passed, detail) = judge(case, result.outcome, checkWording)
        return EvalResult(case, passed, detail, result.steps.size, trace(result.conversation))
    }

    /** The tool calls and any errors, for diagnosing a failed case without a debugger. */
    private fun trace(conversation: List<ChatMessage>): List<String> = buildList {
        conversation.forEach { message ->
            when (message) {
                is ChatMessage.Assistant -> message.toolCalls.forEach {
                    add("-> ${it.name} ${it.arguments.toString().take(300)}")
                }

                is ChatMessage.Tool -> if (message.content.startsWith("{\"ok\":false")) {
                    add("<- ${message.name} ERROR ${message.content.take(400)}")
                }

                else -> Unit
            }
        }
        add("") // keeps a trailing line after the last entry
    }

    private fun judge(
        case: EvalCase,
        outcome: AgentOutcome,
        checkWording: Boolean
    ): Pair<Boolean, String> = when (val expect = case.expect) {
        is Expectation.Changes -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val proposal = outcome.proposal
                when {
                    proposal == null ->
                        false to "expected a definition change, got data actions: ${outcome.actions?.summary.orEmpty()}"

                    expect.check(case.start, proposal.preview) -> true to "ok"

                    else -> false to "proposal does not do what was asked: ${proposal.summary}"
                }
            }

            is AgentOutcome.Reply -> false to "expected a change, got a reply: ${outcome.text.take(80)}"

            is AgentOutcome.Failed -> false to outcome.reason
        }

        is Expectation.Actions -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val actions = outcome.actions
                when {
                    actions == null ->
                        false to "expected data actions, got a definition change: ${outcome.proposal?.summary.orEmpty()}"

                    expect.check(actions.actions) -> true to "ok"

                    else -> false to "actions do not do what was asked: ${actions.lines.joinToString("; ").take(200)}"
                }
            }

            is AgentOutcome.Reply -> false to "expected data actions, got a reply: ${outcome.text.take(80)}"

            is AgentOutcome.Failed -> false to outcome.reason
        }

        is Expectation.NoChange -> when (outcome) {
            is AgentOutcome.Proposed ->
                false to
                    "expected no change, got: ${(outcome.proposal?.summary ?: outcome.actions?.summary).orEmpty()}"

            is AgentOutcome.Reply -> {
                val mentions = expect.mentions.takeIf { checkWording }
                if (mentions == null ||
                    mentions.lowercase() in outcome.text.lowercase()
                ) {
                    true to "ok: ${outcome.text.take(120)}"
                } else {
                    false to
                        "reply does not mention '$mentions'"
                }
            }

            is AgentOutcome.Failed -> false to outcome.reason
        }
    }
}
