package com.morphix.agent

import com.morphix.core.api.ChannelSet
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.FeedRule
import com.morphix.core.api.Hold
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleMatch
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.ModeText
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowCondition
import java.time.LocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Plain-language lines for a change card. Written from the patch itself, not from the model's
 * summary, so the user always sees what will really change.
 */
object PatchDescriber {

    fun describe(patch: Patch, now: LocalDateTime = LocalDateTime.now()): List<String> {
        // The lists behind a new screen come with it; "data source" lines would bury what the user asked for.
        val addsScreen = patch.ops.any { it is PatchOp.AddScreen }
        return patch.ops.filterNot { addsScreen && it is PatchOp.SetDataSource }.map { describe(it, now) }.distinct()
    }

    fun describe(op: PatchOp, now: LocalDateTime = LocalDateTime.now()): String = when (op) {
        is PatchOp.SetProps -> "Change ${op.id}: ${pairs(op.props)}"

        is PatchOp.Insert -> "Add ${nodeName(op.node)} to ${op.parentId}"

        is PatchOp.Move -> "Move ${op.id} to ${op.parentId}" + (op.index?.let { ", position ${it + 1}" } ?: "")

        is PatchOp.Remove -> "Remove ${op.id} from its screen"

        is PatchOp.AddScreen -> "Add the screen \"${op.screen.title}\""

        is PatchOp.RemoveScreen -> "Remove the screen ${op.id}"

        is PatchOp.SetScreenParams ->
            "Screen ${op.screen} params: " + op.params.joinToString { it.name + if (it.default != null) " (default)" else "" }

        is PatchOp.SetDataSource ->
            "Set the data source ${op.name} (from ${op.query.source}" +
                (if (op.query.hold == Hold.Day) ", the same ${op.query.limit} until 4 in the morning)" else ")")

        is PatchOp.TuneFeed ->
            "Feed ${op.name}: " +
                (op.rules.map(::rule) + op.remove.map { "drop the rule $it" }).joinToString("; ").ifEmpty { "no change" }

        is PatchOp.RemoveDataSource -> "Remove the data source ${op.name}"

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

        is PatchOp.RemoveWorkflow -> "Remove the automation ${op.id}"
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
        return "Automation \"${workflow.name}\"$state: on ${workflow.trigger.event}" +
            (if (conditions.isEmpty()) "" else ", if $conditions") + ", do $actions"
    }

    /** The action's name with its literal arguments, and what it depends on where that is easy to miss. */
    private fun action(spec: ActionSpec): String {
        val values = spec.args.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.let { "$key ${it.content}" } }
        val note = if (spec.action == "player.skipSegments") {
            "only where the SponsorBlock community marked it, and with Skip sponsors on in Settings"
        } else {
            null
        }
        return spec.action + (values + listOfNotNull(note)).takeIf { it.isNotEmpty() }?.joinToString(prefix = " (", postfix = ")").orEmpty()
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
            words(key, value).takeUnless { value is JsonNull } ?: "$key = ${value.short()}"
        }.ifEmpty { empty }

    private fun length(seconds: Long): String = if (seconds % 60 == 0L) "${seconds / 60} min" else "$seconds seconds"

    private fun JsonElement.isTrue(): Boolean = (this as? JsonPrimitive)?.content == "true"

    private fun JsonElement.number(): Double? = (this as? JsonPrimitive)?.content?.toDoubleOrNull()

    private fun nodeName(node: Node): String = when (node) {
        is Node.Component -> "a ${node.component} (${node.id})"
        is Node.Container -> node.title?.let { "the section \"$it\"" } ?: "a ${node.kind.name.lowercase()} (${node.id})"
    }

    private fun pairs(obj: JsonObject): String = obj.entries.joinToString { (key, value) -> "$key = ${value.short()}" }

    private fun JsonElement.short(): String = when (this) {
        is JsonPrimitive -> content
        is JsonArray -> joinToString(prefix = "[", postfix = "]") { it.short() }
        is JsonObject -> pairs(this).let { "{$it}" }
    }
}
