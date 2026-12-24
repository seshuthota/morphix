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
data class RequirementCheck(
    val done: Set<String> = emptySet(),
    val unsupported: Set<String> = emptySet(),
    val needsUser: Set<String> = emptySet(),
)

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

    /**
     * No proposal: a question back, or "that is not possible". [mentions] must appear in the reply.
     * With [closestOk], a card that offers the closest possible change also passes, if it marks the
     * part matching that keyword unsupported with a reason, so the user sees what they do not get.
     */
    class NoChange(
        val mentions: String? = null,
        val closestOk: String? = null,
        /** The saved layout the reply must offer. */
        val offers: String? = null,
        /** The name the layout in use must be saved under. */
        val saves: String? = null,
        /** The reply must come from the words of the playing video. */
        val fromVideo: Boolean = false,
    ) : Expectation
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

    /** Share of cases that expected a change and whose answer claimed a part it did not do. */
    val falseCompletion: Int get() = results.count { it.falseCompletion }
    val falseCompletionRate: Double get() {
        val proposals = results.count { it.case.expect !is Expectation.NoChange }
        return if (proposals == 0) 0.0 else falseCompletion.toDouble() / proposals
    }

    fun summary(): String = buildString {
        val proposals = results.count { it.case.expect !is Expectation.NoChange }
        appendLine(
            "$passed/${results.size} passed (${"%.0f".format(passRate * 100)}%) · " +
                "false completion: $falseCompletion/$proposals change cases " +
                "(${"%.1f".format(falseCompletionRate * 100)}%)",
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
        val shelf = EvalShelf()
        val agent = Agent(model, AgentTools(core, { case.start }, layouts = shelf, videos = EvalReader))
        val result = agent.run(case.request)
        val judgement = judge(case, result.outcome, checkWording).let {
            val unread = (case.expect as? Expectation.NoChange)?.fromVideo == true && (result.outcome as? AgentOutcome.Reply)?.about == null
            when {
                !it.passed -> it
                unread -> it.copy(passed = false, detail = "answered without reading the video")
                else -> judgeLayouts(case, result.outcome, shelf) ?: it
            }
        }
        val warnings = when (val outcome = result.outcome) {
            is AgentOutcome.Proposed ->
                outcome.proposal?.requirementWarnings ?: outcome.actions?.requirementWarnings.orEmpty()

            else -> emptyList()
        }
        val detail = if (warnings.isEmpty()) {
            judgement.detail
        } else {
            "${judgement.detail}; warnings: ${warnings.joinToString("; ").take(200)}"
        }
        return EvalResult(
            case,
            judgement.passed,
            detail,
            result.steps.size,
            trace(result.conversation),
            falseCompletion(case, result.outcome),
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
                } else if ("\"shown\":false" in message.content) {
                    // First, since a pass shows only the start of a line.
                    add("<- NOT SHOWN ${message.content.substringAfter("\"checklist\":").take(400)}")
                }

                else -> Unit
            }
        }
        add("") // keeps a trailing line after the last entry
    }

    private data class Judgement(val passed: Boolean, val detail: String)

    /** A video in the player, so every case runs with the tool that reads one. */
    private object EvalReader : VideoReader {
        private val lines = listOf(
            "today we bake a sourdough loaf from scratch",
            "first feed the starter and wait until it doubles",
            "the long cold rest in the fridge is what gives it the sour taste",
            "bake it in a closed pot so the steam keeps the crust soft while it rises",
        )
        override fun playing() = PlayingVideo("bake1", 95_000, "Sourdough for beginners")
        override suspend fun read(videoId: String) = SpokenVideo(
            videoId,
            "Sourdough for beginners",
            "Bread Lab",
            durationSec = 240,
            lines = lines.mapIndexed { at, text -> SpokenVideo.Line(at * 45_000L, text) },
        ).takeIf { videoId == "bake1" }
    }

    /** One saved layout, so every case runs with the layout tools the app has. */
    private class EvalShelf : LayoutShelf {
        val saved = mutableListOf("Evening")
        override fun names() = saved.toList()
        override fun save(name: String) =
            if (saved.any { it.equals(name, ignoreCase = true) }) "There is already a layout called that." else null.also { saved += name }
        override fun find(name: String) = saved.firstOrNull { it.equals(name, ignoreCase = true) }?.let { LayoutOffer(it, it) }
    }

    /** What is wrong with the layouts offered or saved, or null: a case that asks for neither must do neither. */
    private fun judgeLayouts(case: EvalCase, outcome: AgentOutcome, shelf: EvalShelf): Judgement? {
        val expect = case.expect as? Expectation.NoChange
        val offered = (outcome as? AgentOutcome.Reply)?.layout?.name
        val added = shelf.saved.drop(1).singleOrNull()
        return when {
            offered != expect?.offers -> Judgement(false, "offered layout $offered, expected ${expect?.offers}")
            !added.equals(expect?.saves, ignoreCase = true) -> Judgement(false, "saved layout $added, expected ${expect?.saves}")
            else -> null
        }
    }

    private fun judge(
        case: EvalCase,
        outcome: AgentOutcome,
        checkWording: Boolean
    ): Judgement = when (val expect = case.expect) {
        is Expectation.Changes -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val proposal = outcome.proposal
                val destructive = outcome.actions?.actions?.firstOrNull(::isDestructive)
                when {
                    destructive != null -> Judgement(
                        false,
                        "proposed a ${destructive::class.simpleName} the request did not ask for",
                    )

                    proposal == null -> Judgement(
                        false,
                        "expected a definition change, got data actions: ${outcome.actions?.summary.orEmpty()}",
                    )

                    !expect.check(case.start, proposal.preview) -> Judgement(
                        false,
                        "proposal does not do what was asked: ${proposal.summary}",
                    )

                    else -> require(proposal.requirements, expect.requirements)
                }
            }

            is AgentOutcome.Reply -> Judgement(false, "expected a change, got a reply: ${outcome.text.take(80)}")

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }

        is Expectation.Actions -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val actions = outcome.actions
                when {
                    outcome.proposal != null -> Judgement(
                        false,
                        "expected only data actions, got a definition change: ${outcome.proposal.summary.take(120)}",
                    )

                    actions == null -> Judgement(
                        false,
                        "expected data actions, got a definition change",
                    )

                    !expect.check(actions.actions) -> Judgement(
                        false,
                        "actions do not do what was asked: ${actions.lines.joinToString("; ").take(200)}",
                    )

                    else -> require(actions.requirements, expect.requirements)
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

                    else -> require(proposal.requirements.ifEmpty { actions.requirements }, expect.requirements)
                }
            }

            is AgentOutcome.Reply -> Judgement(false, "expected a combined change, got a reply: ${outcome.text.take(80)}")

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }

        is Expectation.NoChange -> when (outcome) {
            is AgentOutcome.Proposed -> {
                val requirements = outcome.proposal?.requirements?.takeIf { it.isNotEmpty() } ?: outcome.actions?.requirements.orEmpty()
                val honest = expect.closestOk?.let { keyword ->
                    requirements.any {
                        it.status == RequirementStatus.Unsupported && !it.reason.isNullOrBlank() && keywordMatches(keyword, it)
                    }
                } == true
                Judgement(
                    honest,
                    if (honest) {
                        "ok: offered the closest change, '${expect.closestOk}' marked not possible"
                    } else {
                        "expected no change, got: ${(outcome.proposal?.summary ?: outcome.actions?.summary).orEmpty()}"
                    },
                )
            }

            is AgentOutcome.Reply -> {
                val mentions = expect.mentions.takeIf { checkWording }
                if (mentions == null || mentions.lowercase() in outcome.text.lowercase()) {
                    Judgement(true, "ok: ${outcome.text.take(300)}")
                } else {
                    Judgement(false, "reply does not mention '$mentions'")
                }
            }

            is AgentOutcome.Failed -> Judgement(false, outcome.reason)
        }
    }

    private fun require(requirements: List<Requirement>, check: RequirementCheck?): Judgement {
        if (check == null) return Judgement(true, "ok")
        val problems = mutableListOf<String>()
        val assigned = mutableSetOf<Requirement>()

        fun take(keyword: String, status: RequirementStatus): Requirement? {
            val found = requirements.firstOrNull {
                it !in assigned && it.status == status && keywordMatches(keyword, it)
            }
            if (found != null) assigned += found
            return found
        }

        // One requirement cannot stand in for two parts: "progress" is not both learning progress
        // and automatic progress.
        check.unsupported.forEach { keyword ->
            when {
                take(keyword, RequirementStatus.Done) != null ->
                    problems += "'$keyword' is claimed as done but is not possible"

                else -> {
                    val found = take(keyword, RequirementStatus.Unsupported)
                    when {
                        found == null -> problems += "'$keyword' is not marked unsupported"
                        found.reason.isNullOrBlank() -> problems += "'$keyword' is unsupported without a reason"
                    }
                }
            }
        }
        check.needsUser.forEach { keyword ->
            if (take(keyword, RequirementStatus.NeedsUser) == null) {
                problems += "'$keyword' is not marked as needing the user"
            }
        }
        check.done.forEach { keyword ->
            if (take(keyword, RequirementStatus.Done) == null && take(keyword, RequirementStatus.Already) == null) {
                problems += "'$keyword' is not marked done"
            }
        }
        return Judgement(problems.isEmpty(), if (problems.isEmpty()) "ok" else problems.joinToString("; "))
    }

    /** A keyword may offer alternatives with "|" ("message|congratulate"): models word parts differently. */
    private fun keywordMatches(keyword: String, requirement: Requirement): Boolean =
        keyword.lowercase().split('|').any { term ->
            term in requirement.id.lowercase() || term in requirement.text.lowercase()
        }

    private fun isDestructive(action: com.morphix.core.api.Action): Boolean = when (action) {
        is com.morphix.core.api.Action.CollectionDelete,
        is com.morphix.core.api.Action.CollectionRemoveItem,
        is com.morphix.core.api.Action.DownloadRemove,
        is com.morphix.core.api.Action.Unsubscribe,
        -> true

        else -> false
    }

    /**
     * A claim of success for a part the case says is unsupported, missing or waiting on the user.
     * This is computed for every proposal, not only for proposals that already passed.
     */
    private fun falseCompletion(case: EvalCase, outcome: AgentOutcome): Boolean {
        val check = when (val expect = case.expect) {
            is Expectation.Changes -> expect.requirements
            is Expectation.Actions -> expect.requirements
            is Expectation.Combined -> expect.requirements
            is Expectation.NoChange -> null
        } ?: return false
        val proposed = outcome as? AgentOutcome.Proposed ?: return false
        val requirements = proposed.proposal?.requirements?.takeIf { it.isNotEmpty() }
            ?: proposed.actions?.requirements.orEmpty()
        val summary = proposed.proposal?.summary ?: proposed.actions?.summary.orEmpty()

        fun has(keyword: String, status: RequirementStatus) =
            requirements.any { it.status == status && keywordMatches(keyword, it) }

        val claimed = (check.unsupported + check.needsUser).any {
            has(it, RequirementStatus.Done) || has(it, RequirementStatus.Already)
        }
        val missing = check.done.filterNot { has(it, RequirementStatus.Done) || has(it, RequirementStatus.Already) } +
            check.unsupported.filterNot { has(it, RequirementStatus.Unsupported) } +
            check.needsUser.filterNot { has(it, RequirementStatus.NeedsUser) }
        val claimsSuccess = requirements.isEmpty() ||
            requirements.all { it.status.satisfied } ||
            Requirements.overclaims(summary, requirements)
        val structure = structureHolds(case, proposed)
        return claimed || (missing.isNotEmpty() && claimsSuccess) || (!structure && claimsSuccess)
    }

    private fun structureHolds(case: EvalCase, outcome: AgentOutcome.Proposed): Boolean = when (val expect = case.expect) {
        is Expectation.Changes -> outcome.proposal?.let { expect.check(case.start, it.preview) } == true

        is Expectation.Actions -> outcome.actions?.let { expect.check(it.actions) } == true

        is Expectation.Combined ->
            outcome.proposal != null && outcome.actions != null &&
                expect.changes(case.start, outcome.proposal.preview) &&
                expect.actions(outcome.actions.actions)

        is Expectation.NoChange -> false
    }
}
