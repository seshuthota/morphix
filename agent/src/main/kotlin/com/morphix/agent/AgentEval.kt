package com.morphix.agent

import com.morphix.core.api.MorphixCore
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.defaultExperience

/** What a request should lead to. Cases assert on the resulting definition, never on a golden patch. */
sealed interface Expectation {
    /** A proposal whose preview satisfies [check]. */
    class Changes(val check: (before: Experience, after: Experience) -> Boolean) : Expectation

    /** A list of data actions, not yet run, that satisfies [check]. */
    class Actions(val check: (List<com.morphix.core.api.Action>) -> Boolean) : Expectation

    /** No proposal: a question back, or "that is not possible". [mentions] must appear in the reply. */
    class NoChange(val mentions: String? = null) : Expectation
}

data class EvalCase(
    val name: String,
    val request: String,
    val expect: Expectation,
    val start: Experience = defaultExperience(),
)

data class EvalResult(val case: EvalCase, val passed: Boolean, val detail: String, val steps: Int, val trace: List<String> = emptyList())

data class EvalReport(val results: List<EvalResult>) {
    val passed: Int get() = results.count { it.passed }
    val passRate: Double get() = if (results.isEmpty()) 0.0 else passed.toDouble() / results.size

    fun summary(): String = buildString {
        appendLine("$passed/${results.size} passed (${"%.0f".format(passRate * 100)}%)")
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
        cases.map { case ->
            val agent = Agent(model(), AgentTools(core, { case.start }))
            val result = agent.run(case.request)
            val (passed, detail) = judge(case, result.outcome, checkWording)
            EvalResult(case, passed, detail, result.steps.size, trace(result.conversation)).also(onResult)
        },
    )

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

    private fun judge(case: EvalCase, outcome: AgentOutcome, checkWording: Boolean): Pair<Boolean, String> = when (val expect = case.expect) {
        is Expectation.Changes -> when (outcome) {
            is AgentOutcome.Proposed ->
                if (expect.check(case.start, outcome.proposal.preview)) true to "ok" else false to "proposal does not do what was asked: ${outcome.proposal.summary}"
            is AgentOutcome.ProposedActions -> false to "expected a definition change, got data actions: ${outcome.proposal.summary}"
            is AgentOutcome.Reply -> false to "expected a change, got a reply: ${outcome.text.take(80)}"
            is AgentOutcome.Failed -> false to outcome.reason
        }
        is Expectation.Actions -> when (outcome) {
            is AgentOutcome.ProposedActions ->
                if (expect.check(outcome.proposal.actions)) true to "ok" else false to "actions do not do what was asked: ${outcome.proposal.lines.joinToString("; ").take(200)}"
            is AgentOutcome.Proposed -> false to "expected data actions, got a definition change: ${outcome.proposal.summary}"
            is AgentOutcome.Reply -> false to "expected data actions, got a reply: ${outcome.text.take(80)}"
            is AgentOutcome.Failed -> false to outcome.reason
        }
        is Expectation.NoChange -> when (outcome) {
            is AgentOutcome.ProposedActions -> false to "expected no change, got: ${outcome.proposal.summary}"
            is AgentOutcome.Proposed -> false to "expected no change, got: ${outcome.proposal.summary}"
            is AgentOutcome.Reply -> {
                val mentions = expect.mentions.takeIf { checkWording }
                if (mentions == null || mentions.lowercase() in outcome.text.lowercase()) true to "ok: ${outcome.text.take(120)}" else false to "reply does not mention '$mentions'"
            }
            is AgentOutcome.Failed -> false to outcome.reason
        }
    }
}
