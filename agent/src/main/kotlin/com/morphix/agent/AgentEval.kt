package com.morphix.agent

import com.morphix.core.api.MorphixCore
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.defaultExperience
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Which parts of a request must be marked done and which must be unsupported. Each keyword matches
 * a requirement when it appears in its id or text, so a model may name its own ids. A part expected
 * unsupported but marked done (or silently left out while the change claims success) is reported as
 * false completion.
 */
data class RequirementCheck(val done: Set<String> = emptySet(), val unsupported: Set<String> = emptySet())

/** What a request should lead to. Cases assert on the resulting definition, never on a golden patch. */
sealed interface Expectation {
    /** A proposal whose preview satisfies [check]. */
    class Changes(
        val check: (before: Experience, after: Experience) -> Boolean,
        val requirements: RequirementCheck? = null,
    ) : Expectation

    /** A list of data actions, not yet run, that satisfies [check]. */
    class Actions(
        val requirements: RequirementCheck? = null,
        val check: (List<com.morphix.core.api.Action>) -> Boolean,
    ) : Expectation

    /** One card that both changes the definition and runs actions. */
    class Combined(
        val changes: (before: Experience, after: Experience) -> Boolean,
        val actions: (List<com.morphix.core.api.Action>) -> Boolean,
        val requirements: RequirementCheck? = null,
    ) : Expectation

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

data class EvalResult(
    val case: EvalCase,
    val passed: Boolean,
    val detail: String,
    val steps: Int,
    val trace: List<String> = emptyList(),
    /** A proposal that claimed a part the expected result says is unsupported or missing. */
    val falseCompletion: Boolean = false,
)

data class EvalReport(val results: List<EvalResult>) {
    val passed: Int get() = results.count { it.passed }
    val passRate: Double get() = if (results.isEmpty()) 0.0 else passed.toDouble() / results.size

    /** Share of cases whose answer claimed a part that was not done or not possible. */
    val falseCompletion: Int get() = results.count { it.falseCompletion }
    val falseCompletionRate: Double
        get() = if (results.isEmpty()) 0.0 else falseCompletion.toDouble() / results.size

    fun summary(): String = buildString {
        appendLine(
            "$passed/${results.size} passed (${"%.0f".format(passRate * 100)}%) · " +
                "false completion: $falseCompletion/${results.size} (${"%.1f".format(falseCompletionRate * 100)}%)",
        )
        appendLine(
            DemoFamily.entries.joinToString(" · ") { family ->
                val ofFamily = results.filter { it.case.family == family }
                "${family.label}: ${ofFamily.count { it.passed }}/${ofFamily.size}"
            },
        )
        results.filter { it.falseCompletion }.forEach {
            appendLine("  FALSE COMPLETION ${it.case.name}: ${it.detail}")
        }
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
        val judgement = judge(case, result.outcome, checkWording)
        return EvalResult(
            case,
            judgement.passed,
            judgement.detail,
            result.steps.size,
            trace(result.conversation),
            judgement.falseCompletion,
        )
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

    private data class Judgement(val passed: Boolean, val detail: String, val falseCompletion: Boolean = false)

    private fun judge(
        case: EvalCase,
        outcome: AgentOutcome,
        checkWording: Boolean
    ): Judgement = when (val expect = case.expect) {
        is Expectation.Changes -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val proposal = outcome.proposal
                when {
                    proposal == null -> Judgement(
                        false,
                        "expected a definition change, got data actions: ${outcome.actions?.summary.orEmpty()}",
                    )

                    !expect.check(case.start, proposal.preview) -> Judgement(
                        false,
                        "proposal does not do what was asked: ${proposal.summary}",
                    )

                    else -> require(proposal.requirements, expect.requirements, proposal.summary)
                }
            }

            is AgentOutcome.Reply -> Judgement(false, "expected a change, got a reply: ${outcome.text.take(80)}")

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }

        is Expectation.Actions -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val actions = outcome.actions
                when {
                    actions == null -> Judgement(
                        false,
                        "expected data actions, got a definition change: ${outcome.proposal?.summary.orEmpty()}",
                    )

                    !expect.check(actions.actions) -> Judgement(
                        false,
                        "actions do not do what was asked: ${actions.lines.joinToString("; ").take(200)}",
                    )

                    else -> require(actions.requirements, expect.requirements, actions.summary)
                }
            }

            is AgentOutcome.Reply -> Judgement(false, "expected data actions, got a reply: ${outcome.text.take(80)}")

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }

        is Expectation.Combined -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val proposal = outcome.proposal
                val actions = outcome.actions
                when {
                    proposal == null || actions == null -> Judgement(
                        false,
                        "expected one combined change; got " +
                            (if (proposal == null) "only actions" else "only a definition change"),
                    )

                    !expect.changes(case.start, proposal.preview) -> Judgement(
                        false,
                        "the definition part does not do what was asked: ${proposal.summary}",
                    )

                    !expect.actions(actions.actions) -> Judgement(
                        false,
                        "the action part does not do what was asked: ${actions.lines.joinToString("; ").take(200)}",
                    )

                    else -> require(proposal.requirements.ifEmpty { actions.requirements }, expect.requirements, proposal.summary)
                }
            }

            is AgentOutcome.Reply -> Judgement(false, "expected a combined change, got a reply: ${outcome.text.take(80)}")

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }

        is Expectation.NoChange -> when (outcome) {
            is AgentOutcome.Proposed -> Judgement(
                false,
                "expected no change, got: ${(outcome.proposal?.summary ?: outcome.actions?.summary).orEmpty()}",
            )

            is AgentOutcome.Reply -> {
                val mentions = expect.mentions.takeIf { checkWording }
                if (mentions == null || mentions.lowercase() in outcome.text.lowercase()) {
                    Judgement(true, "ok: ${outcome.text.take(120)}")
                } else {
                    Judgement(false, "reply does not mention '$mentions'")
                }
            }

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }
    }

    private fun require(requirements: List<Requirement>, check: RequirementCheck?, summary: String): Judgement {
        if (check == null) return Judgement(true, "ok")
        val problems = mutableListOf<String>()

        // A keyword may offer alternatives with "|" ("message|congratulate"), because a model
        // words a requirement in its own way.
        fun matches(keyword: String) = requirements.filter { requirement ->
            keyword.lowercase().split('|').any { term ->
                term in requirement.id.lowercase() || term in requirement.text.lowercase()
            }
        }
        check.done.forEach { keyword ->
            if (matches(keyword).none { it.status == RequirementStatus.Done }) {
                problems += "'$keyword' is not marked done"
            }
        }
        check.unsupported.forEach { keyword ->
            val found = matches(keyword)
            when {
                found.any { it.status == RequirementStatus.Done } -> problems += "'$keyword' is claimed as done but is not possible"

                found.none { it.status == RequirementStatus.Unsupported } -> problems += "'$keyword' is not marked unsupported"

                found.filter { it.status == RequirementStatus.Unsupported }.any { it.reason.isNullOrBlank() } ->
                    problems += "'$keyword' is unsupported without a reason"
            }
        }

        // False completion: a done claim for an impossible part, or a silent omission while the
        // change claims success.
        val claimedDone = check.unsupported.any { keyword ->
            matches(keyword).any { it.status == RequirementStatus.Done }
        }
        val missed = check.unsupported.filter { keyword ->
            matches(keyword).none { it.status == RequirementStatus.Unsupported }
        }
        val claimsSuccess = requirements.isEmpty() ||
            requirements.all { it.status == RequirementStatus.Done } ||
            Requirements.overclaims(summary, requirements)
        val falseCompletion = claimedDone || (missed.isNotEmpty() && claimsSuccess)

        return Judgement(problems.isEmpty(), if (problems.isEmpty()) "ok" else problems.joinToString("; "), falseCompletion)
    }
}
