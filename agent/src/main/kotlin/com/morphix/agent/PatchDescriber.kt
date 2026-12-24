package com.morphix.agent

import com.morphix.core.api.ChannelSet
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.FeedRule
import com.morphix.core.api.Hold
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleMatch
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.ModeText
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowCondition
import com.morphix.runtime.definition.allNodes
import com.morphix.runtime.definition.findNode
import com.morphix.runtime.definition.walk
import java.time.LocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Plain-language lines for a change card. Written from the patch itself, not from the model's
 * summary, so the user always sees what will really change.
 */
object PatchDescriber {

    /** [base] is the layout the patch changes; with it, things are called by the names the user sees. */
    fun describe(patch: Patch, now: LocalDateTime = LocalDateTime.now(), base: Experience? = null): List<String> {
        // Lists come and go with the screen or section that shows them; a line each would bury what the user asked for.
        val adds = patch.ops.any { it is PatchOp.AddScreen || it is PatchOp.Insert }
        val removes = patch.ops.any { it is PatchOp.RemoveScreen || it is PatchOp.Remove }
        return patch.ops
            .filterNot { (adds && it is PatchOp.SetDataSource) || (removes && it is PatchOp.RemoveDataSource) }
            .map { describe(it, now, base) }.distinct()
    }

    fun describe(op: PatchOp, now: LocalDateTime = LocalDateTime.now(), base: Experience? = null): String = when (op) {
        is PatchOp.SetProps -> "Change ${place(op.id, base)}: ${pairs(op.props)}"

        is PatchOp.Insert -> "Add ${nodeName(op.node)} to ${place(op.parentId, base)}"

        is PatchOp.Move -> "Move ${place(op.id, base)}" +
            (if (base?.findNode(op.id)?.first == base?.findNode(op.parentId)?.first) "" else " to ${place(op.parentId, base)}") +
            (op.index?.let { ", position ${it + 1}" } ?: "")

        is PatchOp.Remove -> "Remove ${place(op.id, base)}"

        is PatchOp.AddScreen -> "Add the screen \"${op.screen.title}\""

        is PatchOp.RemoveScreen -> "Remove the screen ${base?.screen(op.id)?.let { "\"${it.title}\"" } ?: op.id}"

        is PatchOp.SetScreenParams ->
            "Screen ${op.screen} params: " + op.params.joinToString { it.name + if (it.default != null) " (default)" else "" }

        is PatchOp.SetDataSource ->
            "Change what ${shownBy(op.name, base)} shows (from ${PlainWords.apart(op.query.source)}" +
                (if (op.query.hold == Hold.Day) ", the same ${op.query.limit} until 4 in the morning)" else ")")

        is PatchOp.TuneFeed ->
            "Feed ${op.name}: " +
                (op.rules.map(::rule) + op.remove.map { "drop the rule $it" }).joinToString("; ").ifEmpty { "no change" }

        is PatchOp.RemoveDataSource -> "Remove the list ${shownBy(op.name, base)}"

        is PatchOp.SetTheme -> "Theme: ${pairs(op.theme)}"

        is PatchOp.SetNavigation -> navigation(op.navigation)

        is PatchOp.SetContentRules -> contentRules(op.rules)

        is PatchOp.SetVideoScreen -> videoScreen(op.videoScreen)

        is PatchOp.UpsertCollectionType -> "Add or update the collection type \"${op.collectionType.name}\""

        is PatchOp.RemoveCollectionType -> "Remove the collection type ${op.id} (collections are kept)"

        is PatchOp.UpsertWorkflow -> workflow(op.workflow)

        is PatchOp.SetMode -> {
            val state = if (op.mode.enabled) "" else " (off)"
            "Mode \"${op.mode.name}\"$state, ${ModeText.moment(op.mode.moment)}" +
                (ModeText.next(op.mode.moment, now)?.let { " ($it)" } ?: "") + ": ${ModeText.changes(op.mode)}"
        }

        is PatchOp.RemoveMode -> "Remove the mode ${op.id}"

        is PatchOp.RemoveWorkflow ->
            "Remove the automation ${base?.workflows?.firstOrNull { it.id == op.id }?.let { "\"${it.name}\"" } ?: op.id}"
    }

    /** What a match asks for, one piece per field given. */
    private fun match(match: RuleMatch): List<String> = listOfNotNull(
        match.about.takeIf { it.isNotEmpty() }?.joinToString(),
        match.channels.takeIf { it.isNotEmpty() }?.joinToString(prefix = "from "),
        when (match.channelSet) {
            ChannelSet.MostWatched -> "from the channels you watch most"
            ChannelSet.NeverWatched -> "from channels you never watched"
            ChannelSet.Subscribed -> "from your subscriptions"
            null -> null
        },
        match.durationMinSec?.let { "at least ${it / 60} min" },
        match.durationMaxSec?.let { "at most ${it / 60} min" },
        match.uploadedWithinDays?.let { "from the last $it days" }
    )

    /** "less of news, politics (at most 1 in 10)" */
    private fun rule(rule: FeedRule): String {
        val what = match(rule.match).joinToString(" ").ifEmpty { rule.id }
        val from = rule.from?.let { " (also from ${(listOf(it.source) + it.params.values).joinToString(" ")})" }.orEmpty()
        return when {
            rule.every != null -> "one in ${rule.every} videos: $what$from"
            rule.amount == RuleAmount.Less -> "less of $what (at most 1 in 10)"
            else -> "more of $what (at least 4 in 10 when there are enough)$from"
        }
    }

    /** Workflow changes always spell out trigger, conditions and actions. */
    private fun workflow(workflow: Workflow): String {
        val conditions = workflow.conditions.joinToString(" and ") { condition ->
            when (condition) {
                is WorkflowCondition.InCollectionOfType -> "the video is in a ${condition.type} collection"

                is WorkflowCondition.InCollection -> "the video is in collection ${condition.collectionId}"

                is WorkflowCondition.ChangeIs -> when (condition.change) {
                    CollectionChange.ItemAdded -> "a video was added"
                    CollectionChange.ItemRemoved -> "a video was removed"
                    CollectionChange.ItemMoved -> "a video was moved"
                    CollectionChange.ChannelAdded -> "a channel was added"
                    CollectionChange.ChannelRemoved -> "a channel was removed"
                    else -> "the collection was ${condition.change.name.lowercase()}"
                }

                is WorkflowCondition.CountAtLeast -> "it happened at least ${condition.count} times with this channel in 30 days"

                is WorkflowCondition.FieldEquals -> "${condition.key} is ${condition.value}"

                is WorkflowCondition.WatchStateIs -> "the video is ${condition.state.name.lowercase()}"

                is WorkflowCondition.SettingEnabled -> "the ${condition.key} setting is on"

                WorkflowCondition.NotInAnyCollection -> "the video is in no collection"

                is WorkflowCondition.During -> "it is ${ModeText.moment(condition.moment)}"

                is WorkflowCondition.VideoMatches -> "the video fits: ${match(condition.match).joinToString()}"
            }
        }
        val actions = workflow.actions.joinToString(", then ", transform = ::action)
        val state = if (workflow.enabled) "" else " (switched off)"
        return "Automation \"${workflow.name}\"$state: when ${PlainWords.EVENTS[workflow.trigger.event] ?: workflow.trigger.event}" +
            (if (conditions.isEmpty()) "" else ", if $conditions") + ", $actions"
    }

    /** What the action does with its literal arguments, and what it depends on where that is easy to miss. */
    private fun action(spec: ActionSpec): String {
        val texts = setOf("text", "title")
        val values = spec.args.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.content?.let { if (key in texts) "\"$it\"" else "${PlainWords.apart(key)}: $it" }
        }
        val note = if (spec.action == "player.skipSegments") {
            "only where the SponsorBlock community marked it, and with Skip sponsors on in Settings"
        } else {
            null
        }
        return (PlainWords.ACTIONS[spec.action] ?: spec.action) +
            (values + listOfNotNull(note)).takeIf { it.isNotEmpty() }?.joinToString(prefix = " (", postfix = ")").orEmpty()
    }

    private fun navigation(navigation: JsonObject): String {
        val tabs = (navigation["tabs"] as? JsonArray)?.mapNotNull { tab ->
            ((tab as? JsonObject)?.get("label") as? JsonPrimitive)?.content
        }
        val start = (navigation["startScreen"] as? JsonPrimitive)?.content
        return listOfNotNull(
            tabs?.let { "Tabs become: ${it.joinToString()}" },
            start?.let { "The app opens on $it" }
        ).joinToString(". ").ifEmpty { "Change navigation" }
    }

    private fun contentRules(rules: JsonObject): String = said(rules, "Change content rules") { key, value ->
        val list = (value as? JsonArray)?.map { it.short() }
        when (key) {
            "hideShorts" -> if (value.isTrue()) "Shorts are hidden" else "Shorts are shown"

            "hideAllCapsTitles" -> if (value.isTrue()) "Titles in capitals are hidden" else "Titles in capitals are shown"

            "blockedKeywords" -> if (list.isNullOrEmpty()) "No blocked words" else "Blocked words: ${list.joinToString()}"

            // The rule holds channel ids; the summary has the names.
            "blockedChannels" -> if (list.isNullOrEmpty()) "No blocked channels" else "Blocked channels: ${list.size}"

            "minDurationSec" -> value.number()?.takeIf { it > 0 }?.let { "Videos under ${length(it.toLong())} are hidden" }
                ?: "Any video length"

            else -> null
        }
    }

    private fun videoScreen(spec: JsonObject): String = said(spec, "Change the video page") { key, value ->
        when (key) {
            "sections" -> "Video page, top to bottom: ${(value as? JsonArray)?.joinToString { it.short() } ?: value.short()}"
            "showLikeCounts" -> if (value.isTrue()) "Like counts are shown" else "Like counts are hidden"
            "player" -> (value as? JsonObject)?.let(::player)
            else -> null
        }
    }

    private fun player(spec: JsonObject): String = said(spec, "Change the player") { key, value ->
        when (key) {
            "defaultSpeed" -> "Videos play at ${value.short()}x"

            "doubleTapSeekSec" -> "A double tap skips ${value.short()} seconds"

            "holdSpeed" -> if (value.number() ==
                0.0
            ) {
                "Holding the video does nothing"
            } else {
                "Holding the video plays it at ${value.short()}x"
            }

            "shortsPlayer" -> if (value.isTrue()) "Shorts open full screen" else "Shorts open like other videos"

            else -> null
        }
    }

    /** One sentence per field; a field without words of its own is shown as it is. */
    private fun said(fields: JsonObject, empty: String, words: (String, JsonElement) -> String?): String =
        fields.entries.joinToString(". ") { (key, value) ->
            words(key, value).takeUnless { value is JsonNull } ?: "${PlainWords.apart(key)}: ${value.short()}"
        }.ifEmpty { empty }

    private fun length(seconds: Long): String = if (seconds % 60 == 0L) "${seconds / 60} min" else "$seconds seconds"

    private fun JsonElement.isTrue(): Boolean = (this as? JsonPrimitive)?.content == "true"

    private fun JsonElement.number(): Double? = (this as? JsonPrimitive)?.content?.toDoubleOrNull()

    private fun nodeName(node: Node): String = when (node) {
        is Node.Component -> "a ${PlainWords.apart(node.component)}"

        is Node.Container -> node.title?.let { "the section \"$it\"" }
            ?: node.allNodes().firstNotNullOfOrNull { (it as? Node.Container)?.title }?.let { "the section \"$it\"" }
            ?: "a ${node.kind.name.lowercase()}"
    }

    /** A part of a screen by the heading over it: "\"Continue watching\" on Home". */
    private fun place(id: String, base: Experience?): String {
        val (screen, _) = base?.findNode(id) ?: return PlainWords.apart(id)
        // Home's own title is the app's name; its tab says where that is.
        val where = base.navigation.tabs.firstOrNull { it.screen == screen.id }?.label ?: screen.title
        var found: String? = null
        screen.root.walk { node, _, ancestors ->
            if (node.id != id) return@walk
            val heading = (listOf(node) + ancestors.reversed()).firstNotNullOfOrNull { (it as? Node.Container)?.title }
            val kind = (node as? Node.Component)?.let { PlainWords.apart(it.component) }
            found = when {
                node.id == screen.root.id -> where
                heading != null -> "\"$heading\" on $where"
                kind != null -> "the $kind on $where"
                else -> where
            }
        }
        return found ?: PlainWords.apart(id)
    }

    /** The place that shows a data source, or its own name when nothing does yet. */
    private fun shownBy(source: String, base: Experience?): String =
        base?.allNodes()?.firstOrNull { (it as? Node.Component)?.data == source }?.let { place(it.id, base) }
            ?: "\"${PlainWords.apart(source)}\""

    private fun pairs(obj: JsonObject): String = obj.entries.joinToString { (key, value) -> "${PlainWords.apart(key)}: ${value.short()}" }

    private fun JsonElement.short(): String = when (this) {
        is JsonNull -> "default"
        is JsonPrimitive -> booleanOrNull?.let { if (it) "on" else "off" } ?: content
        is JsonArray -> joinToString { it.short() }
        is JsonObject -> pairs(this)
    }
}
