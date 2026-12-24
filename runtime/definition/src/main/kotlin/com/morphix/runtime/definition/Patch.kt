package com.morphix.runtime.definition

import com.morphix.core.api.FeedRule
import com.morphix.core.api.Query
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A list of ops applied as one transaction: all succeed and validate, or nothing changes. */
@Serializable
data class Patch(val ops: List<PatchOp>)

/**
 * ID-addressed patch operations (plan §4.4, P3 subset). Object-valued arguments (`props`, `theme`,
 * `navigation`, `rules`) are merged key by key; a JSON `null` resets that key to its default.
 */
@Serializable
@JsonClassDiscriminator("op")
sealed interface PatchOp {
    /** Merge props into a component, or `title`/`columns` into a container. */
    @Serializable
    @SerialName("set_props")
    data class SetProps(val id: String, val props: JsonObject) : PatchOp

    /** Insert [node] under [parentId] at [index] (clamped; null appends). */
    @Serializable
    @SerialName("insert")
    data class Insert(val parentId: String, val node: Node, val index: Int? = null) : PatchOp

    /** Move a node to [parentId] at [index] (clamped; null appends). */
    @Serializable
    @SerialName("move")
    data class Move(val id: String, val parentId: String, val index: Int? = null) : PatchOp

    @Serializable
    @SerialName("remove")
    data class Remove(val id: String) : PatchOp

    @Serializable
    @SerialName("add_screen")
    data class AddScreen(val screen: Screen, val index: Int? = null) : PatchOp

    @Serializable
    @SerialName("remove_screen")
    data class RemoveScreen(val id: String) : PatchOp

    /** Adds or replaces a data source (a query template; params may reference screen params). */
    // Replaces a screen's param list; refs to a removed param fail validation.
    @Serializable
    @SerialName("set_screen_params")
    data class SetScreenParams(val screen: String, val params: List<ScreenParam>) : PatchOp

    @Serializable
    @SerialName("set_data_source")
    data class SetDataSource(val name: String, val query: QuerySpec) : PatchOp

    /** Adds or replaces [rules] of a For you data source by id and removes others; the rest of the source stays. */
    @Serializable
    @SerialName("tune_feed")
    data class TuneFeed(val name: String, val rules: List<FeedRule> = emptyList(), val remove: List<String> = emptyList()) : PatchOp

    @Serializable
    @SerialName("remove_data_source")
    data class RemoveDataSource(val name: String) : PatchOp

    @Serializable
    @SerialName("set_theme")
    data class SetTheme(val theme: JsonObject) : PatchOp

    @Serializable
    @SerialName("set_navigation")
    data class SetNavigation(val navigation: JsonObject) : PatchOp

    @Serializable
    @SerialName("set_content_rules")
    data class SetContentRules(val rules: JsonObject) : PatchOp

    /** Merge into the video screen; `player` merges key by key, `sections` replaces the list. */
    @Serializable
    @SerialName("set_video_screen")
    data class SetVideoScreen(val videoScreen: JsonObject) : PatchOp

    @Serializable
    @SerialName("upsert_collection_type")
    data class UpsertCollectionType(val collectionType: CollectionType) : PatchOp

    @Serializable
    @SerialName("remove_collection_type")
    data class RemoveCollectionType(val id: String) : PatchOp

    @Serializable
    @SerialName("upsert_workflow")
    data class UpsertWorkflow(val workflow: Workflow) : PatchOp

    @Serializable
    @SerialName("remove_workflow")
    data class RemoveWorkflow(val id: String) : PatchOp

    /** Adds a mode, or replaces the one with its id. */
    @Serializable
    @SerialName("set_mode")
    data class SetMode(val mode: Mode) : PatchOp

    @Serializable
    @SerialName("remove_mode")
    data class RemoveMode(val id: String) : PatchOp
}

sealed interface PatchResult {
    data class Applied(val experience: Experience, val warnings: List<DefinitionError> = emptyList()) : PatchResult

    data class Rejected(val errors: List<DefinitionError>) : PatchResult
}

/**
 * Applies ops to an immutable copy. Op failures name the op (`ops[i]`) and its target. The result
 * is **not** validated here; [DefinitionPipeline] runs the validator on the whole outcome.
 */
object PatchApplier {

    /** A component's own fields that set_props also sets; every other key is a prop. */
    private val COMPONENT_FIELDS = setOf("data", "onItemClick", "itemActions")

    fun apply(experience: Experience, patch: Patch): PatchResult {
        if (patch.ops.isEmpty()) {
            return rejected(Codes.EMPTY_PATCH, "ops", "The patch has no ops.", "Add at least one op.")
        }
        if (patch.ops.size > Limits.MAX_PATCH_OPS) {
            return rejected(
                Codes.LIMIT_EXCEEDED,
                "ops",
                "${patch.ops.size} ops; the limit is ${Limits.MAX_PATCH_OPS}.",
                "Split the change."
            )
        }
        var current = experience
        patch.ops.forEachIndexed { index, op ->
            when (val outcome = applyOne(current, op, "ops[$index]")) {
                is OpOutcome.Ok -> current = outcome.experience
                is OpOutcome.Failed -> return PatchResult.Rejected(listOf(outcome.error))
            }
        }
        return PatchResult.Applied(current)
    }

    private sealed interface OpOutcome {
        data class Ok(val experience: Experience) : OpOutcome

        data class Failed(val error: DefinitionError) : OpOutcome
    }

    private fun fail(code: String, op: String, target: String, message: String, hint: String) =
        OpOutcome.Failed(DefinitionError(code, "$op:$target", message, hint))

    private fun applyOne(e: Experience, op: PatchOp, name: String): OpOutcome = when (op) {
        is PatchOp.SetProps -> setProps(e, op, name)

        is PatchOp.Insert -> insert(e, op, name)

        is PatchOp.Move -> move(e, op, name)

        is PatchOp.Remove -> remove(e, op, name)

        is PatchOp.AddScreen -> {
            if (e.screens.any { it.id == op.screen.id }) {
                fail(
                    Codes.DUPLICATE_ID,
                    name,
                    op.screen.id,
                    "Screen '${op.screen.id}' already exists.",
                    "Choose a new id or edit the existing screen."
                )
            } else {
                val at = clamp(op.index, e.screens.size)
                OpOutcome.Ok(e.copy(screens = e.screens.toMutableList().apply { add(at, op.screen) }))
            }
        }

        is PatchOp.RemoveScreen -> {
            if (e.screens.none { it.id == op.id }) {
                fail(
                    Codes.UNKNOWN_TARGET,
                    name,
                    op.id,
                    "Screen '${op.id}' does not exist.",
                    "Screens: ${e.screens.joinToString {
                        it.id
                    }}."
                )
            } else {
                OpOutcome.Ok(e.copy(screens = e.screens.filterNot { it.id == op.id }))
            }
        }

        is PatchOp.SetScreenParams -> {
            if (e.screen(op.screen) == null) {
                fail(
                    Codes.UNKNOWN_TARGET,
                    name,
                    op.screen,
                    "Screen '${op.screen}' does not exist.",
                    "Screens: ${e.screens.joinToString {
                        it.id
                    }}."
                )
            } else {
                OpOutcome.Ok(e.copy(screens = e.screens.map { if (it.id == op.screen) it.copy(params = op.params) else it }))
            }
        }

        is PatchOp.SetDataSource -> OpOutcome.Ok(e.copy(dataSources = e.dataSources + (op.name to op.query)))

        is PatchOp.TuneFeed -> tuneFeed(e, op, name)

        is PatchOp.RemoveDataSource -> {
            if (op.name !in e.dataSources) {
                fail(
                    Codes.UNKNOWN_TARGET,
                    name,
                    op.name,
                    "Data source '${op.name}' does not exist.",
                    "Data sources: ${e.dataSources.keys.joinToString()}."
                )
            } else {
                OpOutcome.Ok(e.copy(dataSources = e.dataSources - op.name))
            }
        }

        is PatchOp.SetTheme -> merge(name, "theme", e.theme, op.theme, ThemeSpec.serializer())
            .map { e.copy(theme = it) }

        is PatchOp.SetNavigation -> merge(name, "navigation", e.navigation, op.navigation, Navigation.serializer())
            .map { e.copy(navigation = it) }

        is PatchOp.SetContentRules -> merge(name, "contentRules", e.contentRules, op.rules, ContentRules.serializer())
            .map { e.copy(contentRules = it) }

        is PatchOp.SetVideoScreen -> mergeVideoScreen(e, op.videoScreen, name)

        is PatchOp.UpsertCollectionType -> {
            val index = e.collectionTypes.indexOfFirst { it.id == op.collectionType.id }
            val types = e.collectionTypes.toMutableList()
            if (index >= 0) types[index] = op.collectionType else types += op.collectionType
            OpOutcome.Ok(e.copy(collectionTypes = types))
        }

        is PatchOp.RemoveCollectionType -> {
            if (e.collectionType(op.id) == null) {
                fail(
                    Codes.UNKNOWN_TARGET,
                    name,
                    op.id,
                    "Collection type '${op.id}' does not exist.",
                    "Types: ${e.collectionTypes.joinToString {
                        it.id
                    }}."
                )
            } else {
                OpOutcome.Ok(e.copy(collectionTypes = e.collectionTypes.filterNot { it.id == op.id }))
            }
        }

        is PatchOp.UpsertWorkflow -> {
            val index = e.workflows.indexOfFirst { it.id == op.workflow.id }
            val workflows = e.workflows.toMutableList()
            if (index >= 0) workflows[index] = op.workflow else workflows += op.workflow
            OpOutcome.Ok(e.copy(workflows = workflows))
        }

        is PatchOp.SetMode -> {
            val modes = e.modes.map { if (it.id == op.mode.id) op.mode else it }
            OpOutcome.Ok(e.copy(modes = if (op.mode in modes) modes else modes + op.mode))
        }

        is PatchOp.RemoveMode -> {
            if (e.modes.none { it.id == op.id }) {
                val known = e.modes.joinToString { it.id }.ifEmpty { "none" }
                fail(Codes.UNKNOWN_TARGET, name, op.id, "Mode '${op.id}' does not exist.", "Modes: $known.")
            } else {
                OpOutcome.Ok(e.copy(modes = e.modes.filterNot { it.id == op.id }))
            }
        }

        is PatchOp.RemoveWorkflow -> {
            if (e.workflows.none { it.id == op.id }) {
                fail(
                    Codes.UNKNOWN_TARGET,
                    name,
                    op.id,
                    "Workflow '${op.id}' does not exist.",
                    "Workflows: ${e.workflows.joinToString {
                        it.id
                    }}."
                )
            } else {
                OpOutcome.Ok(e.copy(workflows = e.workflows.filterNot { it.id == op.id }))
            }
        }
    }

    private fun tuneFeed(e: Experience, op: PatchOp.TuneFeed, name: String): OpOutcome {
        val source = e.dataSources[op.name]
        val feeds = e.dataSources.filterValues { it.source == Sources.RECOMMENDED }.keys
        if (source == null || op.name !in feeds) {
            return fail(
                Codes.UNKNOWN_TARGET,
                name,
                op.name,
                if (source ==
                    null
                ) {
                    "Data source '${op.name}' does not exist."
                } else {
                    "'${op.name}' is '${source.source}', which takes no rules."
                },
                "For you data sources: ${feeds.joinToString().ifEmpty { "none; add one with set_data_source" }}."
            )
        }
        val ids = source.rules.map { it.id }
        op.remove.firstOrNull { it !in ids }?.let {
            return fail(
                Codes.UNKNOWN_TARGET,
                name,
                it,
                "'${op.name}' has no rule '$it'.",
                "Its rules: ${ids.joinToString().ifEmpty {
                    "none"
                }}."
            )
        }
        val changed = op.rules.associateBy { it.id }
        val kept = source.rules.filter { it.id !in op.remove }.map { changed[it.id] ?: it }
        val rules = kept + op.rules.filter { rule -> kept.none { it.id == rule.id } }
        return OpOutcome.Ok(e.copy(dataSources = e.dataSources + (op.name to source.copy(rules = rules))))
    }

    /**
     * Top-level keys replace; inside `player`, omitted keys keep their current value so a Settings
     * speed change does not reset the double-tap seek (and vice versa). `sections` replaces.
     */
    private fun mergeVideoScreen(e: Experience, changes: JsonObject, name: String): OpOutcome {
        if (changes.containsKey("player") && changes["player"] !is JsonObject) {
            return fail(
                Codes.INVALID_MERGE,
                name,
                "player",
                "player must be an object with defaultSpeed, doubleTapSeekSec, holdSpeed and shortsPlayer.",
                "Use {\"player\":{\"defaultSpeed\":1.5}}; sections is a separate list.",
            )
        }
        val base = DefinitionJson.encodeToJsonElement(VideoScreenSpec.serializer(), e.videoScreen).jsonObject
        val playerChanges = changes["player"] as? JsonObject
        val withPlayer = if (playerChanges != null) {
            val basePlayer = base["player"] as? JsonObject ?: JsonObject(emptyMap())
            JsonObject(base + ("player" to JsonObject(basePlayer + playerChanges)))
        } else {
            base
        }
        // A call may carry player and sections together; merge the rest after the player, so neither is lost.
        val merged = mergeObject(withPlayer, JsonObject(changes - "player"))
        return runCatching { DefinitionJson.decodeFromJsonElement(VideoScreenSpec.serializer(), merged) }
            .fold(
                onSuccess = { OpOutcome.Ok(e.copy(videoScreen = it)) },
                onFailure = {
                    fail(
                        Codes.INVALID_MERGE,
                        name,
                        "videoScreen",
                        "videoScreen does not decode after the merge: ${it.message?.lineSequence()?.first()}",
                        "sections is a list, player is an object with defaultSpeed, doubleTapSeekSec, holdSpeed and shortsPlayer."
                    )
                }
            )
    }

    private fun setProps(e: Experience, op: PatchOp.SetProps, name: String): OpOutcome {
        val (_, node) = e.findNode(op.id)
            ?: return fail(Codes.UNKNOWN_TARGET, name, op.id, "Node '${op.id}' does not exist.", "Use the id of an existing node.")
        val updated: Node = when (node) {
            // The node's own fields (its data source, tap action and item menu) are set here too, so
            // a list is changed in place instead of being removed and inserted again under a new id.
            is Node.Component -> {
                val own = op.props.filterKeys { it in COMPONENT_FIELDS }
                val props = mergeObject(node.props, JsonObject(op.props - COMPONENT_FIELDS))
                if (own.isEmpty()) {
                    node.copy(props = props)
                } else {
                    val encoded = DefinitionJson.encodeToJsonElement(Node.serializer(), node).jsonObject
                    val merged = mergeObject(encoded, JsonObject(own))
                    val decoded = runCatching { DefinitionJson.decodeFromJsonElement(Node.serializer(), merged) as Node.Component }
                        .getOrElse {
                            return fail(
                                Codes.INVALID_MERGE,
                                name,
                                op.id,
                                "${own.keys.joinToString()} do not decode: ${it.message?.lineSequence()?.first()}",
                                "data is a data source name, onItemClick an action, itemActions a list of " +
                                    "{\"label\",\"action\":{\"action\",\"args\"}}."
                            )
                        }
                    decoded.copy(props = props)
                }
            }

            is Node.Container -> {
                val unknown = op.props.keys - setOf("title", "columns")
                if (unknown.isNotEmpty()) {
                    return fail(
                        Codes.UNKNOWN_PROP,
                        name,
                        op.id,
                        "A container has no prop ${unknown.joinToString()}.",
                        "Containers accept title (section) and columns (grid)."
                    )
                }
                val encoded = DefinitionJson.encodeToJsonElement(Node.serializer(), node).jsonObject
                val merged = mergeObject(encoded, op.props)
                runCatching { DefinitionJson.decodeFromJsonElement(Node.serializer(), merged) }
                    .getOrElse {
                        return fail(
                            Codes.INVALID_MERGE,
                            name,
                            op.id,
                            "Container props do not decode: ${it.message?.lineSequence()?.first()}",
                            "title is a string, columns an integer."
                        )
                    }
            }
        }
        return OpOutcome.Ok(replaceNode(e, op.id) { updated })
    }

    private fun insert(e: Experience, op: PatchOp.Insert, name: String): OpOutcome {
        val (_, parent) = e.findNode(op.parentId)
            ?: return fail(
                Codes.UNKNOWN_TARGET,
                name,
                op.parentId,
                "Parent '${op.parentId}' does not exist.",
                "Use the id of an existing container."
            )
        if (parent !is Node.Container) {
            return fail(
                Codes.NOT_A_CONTAINER,
                name,
                op.parentId,
                "'${op.parentId}' is a component and has no children.",
                "Insert under a container."
            )
        }
        val clash = op.node.allNodes().map { it.id }.firstOrNull { id -> e.findNode(id) != null }
        if (clash != null) {
            return fail(Codes.DUPLICATE_ID, name, clash, "Node id '$clash' already exists.", "Use a new id; to relocate a node use move.")
        }
        return OpOutcome.Ok(
            replaceNode(e, parent.id) {
                val p = it as Node.Container
                p.copy(children = p.children.toMutableList().apply { add(clamp(op.index, size), op.node) })
            }
        )
    }

    private fun move(e: Experience, op: PatchOp.Move, name: String): OpOutcome {
        val (screen, node) = e.findNode(op.id)
            ?: return fail(Codes.UNKNOWN_TARGET, name, op.id, "Node '${op.id}' does not exist.", "Use the id of an existing node.")
        if (screen.root.id == op.id) {
            return fail(Codes.CANNOT_REMOVE_ROOT, name, op.id, "A screen root cannot be moved.", "Move its children instead.")
        }
        val (_, parent) = e.findNode(op.parentId)
            ?: return fail(
                Codes.UNKNOWN_TARGET,
                name,
                op.parentId,
                "Parent '${op.parentId}' does not exist.",
                "Use the id of an existing container."
            )
        if (parent !is Node.Container) {
            return fail(
                Codes.NOT_A_CONTAINER,
                name,
                op.parentId,
                "'${op.parentId}' is a component and has no children.",
                "Move under a container."
            )
        }
        if (node.allNodes().any { it.id == op.parentId }) {
            return fail(
                Codes.MOVE_INTO_SELF,
                name,
                op.id,
                "Cannot move '${op.id}' into itself.",
                "Choose a parent outside the moved subtree."
            )
        }
        val without = detach(e, op.id)
        return OpOutcome.Ok(
            replaceNode(without, op.parentId) {
                val p = it as Node.Container
                p.copy(children = p.children.toMutableList().apply { add(clamp(op.index, size), node) })
            }
        )
    }

    private fun remove(e: Experience, op: PatchOp.Remove, name: String): OpOutcome {
        val (screen, _) = e.findNode(op.id)
            ?: return fail(Codes.UNKNOWN_TARGET, name, op.id, "Node '${op.id}' does not exist.", "Use the id of an existing node.")
        if (screen.root.id == op.id) {
            return fail(
                Codes.CANNOT_REMOVE_ROOT,
                name,
                op.id,
                "A screen root cannot be removed.",
                "Use remove_screen, or remove its children."
            )
        }
        return OpOutcome.Ok(detach(e, op.id))
    }

    private fun <T> merge(
        op: String,
        target: String,
        current: T,
        changes: JsonObject,
        serializer: kotlinx.serialization.KSerializer<T>
    ): MergeOutcome<T> {
        val base = DefinitionJson.encodeToJsonElement(serializer, current).jsonObject
        val merged = mergeObject(base, changes)
        return runCatching { DefinitionJson.decodeFromJsonElement(serializer, merged) }
            .fold(
                onSuccess = { MergeOutcome.Ok(it) },
                onFailure = {
                    MergeOutcome.Failed(
                        DefinitionError(
                            Codes.INVALID_MERGE,
                            "$op:$target",
                            "$target does not decode after the merge: ${it.message?.lineSequence()?.first()}",
                            "Check key names and value types against the schema."
                        )
                    )
                }
            )
    }

    private sealed interface MergeOutcome<out T> {
        data class Ok<T>(val value: T) : MergeOutcome<T>

        data class Failed(val error: DefinitionError) : MergeOutcome<Nothing>
    }

    private inline fun <T> MergeOutcome<T>.map(block: (T) -> Experience): OpOutcome = when (this) {
        is MergeOutcome.Ok -> OpOutcome.Ok(block(value))
        is MergeOutcome.Failed -> OpOutcome.Failed(error)
    }

    /** Shallow merge: keys in [changes] replace, `null` removes (back to the default). */
    private fun mergeObject(base: JsonObject, changes: JsonObject): JsonObject {
        val result = base.toMutableMap()
        changes.forEach { (key, value) ->
            if (value is JsonNull) result.remove(key) else result[key] = value
        }
        return JsonObject(result)
    }

    private fun clamp(index: Int?, size: Int): Int = (index ?: size).coerceIn(0, size)

    private fun replaceNode(e: Experience, id: String, transform: (Node) -> Node): Experience =
        e.copy(screens = e.screens.map { it.copy(root = it.root.replace(id, transform)) })

    private fun Node.replace(id: String, transform: (Node) -> Node): Node = when {
        this.id == id -> transform(this)
        this is Node.Container -> copy(children = children.map { it.replace(id, transform) })
        else -> this
    }

    private fun detach(e: Experience, id: String): Experience = e.copy(screens = e.screens.map { it.copy(root = it.root.without(id)) })

    private fun Node.without(id: String): Node = when (this) {
        is Node.Container -> copy(children = children.filterNot { it.id == id }.map { it.without(id) })
        is Node.Component -> this
    }

    private fun rejected(code: String, target: String, message: String, hint: String) =
        PatchResult.Rejected(listOf(DefinitionError(code, target, message, hint)))
}
