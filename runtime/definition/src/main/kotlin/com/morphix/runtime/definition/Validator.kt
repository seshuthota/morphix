package com.morphix.runtime.definition

import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.ParamCapability
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.RowType
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Static limits (plan §4.1). */
object Limits {
    const val MAX_SCREENS = 20
    const val MAX_NODES_PER_SCREEN = 40
    const val MAX_DEPTH = 4
    const val MAX_DATA_SOURCES = 30
    const val MAX_TABS = 5
    const val MAX_TAB_LABEL = 20
    const val MAX_SCREEN_TITLE = 60
    const val MAX_KEYWORDS = 50
    const val MAX_KEYWORD_LENGTH = 60
    const val MAX_BLOCKED_CHANNELS = 100
    const val MAX_MIN_DURATION_SEC = 86_400L
    const val MAX_PATCH_OPS = 50
}

/** Identifier syntax for screens, nodes, tabs and data sources. */
val ID_PATTERN: Regex = Regex("^[a-zA-Z][a-zA-Z0-9_-]{0,39}$")

private val SEED_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

/**
 * The two channels of a validation run. Errors block a commit; warnings are advice an agent or the
 * user can follow up on, and a definition with warnings is still committed.
 */
data class ValidationReport(
    val errors: List<DefinitionError> = emptyList(),
    val warnings: List<DefinitionError> = emptyList(),
) {
    val isValid: Boolean get() = errors.isEmpty()
}

/**
 * Static validation of a whole definition (plan §4.5). The order is structural → referential →
 * semantic; every problem is reported, not just the first, so an agent can fix them in one turn.
 */
object ExperienceValidator {

    fun check(
        experience: Experience,
        catalog: CapabilityCatalog = CapabilityCatalog.Default,
    ): ValidationReport {
        val errors = mutableListOf<DefinitionError>()
        val warnings = mutableListOf<DefinitionError>()
        val add: Add = { code, target, message, hint ->
            errors += DefinitionError(code, target, message, hint)
        }
        val warn: Add = { code, target, message, hint ->
            warnings += DefinitionError(code, target, message, hint)
        }
        structural(experience, add)
        referential(experience, catalog, add)
        semantic(experience, add)
        warningPass(experience, warn)
        return ValidationReport(errors, warnings)
    }

    fun validate(
        experience: Experience,
        catalog: CapabilityCatalog = CapabilityCatalog.Default,
    ): List<DefinitionError> = check(experience, catalog).errors

    // -----------------------------------------------------------------------------------------
    // Structural

    private fun structural(e: Experience, add: Add) {
        if (e.schemaVersion != SCHEMA_VERSION) {
            add(Codes.SCHEMA_UNSUPPORTED, "schemaVersion", "schemaVersion ${e.schemaVersion} is not $SCHEMA_VERSION.", "Write schemaVersion $SCHEMA_VERSION.")
        }
        if (e.screens.size > Limits.MAX_SCREENS) {
            add(Codes.LIMIT_EXCEEDED, "screens", "${e.screens.size} screens; the limit is ${Limits.MAX_SCREENS}.", "Remove a screen.")
        }
        if (e.dataSources.size > Limits.MAX_DATA_SOURCES) {
            add(Codes.LIMIT_EXCEEDED, "dataSources", "${e.dataSources.size} data sources; the limit is ${Limits.MAX_DATA_SOURCES}.", "Remove unused data sources.")
        }
        e.dataSources.keys.forEach { checkId(it, "data source", add) }

        // Theme
        e.theme.seedColor?.let {
            if (!SEED_COLOR.matches(it)) {
                add(Codes.INVALID_VALUE, "theme.seedColor", "seedColor '$it' is not #RRGGBB.", "Use a hex colour such as #00897B.")
            }
        }

        // Content rules
        val rules = e.contentRules
        if (rules.blockedKeywords.size > Limits.MAX_KEYWORDS) {
            add(Codes.LIMIT_EXCEEDED, "contentRules.blockedKeywords", "Too many blocked keywords.", "Keep at most ${Limits.MAX_KEYWORDS}.")
        }
        if (rules.blockedKeywords.any { it.isBlank() || it.length > Limits.MAX_KEYWORD_LENGTH }) {
            add(Codes.INVALID_VALUE, "contentRules.blockedKeywords", "Blocked keywords must be 1–${Limits.MAX_KEYWORD_LENGTH} characters.", "Remove blank or very long terms.")
        }
        if (rules.blockedChannels.size > Limits.MAX_BLOCKED_CHANNELS) {
            add(Codes.LIMIT_EXCEEDED, "contentRules.blockedChannels", "Too many blocked channels.", "Keep at most ${Limits.MAX_BLOCKED_CHANNELS}.")
        }
        if (rules.blockedChannels.any { it.isBlank() }) {
            add(Codes.INVALID_VALUE, "contentRules.blockedChannels", "Blocked channel ids must not be blank.", "Use channel ids such as UC...")
        }
        rules.minDurationSec?.let {
            if (it < 0 || it > Limits.MAX_MIN_DURATION_SEC) {
                add(Codes.INVALID_VALUE, "contentRules.minDurationSec", "minDurationSec must be 0–${Limits.MAX_MIN_DURATION_SEC}.", "Use a number of seconds, or null.")
            }
        }

        // Navigation tabs
        val tabs = e.navigation.tabs
        if (tabs.size > Limits.MAX_TABS) {
            add(Codes.LIMIT_EXCEEDED, "navigation.tabs", "${tabs.size} tabs; the limit is ${Limits.MAX_TABS}.", "Remove a tab.")
        }
        duplicates(tabs.map { it.id }).forEach {
            add(Codes.DUPLICATE_ID, it, "Tab id '$it' is used more than once.", "Give every tab a unique id.")
        }
        tabs.forEach { tab ->
            checkId(tab.id, "tab", add)
            if (tab.label.isBlank() || tab.label.length > Limits.MAX_TAB_LABEL) {
                add(Codes.INVALID_VALUE, tab.id, "Tab label must be 1–${Limits.MAX_TAB_LABEL} characters.", "Use a short label such as 'Home'.")
            }
        }

        // Screens and nodes
        duplicates(e.screens.map { it.id }).forEach {
            add(Codes.DUPLICATE_ID, it, "Screen id '$it' is used more than once.", "Give every screen a unique id.")
        }
        duplicates(e.allNodes().map { it.id }).forEach {
            add(Codes.DUPLICATE_ID, it, "Node id '$it' is used more than once.", "Node ids are unique across all screens.")
        }
        e.screens.forEach { screen ->
            checkId(screen.id, "screen", add)
            if (screen.title.isBlank() || screen.title.length > Limits.MAX_SCREEN_TITLE) {
                add(Codes.INVALID_VALUE, screen.id, "Screen title must be 1–${Limits.MAX_SCREEN_TITLE} characters.", "Give the screen a short title.")
            }
            val nodes = screen.root.allNodes()
            if (nodes.size > Limits.MAX_NODES_PER_SCREEN) {
                add(Codes.LIMIT_EXCEEDED, screen.id, "Screen has ${nodes.size} nodes; the limit is ${Limits.MAX_NODES_PER_SCREEN}.", "Remove nodes or split the screen.")
            }
            screen.root.walk { node, depth, _ ->
                if (depth == Limits.MAX_DEPTH + 1) {
                    add(Codes.LIMIT_EXCEEDED, node.id, "Node is nested $depth deep; the limit is ${Limits.MAX_DEPTH}.", "Flatten the tree.")
                }
                checkId(node.id, "node", add)
                when (node) {
                    is Node.Container -> checkContainer(node, add)
                    is Node.Component -> checkComponent(node, add)
                }
            }
        }
    }

    private fun checkContainer(node: Node.Container, add: Add) {
        val descriptor = ComponentRegistry.container(node.kind)
        val title = node.title
        if (title != null && !descriptor.acceptsTitle) {
            add(Codes.INVALID_CONTAINER, node.id, "A ${node.kind.name.lowercase()} has no title.", "Wrap the children in a section to give them a title.")
        }
        if (descriptor.requiresTitle && (title.isNullOrBlank() || title.length > ComponentRegistry.MAX_SECTION_TITLE)) {
            add(Codes.INVALID_CONTAINER, node.id, "A section needs a title of 1–${ComponentRegistry.MAX_SECTION_TITLE} characters.", "Set title on the section.")
        }
        val columns = node.columns
        if (columns != null && !descriptor.acceptsColumns) {
            add(Codes.INVALID_CONTAINER, node.id, "Only a grid has columns.", "Remove columns or use kind grid.")
        }
        if (descriptor.acceptsColumns && (columns == null || columns !in 1..4)) {
            add(Codes.INVALID_CONTAINER, node.id, "A grid needs columns between 1 and 4.", "Set columns to 2.")
        }
    }

    private fun checkComponent(node: Node.Component, add: Add) {
        val descriptor = ComponentRegistry.component(node.component)
        if (descriptor == null) {
            add(Codes.UNKNOWN_COMPONENT, node.id, "Unknown component '${node.component}'.", "Use one of: ${ComponentRegistry.components.joinToString { it.name }}.")
            return
        }
        node.props.forEach { (name, value) ->
            val prop = descriptor.prop(name)
            if (prop == null) {
                add(Codes.UNKNOWN_PROP, node.id, "${descriptor.name} has no prop '$name'.", "Props: ${descriptor.props.joinToString { it.name }}.")
            } else {
                PropChecks.check(prop.type, value)?.let { (code, message) ->
                    add(code, node.id, "Prop '$name': $message", PropChecks.hint(prop))
                }
            }
        }
        if (node.data != null && descriptor.rowTypes.isEmpty()) {
            add(Codes.UNEXPECTED_DATA, node.id, "${descriptor.name} does not take data.", "Remove data.")
        }
        if (node.onItemClick != null && !descriptor.itemClick) {
            add(Codes.UNEXPECTED_ITEM_CLICK, node.id, "${descriptor.name} has no items to tap.", "Remove onItemClick.")
        }
    }

    // -----------------------------------------------------------------------------------------
    // Referential

    private fun referential(e: Experience, catalog: CapabilityCatalog, add: Add) {
        // Each data source is validated as the runtime will observe it: after the content rules.
        e.dataSources.forEach { (name, query) ->
            val effective = e.contentRules.applyTo(query)
            QueryValidator.validate(effective, catalog).forEach { problem ->
                add(
                    Codes.INVALID_QUERY,
                    name,
                    "Data source '$name' ${problem.field}: ${problem.message} (${problem.code})",
                    problem.hint,
                )
            }
        }

        val screenIds = e.screens.map { it.id }.toSet()
        e.navigation.tabs.forEach { tab -> checkScreenRef(tab.screen, tab.id, screenIds, add) }
        checkScreenRef(e.navigation.startScreen, "navigation.startScreen", screenIds, add)

        e.screens.forEach { screen ->
            screen.root.components().forEach { node ->
                val descriptor = ComponentRegistry.component(node.component) ?: return@forEach
                val dataName = node.data
                if (descriptor.requiresData && dataName == null) {
                    add(Codes.MISSING_DATA_SOURCE, node.id, "${descriptor.name} needs a data source.", "Set data to a name in dataSources.")
                }
                if (dataName != null && descriptor.rowTypes.isNotEmpty()) {
                    val query = e.dataSources[dataName]
                    if (query == null) {
                        add(Codes.UNKNOWN_DATA_SOURCE, node.id, "Data source '$dataName' does not exist.", "Add it with set_data_source or use one of: ${e.dataSources.keys.joinToString()}.")
                    } else {
                        val produced = catalog.source(query.source)?.rowTypes.orEmpty().toSet()
                        if (produced.isNotEmpty() && produced.intersect(descriptor.rowTypes).isEmpty()) {
                            add(
                                Codes.ROW_TYPE_MISMATCH,
                                node.id,
                                "${descriptor.name} shows ${descriptor.rowTypes.names()} but '$dataName' (${query.source}) returns ${produced.names()}.",
                                "Bind a source that returns ${descriptor.rowTypes.names()}.",
                            )
                        }
                    }
                }
                node.onItemClick?.let { spec ->
                    checkAction(spec, node.id, descriptor.itemRefs, screenIds, catalog, add)
                }
                if (descriptor.name == ComponentNames.VIDEO_LIST) {
                    VideoListSpec.of(node).emptyAction?.let { action ->
                        checkAction(action.action, node.id, emptySet(), screenIds, catalog, add)
                    }
                }
            }
        }
    }

    private fun checkScreenRef(screen: String, target: String, screenIds: Set<String>, add: Add) {
        when {
            screen.startsWith(NativeScreens.PREFIX) && !NativeScreens.isNative(screen) -> add(
                Codes.UNKNOWN_NATIVE_SCREEN,
                target,
                "'$screen' is not a native screen.",
                "Native screens: ${NativeScreens.all.joinToString()}.",
            )

            !NativeScreens.isNative(screen) && screen !in screenIds -> add(
                Codes.UNKNOWN_SCREEN,
                target,
                "Screen '$screen' does not exist.",
                "Use a screen id (${screenIds.joinToString()}) or a native screen.",
            )
        }
    }

    /** Checks an action against the core catalog. [refs] are the item refs available here. */
    internal fun checkAction(
        spec: ActionSpec,
        target: String,
        refs: Set<String>,
        screenIds: Set<String>,
        catalog: CapabilityCatalog,
        add: Add,
    ) {
        val capability = catalog.action(spec.action)
        if (capability == null) {
            add(Codes.UNKNOWN_ACTION, target, "Unknown action '${spec.action}'.", "Use one of: ${catalog.actions.joinToString { it.name }}.")
            return
        }
        val params = capability.params.filterNot { spec.action == "navigate" && it.name == "params" }
        spec.args.keys.filter { key -> params.none { it.name == key } }.forEach { key ->
            add(
                Codes.UNKNOWN_ARG,
                target,
                "Action '${spec.action}' has no argument '$key'.",
                if (spec.action == "navigate" && key == "params") {
                    "Screen params are not supported yet; navigate takes only screen."
                } else {
                    "Arguments: ${params.joinToString { it.name }.ifEmpty { "none" }}."
                },
            )
        }
        params.filter { it.required && it.name !in spec.args }.forEach { param ->
            add(Codes.MISSING_ARG, target, "Action '${spec.action}' needs '${param.name}'.", "Add args.${param.name}.")
        }
        spec.args.forEach { (key, value) ->
            val param = params.firstOrNull { it.name == key } ?: return@forEach
            val ref = refOf(value)
            when {
                ref != null && param.type != "string" -> add(Codes.INVALID_ARG, target, "Argument '$key' cannot be a reference.", "Use a literal ${param.type}.")
                ref != null && ref !in refs -> add(
                    Codes.UNKNOWN_REF,
                    target,
                    "Reference '$ref' is not available here.",
                    if (refs.isEmpty()) "No item refs exist here; use a literal." else "Available refs: ${refs.joinToString()}.",
                )
                ref == null && !literalMatches(param, value) -> add(Codes.INVALID_ARG, target, "Argument '$key' must be a ${param.type}.", "Write a literal ${param.type}.")
            }
            if (spec.action == "navigate" && key == "screen") {
                if (ref != null) {
                    add(Codes.INVALID_ARG, target, "navigate.screen must be a literal screen id.", "Write the screen id.")
                } else {
                    (value as? JsonPrimitive)?.contentOrNull?.let { checkScreenRef(it, target, screenIds, add) }
                }
            }
        }
    }

    /** The ref path when [value] is `{"ref": "..."}` and nothing else, else null. */
    fun refOf(value: JsonElement): String? {
        val obj = value as? JsonObject ?: return null
        if (obj.keys != setOf("ref")) return null
        return (obj["ref"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    private fun literalMatches(param: ParamCapability, value: JsonElement): Boolean {
        val primitive = value as? JsonPrimitive ?: return false
        if (primitive is JsonNull) return false
        return when (param.type) {
            "string", "enum" -> primitive.isString &&
                (param.values.isEmpty() || primitive.content in param.values)
            "int" -> !primitive.isString && primitive.intOrNull != null
            "long" -> !primitive.isString && primitive.longOrNull != null
            "bool" -> !primitive.isString && primitive.booleanOrNull != null
            else -> false
        }
    }

    // -----------------------------------------------------------------------------------------
    // Semantic

    private fun semantic(e: Experience, add: Add) {
        val tabs = e.navigation.tabs
        if (tabs.isEmpty()) {
            add(Codes.NO_TABS, "navigation.tabs", "Navigation needs at least one tab.", "Add a tab for the home screen.")
        }
        if (tabs.none { it.screen == e.navigation.startScreen }) {
            add(Codes.START_SCREEN_NOT_TAB, "navigation.startScreen", "Start screen '${e.navigation.startScreen}' is not a tab.", "Use the screen of one of the tabs.")
        }

        e.screens.forEach { screen ->
            val paginating = mutableListOf<Node.Component>()
            screen.root.walk { node, _, ancestors ->
                if (node !is Node.Component || node.component != ComponentNames.VIDEO_LIST) return@walk
                val spec = VideoListSpec.of(node)
                if (!spec.paginate) return@walk
                paginating += node
                val blocked = ancestors.firstOrNull { it.kind == ContainerKind.Row || it.kind == ContainerKind.Grid }
                if (blocked != null) {
                    add(
                        Codes.PAGINATE_NOT_FLATTENABLE,
                        node.id,
                        "A paginating list cannot sit inside a ${blocked.kind.name.lowercase()} ('${blocked.id}').",
                        "Move it under a column or section, or set paginate false.",
                    )
                }
                if (spec.layout == ListLayout.Carousel) {
                    add(Codes.PAGINATE_NOT_FLATTENABLE, node.id, "A carousel cannot paginate.", "Use layout list or grid, or set paginate false.")
                }
            }
            if (paginating.size > 1) {
                add(
                    Codes.MULTIPLE_PAGINATING,
                    screen.id,
                    "Screen '${screen.id}' has ${paginating.size} paginating lists (${paginating.joinToString { it.id }}).",
                    "Keep paginate true on one list only.",
                )
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Warnings

    /** Advice, not rules: a definition with warnings still commits. */
    private fun warningPass(e: Experience, warn: Add) {
        e.screens.forEach { screen ->
            val order = screen.root.allNodes()
            order.filterIsInstance<Node.Component>().forEach { node ->
                val spec = if (node.component == ComponentNames.VIDEO_LIST) VideoListSpec.of(node) else null
                if (spec?.paginate != true || spec.layout == ListLayout.Carousel) return@forEach
                val rest = order.dropWhile { it !== node }.drop(1)
                val after = rest.filter { it.hasContent() }
                if (after.isNotEmpty()) {
                    warn(
                        Codes.CONTENT_AFTER_PAGINATING_LIST,
                        node.id,
                        "Content follows the paginating list '${node.id}' (${after.joinToString { it.id }}); it sits below a list that can grow to hundreds of rows.",
                        "Move the paginating list last on the screen.",
                    )
                }
            }
        }
    }

    /** Whether a node can render something, ignoring decorations and blank text. */
    private fun Node.hasContent(): Boolean = when (this) {
        is Node.Component -> when (component) {
            ComponentNames.SPACER -> false
            ComponentNames.TEXT -> TextSpec.of(this).text.isNotBlank()
            else -> true
        }
        is Node.Container -> children.any { it.hasContent() }
    }

    // -----------------------------------------------------------------------------------------

    private fun checkId(id: String, what: String, add: Add) {
        if (id.startsWith(NativeScreens.PREFIX)) {
            add(Codes.RESERVED_ID, id, "The '${NativeScreens.PREFIX}' prefix is reserved for native screens.", "Choose another $what id.")
        } else if (!ID_PATTERN.matches(id)) {
            add(Codes.INVALID_ID, id.ifEmpty { "(empty)" }, "'$id' is not a valid $what id.", "Use a letter then up to 39 letters, digits, '_' or '-'.")
        }
    }

    private fun duplicates(ids: List<String>): Set<String> =
        ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    private fun Set<RowType>.names() = joinToString("/") { it.name.lowercase() }
}

private typealias Add = (code: String, target: String, message: String, hint: String) -> Unit

/** Type checks for prop values; shared by the validator and the total prop readers. */
object PropChecks {
    /** Null when [value] is valid for [type], else (code, message). */
    fun check(type: PropType, value: JsonElement): Pair<String, String>? = when (type) {
        PropType.Bool -> {
            val p = value as? JsonPrimitive
            if (p == null || p.isString || p.booleanOrNull == null) Codes.INVALID_PROP_TYPE to "expected true or false." else null
        }

        is PropType.IntRange -> {
            val p = value as? JsonPrimitive
            val number = if (p == null || p.isString) null else p.intOrNull
            when {
                number == null -> Codes.INVALID_PROP_TYPE to "expected an integer."
                number !in type.min..type.max -> Codes.PROP_OUT_OF_RANGE to "$number is outside ${type.min}–${type.max}."
                else -> null
            }
        }

        is PropType.Enum -> {
            val p = value as? JsonPrimitive
            when {
                p == null || !p.isString -> Codes.INVALID_PROP_TYPE to "expected a string."
                p.content !in type.values -> Codes.INVALID_ENUM to "'${p.content}' is not one of ${type.values.joinToString()}."
                else -> null
            }
        }

        is PropType.Text -> {
            val p = value as? JsonPrimitive
            when {
                p == null || !p.isString -> Codes.INVALID_PROP_TYPE to "expected a string."
                p.content.length > type.maxLength -> Codes.PROP_OUT_OF_RANGE to "longer than ${type.maxLength} characters."
                else -> null
            }
        }

        is PropType.LabelledAction -> checkLabelledAction(type, value)
    }

    private fun checkLabelledAction(type: PropType.LabelledAction, value: JsonElement): Pair<String, String>? {
        val obj = value as? JsonObject ?: return Codes.INVALID_PROP_TYPE to "expected {label, action}."
        if (!obj.keys.all { it == "label" || it == "action" }) {
            return Codes.INVALID_PROP_TYPE to "only label and action are allowed."
        }
        val label = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return Codes.INVALID_PROP_TYPE to "label must be a string."
        if (label.isBlank() || label.length > type.maxLabelLength) {
            return Codes.PROP_OUT_OF_RANGE to "label must be 1–${type.maxLabelLength} characters."
        }
        val action = obj["action"] as? JsonObject ?: return Codes.INVALID_PROP_TYPE to "action must be {action, args}."
        if (!action.keys.all { it == "action" || it == "args" }) {
            return Codes.INVALID_PROP_TYPE to "action has only action and args."
        }
        val name = action["action"] as? JsonPrimitive
        if (name == null || !name.isString) return Codes.INVALID_PROP_TYPE to "action.action must be a string."
        val args = action["args"]
        if (args != null && args !is JsonObject) return Codes.INVALID_PROP_TYPE to "action.args must be an object."
        return null
    }

    fun hint(prop: PropDescriptor): String = when (val type = prop.type) {
        PropType.Bool -> "Use true or false."
        is PropType.IntRange -> "Use an integer from ${type.min} to ${type.max}."
        is PropType.Enum -> "Use one of: ${type.values.joinToString()}."
        is PropType.Text -> "Use a string of at most ${type.maxLength} characters."
        is PropType.LabelledAction -> "Use {\"label\": \"...\", \"action\": {\"action\": \"navigate\", \"args\": {...}}}."
    }
}
