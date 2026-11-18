package com.morphix.agent

import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowCondition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Plain-language lines for a change card. Written from the patch itself, not from the model's
 * summary, so the user always sees what will really change.
 */
object PatchDescriber {

    fun describe(patch: Patch): List<String> = patch.ops.map(::describe)

    fun describe(op: PatchOp): String = when (op) {
        is PatchOp.SetProps -> "Change ${op.id}: ${pairs(op.props)}"

        is PatchOp.Insert -> "Add ${nodeName(op.node)} to ${op.parentId}"

        is PatchOp.Move -> "Move ${op.id} to ${op.parentId}" + (op.index?.let { ", position ${it + 1}" } ?: "")

        is PatchOp.Remove -> "Remove ${op.id} from its screen"

        is PatchOp.AddScreen -> "Add the screen \"${op.screen.title}\""

        is PatchOp.RemoveScreen -> "Remove the screen ${op.id}"

        is PatchOp.SetScreenParams ->
            "Screen ${op.screen} params: " + op.params.joinToString { it.name + if (it.default != null) " (default)" else "" }

        is PatchOp.SetDataSource -> "Set the data source ${op.name} (from ${op.query.source})"

        is PatchOp.RemoveDataSource -> "Remove the data source ${op.name}"

        is PatchOp.SetTheme -> "Theme: ${pairs(op.theme)}"

        is PatchOp.SetNavigation -> navigation(op.navigation)

        is PatchOp.SetContentRules -> "Content rules: ${pairs(op.rules)}"

        is PatchOp.SetVideoScreen -> "Video screen: ${pairs(op.videoScreen)}"

        is PatchOp.UpsertCollectionType -> "Add or update the collection type \"${op.collectionType.name}\""

        is PatchOp.RemoveCollectionType -> "Remove the collection type ${op.id} (collections are kept)"

        is PatchOp.UpsertWorkflow -> workflow(op.workflow)

        is PatchOp.RemoveWorkflow -> "Remove the automation ${op.id}"
    }

    /** Workflow changes always spell out trigger, conditions and actions. */
    private fun workflow(workflow: Workflow): String {
        val conditions = workflow.conditions.joinToString(" and ") { condition ->
            when (condition) {
                is WorkflowCondition.InCollectionOfType -> "the video is in a ${condition.type} collection"
                is WorkflowCondition.InCollection -> "the video is in collection ${condition.collectionId}"
                is WorkflowCondition.FieldEquals -> "${condition.key} is ${condition.value}"
                is WorkflowCondition.WatchStateIs -> "the video is ${condition.state.name.lowercase()}"
                is WorkflowCondition.SettingEnabled -> "the ${condition.key} setting is on"
                WorkflowCondition.NotInAnyCollection -> "the video is in no collection"
            }
        }
        val actions = workflow.actions.joinToString(", then ") { it.action }
        val state = if (workflow.enabled) "" else " (switched off)"
        return "Automation \"${workflow.name}\"$state: on ${workflow.trigger.event}" +
            (if (conditions.isEmpty()) "" else ", if $conditions") + ", do $actions"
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
