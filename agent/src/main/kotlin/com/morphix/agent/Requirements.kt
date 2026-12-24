package com.morphix.agent

import com.morphix.runtime.definition.DefinitionError
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What became of one part of a request. */
@Serializable
enum class RequirementStatus {
    @SerialName("done")
    Done,

    @SerialName("unsupported")
    Unsupported,

    @SerialName("needs_user")
    NeedsUser,

    /** Already true before this change: nothing is built for it, and [Requirement.reason] says where. */
    @SerialName("already")
    Already,
    ;

    /** The user gets what this part asked for, by this change or because it was already so. */
    val satisfied: Boolean get() = this == Done || this == Already
}

/**
 * One part of the user's request and where it is handled: [by] holds references such as `op:0` or
 * `action:2`, so the card can say what each part rests on. The code checks the references, not the
 * wording; [reason] explains an [RequirementStatus.Unsupported] part.
 */
@Serializable
data class Requirement(
    val id: String,
    val text: String,
    val status: RequirementStatus,
    val by: List<String> = emptyList(),
    val reason: String? = null,
)

data class CheckedRequirements(
    val requirements: List<Requirement> = emptyList(),
    val problems: List<DefinitionError> = emptyList(),
    /** Non-blocking: an op or action no requirement claims. */
    val warnings: List<String> = emptyList(),
)

/**
 * Reads the model's `requirements` array and checks it against the ops and actions of the call.
 * The model may leave it out for a one-part request; a request with several parts needs it, which
 * is checked here rather than in the prompt alone.
 */
object Requirements {

    /** A part about topics the user has not covered yet: the app has no topic coverage to show. */
    private val NOT_COVERED = Regex(
        """\b(topics?|subjects?|concepts?)\b.{0,30}\b(not\s+(yet\s+)?(covered|learned|seen)|uncovered|missing|left|gaps?)\b|""" +
            """\b(uncovered|missing|remaining)\s+(topics?|subjects?|concepts?)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** "remove it when watched", "auto-remove": something that happens later, on an event. */
    private val ON_EVENT = Regex(
        """\b(remov|delet|tak(e|es|ing)\b.{0,20}\bout|mark|mov(e|es|ing)\b).{0,60}\b(when|whenever|once|after|every time)\b""" +
            """.{0,30}\b(watch|finish|complet|end|play)|""" +
            """\b(when|whenever|once|after|every time)\b.{0,30}\b(watch|finish|complet|end|play)""" +
            """.{0,60}\b(remov|delet|mark|mov(e|es)\b)|""" +
            """\bauto(matic(ally)?)?[- ]?(remov|delet|mark|mov(e|es)\b)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Parts claimed done that say something will be removed, marked or moved on an event, when the
     * change touches no workflow. Only a workflow does that, so the claim cannot be true: a live run
     * linked "auto-remove when watched" to the op that added the tab.
     */
    fun withoutWorkflow(requirements: List<Requirement>): List<DefinitionError> = requirements.mapIndexedNotNull { index, part ->
        if (part.status != RequirementStatus.Done || !ON_EVENT.containsMatchIn(part.text)) return@mapIndexedNotNull null
        problem(
            index,
            "no_workflow",
            "'${part.text}' is marked done, but this change has no workflow, so nothing would do it.",
            "Add it with upsert_workflow (get_capabilities(events)) in a call with part \"${part.id}\", or mark it " +
                "already (a workflow there does it) or unsupported, with a reason.",
        )
    }

    /** True when the request names several things with "and", a list, a comma list or a line break. */
    fun looksMultiPart(request: String): Boolean {
        if (request.contains('\n') || request.contains(';')) return true
        if (Regex("""\b(and|plus|also)\b""", RegexOption.IGNORE_CASE).containsMatchIn(request)) return true
        if (request.count { it == ',' } >= 2) return true
        return Regex("""(^|\s)(\d+[.)]|[-*•])\s""").containsMatchIn(request)
    }

    /**
     * The request split where it lists things: after a colon, at commas, semicolons, line breaks
     * and "and". Only a hint for the model ("the parts look like: ..."), never a check.
     */
    fun requestParts(request: String): List<String> {
        val body = request.substringAfter(':', request)
        return body.split(Regex("""[,;\n]|\band\b|\bplus\b""", RegexOption.IGNORE_CASE))
            .map { it.trim().trim('.', '-', '*', '•').trim() }
            .filter { it.length >= 3 }
    }

    /** A rough lower bound on how many parts a request names, used to reject a one-line checklist. */
    fun partCount(request: String): Int =
        // ", and" is one separator.
        Regex("""[,;]?\s*\b(and|plus|also)\b|[,;]""", RegexOption.IGNORE_CASE).findAll(request).count() + 1

    /** A summary that claims the whole request when a part is not done. */
    fun overclaims(summary: String, requirements: List<Requirement>): Boolean {
        if (requirements.all { it.status.satisfied }) return false
        val whole = Regex(
            """\b(everything|all of it|all done|all set|completely|ready|complete)\b""",
            RegexOption.IGNORE_CASE,
        )
        val fullyDone = Regex("""\bfully\s+(done|complete|completed|finished|set up|built)\b""", RegexOption.IGNORE_CASE)
        val startsDone = Regex("""^\s*(done|finished|ready)\b""", RegexOption.IGNORE_CASE)
        val builtWhole = Regex("""\b(built|created)\s+(the|your)\s+(whole|entire|complete)\b""", RegexOption.IGNORE_CASE)
        return whole.containsMatchIn(summary) || fullyDone.containsMatchIn(summary) ||
            startsDone.containsMatchIn(summary) || builtWhole.containsMatchIn(summary)
    }

    fun parse(
        raw: JsonElement?,
        request: String,
        opCount: Int,
        actionCount: Int,
        multiPart: Boolean,
        /** Refs per part id, from the `part` of each propose_changes call; used when `by` is empty. */
        tagged: Map<String, List<String>> = emptyMap(),
        /** What each op and action says, by its ref; a part with no refs is linked to those that carry its words. */
        contents: Map<String, String> = emptyMap(),
    ): CheckedRequirements {
        val list = when (raw) {
            is JsonArray -> raw
            is JsonPrimitive -> runCatching { Json.parseToJsonElement(raw.content) as? JsonArray }.getOrNull()
            null -> null
            else -> null
        }
        if (list == null || list.isEmpty()) {
            return if (multiPart) {
                CheckedRequirements(
                    problems = listOf(
                        DefinitionError(
                            "missing_requirements",
                            "requirements",
                            "This request has more than one part, so requirements must list them." +
                                requestParts(request).takeIf {
                                    it.size > 1
                                }?.let { " Its parts look like: ${it.joinToString(" | ")}." }.orEmpty(),
                            "Add one entry per part: {\"id\":\"progress\",\"text\":\"Show learning progress\"," +
                                "\"status\":\"done\"}, linked by the part of the call that built it (or by refs such " +
                                "as [\"op:0\"]). Use status unsupported with a one-line reason for a part the app cannot do.",
                        ),
                    ),
                )
            } else {
                CheckedRequirements()
            }
        }

        // A checklist with one entry for a request that names four things is a subset card. Require
        // at least a few entries (capped, because the separator count is only a hint).
        val minimum = if (multiPart) minOf(3, partCount(request)) else 0
        if (list.size < minimum) {
            return CheckedRequirements(
                problems = listOf(
                    DefinitionError(
                        "incomplete_requirements",
                        "requirements",
                        "This request names about $minimum parts, but only ${list.size} requirement(s) are listed." +
                            requestParts(request).takeIf {
                                it.size > 1
                            }?.let { " Its parts look like: ${it.joinToString(" | ")}." }.orEmpty(),
                        "Add one entry per part, done or unsupported with a reason. A card that does only " +
                            "some of the request is not a valid answer.",
                    ),
                ),
            )
        }

        val problems = mutableListOf<DefinitionError>()
        val requirements = mutableListOf<Requirement>()
        val ids = mutableSetOf<String>()
        list.forEachIndexed { index, element ->
            val json = element as? JsonObject
            if (json == null) {
                problems += problem(index, "invalid_requirement", "Each requirement must be an object.", "Use {id, text, status, by}.")
                return@forEachIndexed
            }
            val id = json.text("id")?.trim().orEmpty()
            val text = json.text("text")?.trim().orEmpty()
            val status = status(json.text("status"))
            if (id.isEmpty()) {
                problems += problem(index, "invalid_requirement", "id must not be blank.", "Give each requirement a short id.")
            } else if (!ids.add(id)) {
                problems += problem(index, "duplicate_requirement", "Two requirements have the id '$id'.", "Use a different id.")
            }
            if (text.isEmpty()) {
                problems += problem(index, "invalid_requirement", "text must not be blank.", "Describe the part in the user's words.")
            }
            if (status == null) {
                problems += problem(
                    index,
                    "invalid_requirement",
                    "status must be done, already, unsupported or needs_user.",
                    "Use done for a part this change does, already for one that is already so (no refs, " +
                        "a reason that says where), unsupported for one the app cannot do, needs_user for one " +
                        "that needs an answer.",
                )
                return@forEachIndexed
            }

            val refs = refs(json["by"], if (opCount == 0) "action" else "op").ifEmpty { tagged[id].orEmpty() }
                .ifEmpty { if (status == RequirementStatus.Done) carrying(text, contents) else emptyList() }
            val normalized = mutableListOf<String>()
            if (status == RequirementStatus.Done) {
                if (refs.isEmpty()) {
                    problems += problem(
                        index,
                        "unlinked_requirement",
                        "'$text' is done but nothing is linked to it.",
                        "Give \"$id\" as the part of the call that built it, or list its refs in by, for example " +
                            "[\"op:0\",\"action:1\"] (the kept parts show their refs).",
                    )
                }
                refs.forEach { ref ->
                    val valid = when {
                        ref.startsWith("op:") -> ref.removePrefix("op:").toIntOrNull() in 0 until opCount
                        ref.startsWith("action:") -> ref.removePrefix("action:").toIntOrNull() in 0 until actionCount
                        else -> false
                    }
                    if (valid) {
                        normalized += ref
                    } else {
                        problems += problem(
                            index,
                            "unknown_requirement_target",
                            "'$ref' does not name an op or action in this call.",
                            "There are $opCount op(s) numbered op:0…op:${(opCount - 1).coerceAtLeast(0)} " +
                                "and $actionCount action(s) numbered action:0…action:${(actionCount - 1).coerceAtLeast(0)}.",
                        )
                    }
                }
            }
            // A ref on an unsupported or needs_user part is not a claim on that op or action.

            val reason = json.text("reason")?.trim()?.takeIf { it.isNotEmpty() }
            if (status == RequirementStatus.Done && NOT_COVERED.containsMatchIn(text)) {
                problems += problem(
                    index,
                    "no_topic_coverage",
                    "'$text' cannot be done: the app does not know which topics a video or course covers.",
                    "Mark it unsupported with a one-line reason. A list of unwatched videos may stay as the " +
                        "closest offer; say so in the reason, not as this part done.",
                )
            }
            if (status == RequirementStatus.Already && reason == null) {
                problems += problem(
                    index,
                    "missing_reason",
                    "'$text' is already so, but no reason says where.",
                    "Add a one-line reason, for example \"The collection cards are already compact.\".",
                )
            }
            if (status == RequirementStatus.Unsupported && reason == null) {
                problems += problem(
                    index,
                    "missing_reason",
                    "'$text' is unsupported but no reason is given.",
                    "Add a one-line reason the user will read, for example \"There is no source for that yet.\".",
                )
            }
            requirements += Requirement(id, text, status, normalized, reason)
        }

        // Unclaimed ops and actions are a warning, not a rejection: the change may still be right.
        val claimed = requirements.flatMap { it.by }.toSet()
        val warnings = buildList {
            (0 until opCount).forEach { i ->
                if ("op:$i" !in claimed) add("op $i is not claimed by any requirement.")
            }
            (0 until actionCount).forEach { i ->
                if ("action:$i" !in claimed) add("action $i is not claimed by any requirement.")
            }
        }
        return CheckedRequirements(requirements, problems, warnings)
    }

    /**
     * The ops and actions that carry a word of [text]: "mark it completed" is in a workflow that runs
     * history.markCompleted. One automation often answers several parts, while its call had one part id,
     * and asking for the link cost a model call or two. A part nothing carries is still asked about.
     */
    private fun carrying(text: String, contents: Map<String, String>): List<String> {
        val wanted = words(text)
        return contents.filterValues { content -> words(content).any { it in wanted } }.keys.toList()
    }

    /** The telling words of [text], camelCase taken apart and endings left off. */
    internal fun words(text: String): Set<String> = text.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 4 && it !in COMMON }
        .map { it.removeSuffix("ing").removeSuffix("ed").removeSuffix("s").removeSuffix("e") }.toSet()

    /** Words of nearly every request and of the ops' own fields: sharing one says nothing. */
    private val COMMON = setOf(
        "video", "videos", "with", "that", "this", "them", "they", "when", "whenever", "from", "into", "have", "make", "show", "shows",
        "want", "add", "list", "lists", "screen", "screens", "collection", "collections", "title", "text", "name", "type", "node",
        "children", "component", "container", "section", "sections", "props", "data", "source", "query", "params", "limit", "filters",
        "field", "value", "items", "layout", "column", "event", "action", "actions", "conditions", "condition", "trigger", "args",
        "workflow", "upsert", "insert", "parent", "index", "true", "false", "each", "every", "some", "only", "also", "then", "there",
        "create", "change", "update", "remove", "morphix", "youtube", "part",
    )

    /** `by` accepts an array of refs, one ref, or bare numbers (op for a patch, action otherwise). */
    private fun refs(value: JsonElement?, defaultKind: String): List<String> = when (value) {
        is JsonArray -> value.mapNotNull { ref(it, defaultKind) }
        null -> emptyList()
        else -> listOfNotNull(ref(value, defaultKind))
    }

    private fun ref(value: JsonElement, defaultKind: String): String? {
        val text = (value as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
        Regex("""(op|ops|action|actions)\s*[:\[]?\s*(\d+)\]?\s*""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            val kind = it.groupValues[1].lowercase().removeSuffix("s")
            return "$kind:${it.groupValues[2]}"
        }
        Regex("""(\d+)""").matchEntire(text)?.let { return "$defaultKind:${it.groupValues[1]}" }
        return text
    }

    private fun status(value: String?): RequirementStatus? = when (value?.trim()?.lowercase()?.replace(' ', '_')) {
        "done", "completed" -> RequirementStatus.Done
        "unsupported", "impossible", "not_supported" -> RequirementStatus.Unsupported
        "needs_user", "needs_input", "question" -> RequirementStatus.NeedsUser
        "already", "already_done", "no_change", "unchanged" -> RequirementStatus.Already
        else -> null
    }

    private fun problem(index: Int, code: String, message: String, hint: String) =
        DefinitionError(code, "requirements[$index]", message, hint)
}
