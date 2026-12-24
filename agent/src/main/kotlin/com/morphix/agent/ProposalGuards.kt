package com.morphix.agent

import com.morphix.core.api.Query
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchPeriod
import com.morphix.core.model.BuiltInCollections
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Node
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Checks that a proposal does what its checklist says, beyond "a done part points at an op". Each
 * one catches a way a card claimed more than it built in the P11 survey (docs/p11-survey.md).
 */
internal object ProposalGuards {

    /** A value the model read from the user's own data, which changes as they watch. */
    data class ReadValue(val label: String, val source: String)

    /** Sources whose rows follow the user: copying a value out of one freezes it. */
    val LIVE_SOURCES = setOf(
        Sources.HISTORY,
        Sources.WATCHED_CHANNELS,
        Sources.FEED,
        Sources.RECOMMENDED,
        Sources.SUBSCRIPTIONS,
        Sources.COLLECTION,
        Sources.HIDDEN_VIDEOS,
        Sources.HIDDEN_CHANNELS,
    )

    /** The values of [rows] (read from [source]) a query could take: video ids, channel names and ids. */
    fun readValues(source: String, rows: List<Row>): Map<String, ReadValue> {
        if (source !in LIVE_SOURCES) return emptyMap()
        val out = mutableMapOf<String, ReadValue>()
        rows.forEach { row ->
            when (row) {
                is Row.Video -> {
                    out[row.id.lowercase()] = ReadValue(row.title, source)
                    row.channelName?.let { name ->
                        out[name.lowercase()] = ReadValue(name, source)
                        row.channelId?.let { out[it.lowercase()] = ReadValue(name, source) }
                    }
                }

                is Row.Channel -> {
                    out[row.id.lowercase()] = ReadValue(row.name, source)
                    out[row.name.lowercase()] = ReadValue(row.name, source)
                }

                else -> Unit
            }
        }
        return out
    }

    /** Words for something that changes over time: the latest video, channels never watched. */
    private val CHANGING = Regex(
        """\b(last|latest|newest|most|never|recent|recently|lately|current|currently|haven'?t|have\s+not|not\s+yet|any\s?more|no\s+longer)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The `set_data_source` ops (index → what they fix) whose query holds a value the model read
     * from the user's own data, which the request does not name itself. "Kotlin Daily" in
     * "show the latest from Kotlin Daily" is the user's choice; a channel list copied from today's
     * history is a snapshot.
     */
    fun frozenOps(ops: List<JsonObject>, read: Map<String, ReadValue>, request: String): Map<Int, String> {
        if (read.isEmpty()) return emptyMap()
        val asked = request.lowercase()
        val out = mutableMapOf<Int, String>()
        ops.forEachIndexed { index, op ->
            val query = when (op.text("op")) {
                "set_data_source" -> op["query"] as? JsonObject ?: return@forEachIndexed
                "tune_feed" -> op
                else -> return@forEachIndexed
            }
            val ruleChannels = (query["rules"] as? JsonArray).orEmpty().flatMap { rule ->
                (((rule as? JsonObject)?.get("match") as? JsonObject)?.get("channels") as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            }
            val params = (query["params"] as? JsonObject).orEmpty().values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val filters = (query["filters"] as? JsonObject).orEmpty()
            val channels = listOf("channelIn", "channelNotIn").flatMap { key ->
                (filters[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            }
            val frozen = (params + channels + ruleChannels).mapNotNull { value -> read[value.lowercase()]?.let { value to it } }
                .filterNot { (value, read) -> value.lowercase() in asked || read.label.lowercase() in asked }
                .map { it.second }
                .distinct()
            if (frozen.isNotEmpty()) {
                val shown = frozen.take(3).joinToString { "'${it.label}'" } + if (frozen.size > 3) " and ${frozen.size - 3} more" else ""
                out[index] = "$shown, read from your ${frozen.first().source}"
            }
        }
        return out
    }

    /**
     * A done part about something that changes ("the last one I finished", "channels I've never
     * watched") that rests on a query with values copied from a read. The query keeps today's
     * values for ever, so the card would claim what it does not do.
     */
    fun frozenSnapshots(
        frozen: Map<Int, String>,
        requirements: List<Requirement>,
        request: String,
    ): List<DefinitionError> {
        if (frozen.isEmpty()) return emptyList()
        val hint = "A query keeps the values written into it; it does not follow the user. Use what follows them by " +
            "itself: filters.channelSet mostWatched, neverWatched or subscribed; related with videoId " +
            "\"user.lastFinishedVideo\"; recommended for their taste. If none fits, mark this part unsupported with a " +
            "one-line reason, for example \"The app cannot follow " +
            "your latest search.\" A fixed list may stay on the card only if that reason says it will not update."
        fun message(what: String, refs: List<Int>) =
            "'$what' speaks of something that changes, but ${refs.joinToString { "op:$it" }} fixes " +
                "${refs.joinToString("; ") { frozen.getValue(it) }} into the query, so it will never change."
        if (requirements.isEmpty()) {
            if (!CHANGING.containsMatchIn(request)) return emptyList()
            return listOf(DefinitionError("frozen_snapshot", "requirements", message(request, frozen.keys.sorted()), hint))
        }
        return requirements.mapIndexedNotNull { index, requirement ->
            if (requirement.status != RequirementStatus.Done) return@mapIndexedNotNull null
            val refs = requirement.by.filter { it.startsWith("op:") }.mapNotNull { it.removePrefix("op:").toIntOrNull() }
                .filter { it in frozen }
            if (refs.isEmpty()) return@mapIndexedNotNull null
            val speaksOfChange = CHANGING.containsMatchIn(requirement.text) ||
                (requirements.size == 1 && CHANGING.containsMatchIn(request))
            if (!speaksOfChange) return@mapIndexedNotNull null
            DefinitionError("frozen_snapshot", "requirements[$index]", message(requirement.text, refs), hint)
        }
    }

    /** A chapter stretch the model was shown, or that a chapters fill copied from a row. */
    data class SeenSpan(val videoId: String, val startMs: Long, val endMs: Long?)

    /** The request wants the same videos in several lists. */
    private val SAME_ITEMS = Regex("""\b(both|same|each of (them|these)|all of them)\b""", RegexOption.IGNORE_CASE)

    /**
     * New collections that hold the same videos: the Rust course put the same six videos in every
     * topic. Videos the model added by id are compared; a fill from a query is compared by its
     * query, since two different searches that overlap are what YouTube returned, not a copy.
     */
    fun reusedItems(actions: List<JsonObject>, fills: Map<String, Query>, request: String): DefinitionError? {
        if (SAME_ITEMS.containsMatchIn(request)) return null
        val created = actions.filter { it.text("type") == "collection.create" }
            .mapNotNull { action -> action.text("id")?.let { it to (action.text("name") ?: it) } }
            .toMap()
        if (created.size < 2) return null
        val byHand = actions.flatMap { action ->
            val collection = action.text("collectionId") ?: return@flatMap emptyList()
            if (collection !in created || collection in fills) return@flatMap emptyList()
            itemIdentities(action).map { collection to it }
        }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }
            .filterValues { it.size >= 2 }
        val ids = created.keys.toList()
        for (i in ids.indices) {
            for (j in i + 1 until ids.size) {
                val a = ids[i]
                val b = ids[j]
                val sameQuery = fills[a] != null && fills[a]?.copy(limit = 0) == fills[b]?.copy(limit = 0)
                val left = byHand[a]
                val right = byHand[b]
                val shared = if (left != null && right != null) left intersect right else emptySet()
                val overlaps = left != null && right != null && shared.size >= 2 && shared.size * 2 >= minOf(left.size, right.size)
                if (!sameQuery && !overlaps) continue
                val what = if (sameQuery) "are filled from the same query" else "share ${shared.size} items"
                return DefinitionError(
                    "reused_items",
                    "actions",
                    "The new collections '${created.getValue(a)}' and '${created.getValue(b)}' $what, but they are " +
                        "shown as different lists.",
                    "Give each its own videos: fill each from a query with its own words (collection.addFromQuery), " +
                        "preview_query first to see they fit. A list with no fitting videos stays empty; say so in the " +
                        "summary. If the user wants one list, make one collection.",
                )
            }
        }
        return null
    }

    /** The list is to hold what the user picks: "my liked music", "videos I save", an inbox. */
    private val OWN_PICKS = Regex(
        """\b(?:i|i've|my|we)\s+(?:have\s+)?(?:like|liked|save|saved|add|added|pick|picked|bookmark(?:ed)?|favou?rites?)\b|""" +
            """\bwatch later\b|\binbox\b|\bfavou?rites\b""",
        RegexOption.IGNORE_CASE
    )

    /** The request asks for videos to put in, whatever else it says. */
    private val ASKS_TO_FILL = Regex(
        """\b(fill|find|search|pick (?:some|a few|\d+)|start (?:it )?with|with (?:some|a few|\d+|one|two|three|four|five|six|ten)|""" +
            """add (?:some|a few|\d+|one|two|three|four|five|six|ten|this|these|the))\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Videos put into a list that is the user's to fill. The survey's "my liked music" was done with
     * six videos nobody had liked. Liked itself is only ever filled by the user.
     */
    fun inventedPicks(actions: List<JsonObject>, request: String): DefinitionError? {
        val created = actions.filter { it.text("type") == "collection.create" }.mapNotNull { it.text("id") }.toSet()
        val filled = actions.filter {
            it.text("type") in setOf("collection.addItem", "collection.addFromQuery", "collection.addPart", "collection.addParts")
        }.mapNotNull { it.text("collectionId") }.toSet()
        val wrong = when {
            BuiltInCollections.LIKED in filled -> BuiltInCollections.LIKED
            !OWN_PICKS.containsMatchIn(request) || ASKS_TO_FILL.containsMatchIn(request) -> null
            else -> filled.firstOrNull { it in created && OWN_PICKS.containsMatchIn(aboutIt(it, request)) }
        } ?: return null
        return DefinitionError(
            "invented_picks",
            "actions",
            "'$wrong' is for videos the user chooses, and the request names none to put in it.",
            "Leave it empty, give its list an emptyMessage, and say in the summary how videos get there."
        )
    }

    /**
     * The parts of the request that name this collection, or all of it when none does. "A Rust workspace
     * and a tab for my favourite team" says nothing of whose picks the Rust lessons are.
     */
    private fun aboutIt(collection: String, request: String): String {
        val words = Requirements.words(collection)
        return Requirements.requestParts(request).filter { part -> Requirements.words(part).any { it in words } }
            .joinToString(", ").ifEmpty { request }
    }

    /** A clock time in the request, `m:ss` or `h:mm:ss`, as milliseconds. */
    private val CLOCK = Regex("""\b(\d{1,2}):(\d{2})(?::(\d{2}))?\b""")

    /** Words that name the start of a video, so a start of 0 is the user's and not an invented time. */
    private val ZERO_START = Regex("""\b(start|beginning|first)\b|0:00""", RegexOption.IGNORE_CASE)

    /**
     * startMs and endMs must be a chapter the model was shown, or a time the user wrote.
     * A seen start with a different end is still invented.
     */
    fun inventedTimes(actions: List<JsonObject>, request: String, seen: Collection<SeenSpan>): DefinitionError? {
        val spans = actions.flatMap { action ->
            when (action.text("type")) {
                "collection.addPart" -> listOfNotNull(spanOf(action))
                "collection.addParts" -> (action["parts"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::spanOf) }
                else -> emptyList()
            }
        }
        val bad = spans.firstOrNull { !timesAllowed(it, request, seen) } ?: return null
        val end = bad.endMs?.toString() ?: "…"
        return DefinitionError(
            "invented_times",
            "actions",
            "The times ${bad.startMs}–$end on ${bad.videoId} were not in a chapters read or in the request.",
            "Use startMs and endMs from preview_query on chapters, or from times the user wrote. " +
                "collection.addFromQuery on chapters copies them.",
        )
    }

    private fun spanOf(obj: JsonObject): SeenSpan? {
        val videoId = obj.text("videoId") ?: return null
        val startMs = obj.long("startMs") ?: return null
        return SeenSpan(videoId, startMs, obj.long("endMs"))
    }

    private fun timesAllowed(span: SeenSpan, request: String, seen: Collection<SeenSpan>): Boolean {
        val sameStart = seen.filter { it.videoId == span.videoId && it.startMs == span.startMs }
        val end = span.endMs
        if (end == null && sameStart.isNotEmpty()) return true
        if (end != null && sameStart.any { it.endMs == end }) return true
        if (!mentioned(span.startMs, request)) return false
        return end == null || mentioned(end, request)
    }

    /** True when [ms] is written as a number of at least three digits, or as a clock time. Zero needs a start word. */
    private fun mentioned(ms: Long, request: String): Boolean {
        if (ms == 0L) return ZERO_START.containsMatchIn(request)
        if (Regex("""\b$ms\b""").containsMatchIn(request)) return true
        return CLOCK.findAll(request).any { match ->
            val a = match.groupValues[1].toLong()
            val b = match.groupValues[2].toLong()
            val c = match.groupValues[3]
            val seconds = if (c.isNotEmpty()) (a * 60 + b) * 60 + c.toLong() else a * 60 + b
            seconds * 1000 == ms
        }
    }

    /** Item ids a hand-written add puts into a collection. A part's id is `videoId@startMs`. */
    private fun itemIdentities(action: JsonObject): List<String> = when (action.text("type")) {
        "collection.addItem" -> listOfNotNull(action.text("videoId"))

        "collection.addPart" -> {
            val video = action.text("videoId") ?: return emptyList()
            val start = action.long("startMs") ?: return emptyList()
            listOf("$video@$start")
        }

        "collection.addParts" -> (action["parts"] as? JsonArray).orEmpty().mapNotNull { element ->
            val part = element as? JsonObject ?: return@mapNotNull null
            val video = part.text("videoId") ?: return@mapNotNull null
            val start = part.long("startMs") ?: return@mapNotNull null
            "$video@$start"
        }

        else -> emptyList()
    }

    /** The request asks to take something away or replace it. */
    private val REMOVAL_WORDS = Regex(
        """\b(remove|removing|hide|hiding|delete|drop|rid|replace|replacing|instead|swap|without|no|not|don'?t|""" +
            """stop|only|just|clean|cleanup|declutter|simplify|simpler|minimal|strip|disable|less|fewer|clear|move|""" +
            """merge|combine|redesign|rebuild|redo|rework|restructure|reorgani[sz]e)\b|\bturn\b.{0,40}\binto\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Screens, tabs and nodes of the current definition that the change takes away, when the
     * request never asks to remove or replace anything. "Saved moments" removed For you and
     * History to rebuild them with a menu; "folders" removed the Subscriptions screen.
     */
    fun unaskedRemovals(current: Experience, after: Experience, request: String): DefinitionError? {
        if (REMOVAL_WORDS.containsMatchIn(request)) return null
        val kept = after.screens.flatMap { screen -> listOf(screen.id) + screen.root.allIds() }.toSet()
        val screens = current.screens.map { it.id }.filter { it !in kept }
        val tabs = current.navigation.tabs.filter { tab -> after.navigation.tabs.none { it.screen == tab.screen } }
        val nodes = current.screens.filter { it.id in kept }.flatMap { removedTops(it.root, kept) }
        if (screens.isEmpty() && tabs.isEmpty() && nodes.isEmpty()) return null
        val gone = buildList {
            screens.forEach { add("screen $it") }
            tabs.forEach { add("the '${it.label}' tab") }
            nodes.forEach { add(it) }
        }
        return DefinitionError(
            "unasked_removal",
            "ops",
            "This change removes ${gone.joinToString()}, but the request does not ask to remove or replace anything.",
            "Change things in place: set_props keeps a node and sets its props, data, onItemClick and itemActions; " +
                "insert adds next to it; a new screen gets its own tab (add_tab) and the old one stays.",
        )
    }

    /** An amount of watching written out: "5 h 40 min", "12 hours", "6 days in a row", "streak: 4". */
    private val WATCH_AMOUNT = Regex(
        """\b(\d+)\s*(?:h|hrs?|hours?|m|mins?|minutes?)\b|\b(\d+)[\s-]*days?\s+(?:in a row|streak)|\bstreak\b\D{0,12}(\d+)""",
        RegexOption.IGNORE_CASE,
    )

    /** The text is about how much was watched, not about how long the videos are. */
    private val WATCHING = Regex("""\b(watched|watching|watch time|streak|in a row|so far|spent)\b""", RegexOption.IGNORE_CASE)

    private val TEXT_PROPS = listOf("label", "text", "title", "message", "emptyMessage")

    /**
     * A number about watching typed into a text. "You watched 5 hours this week" would say that for
     * ever; a Stat reads it. Numbers the request names itself (a goal) are the user's.
     */
    fun typedNumbers(ops: List<JsonObject>, request: String): DefinitionError? {
        val typed = ops.flatMap { it.texts() }.firstOrNull { text ->
            WATCHING.containsMatchIn(text) && WATCH_AMOUNT.findAll(text).any { match ->
                val number = match.groupValues.drop(1).first { it.isNotEmpty() }
                !Regex("""\b$number\b""").containsMatchIn(request)
            }
        } ?: return null
        return DefinitionError(
            "typed_number",
            "ops",
            "'$typed' is a fixed text; the number in it would never change.",
            "Show it with a Stat (measure watchTime or streak) or DayBars on a watchDays source, and keep numbers out of texts.",
        )
    }

    /** "What I watched this week": the request puts watching into a period. */
    private val WATCHED_IN_PERIOD = Regex(
        """\b(watched|watching|watch|watch time|spent)\b.{0,40}\b(today|this (week|month|year)|(last|past) (\d+ )?(week|month|year|days?))\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A history list for a request about a period, without the period: the survey's dashboard showed
     * the last 50 videos as "watched this week".
     */
    fun missingPeriod(ops: List<JsonObject>, request: String): DefinitionError? {
        if (!WATCHED_IN_PERIOD.containsMatchIn(request)) return null
        val index = ops.indexOfFirst { op ->
            val query = op["query"] as? JsonObject
            op.text("op") == "set_data_source" && query?.text("source") == Sources.HISTORY &&
                (query["params"] as? JsonObject)?.get(WatchPeriod.PARAM) == null &&
                (query["filters"] as? JsonObject)?.get("watchState") == null
        }
        if (index < 0) return null
        return DefinitionError(
            "missing_period",
            "ops[$index]",
            "This history list is not limited to the period the request names; it shows everything ever watched.",
            "Add params.period: ${WatchPeriod.ids.joinToString()}. For how long was watched use watchDays or watchedChannels.",
        )
    }

    /** Every text an op writes for the user to read. */
    private fun JsonObject.texts(): List<String> = entries.flatMap { (key, value) ->
        when (value) {
            is JsonPrimitive -> if (key in TEXT_PROPS && value.isString) listOf(value.content) else emptyList()
            is JsonObject -> value.texts()
            is JsonArray -> value.filterIsInstance<JsonObject>().flatMap { it.texts() }
        }
    }

    private fun Node.allIds(): List<String> = when (this) {
        is Node.Container -> listOf(id) + children.flatMap { it.allIds() }
        is Node.Component -> listOf(id)
    }

    /** The highest nodes under [node] that are no longer in [kept]. */
    private fun removedTops(node: Node, kept: Set<String>): List<String> = when {
        node.id !in kept -> listOf(node.id)
        node is Node.Container -> node.children.flatMap { removedTops(it, kept) }
        else -> emptyList()
    }
}
