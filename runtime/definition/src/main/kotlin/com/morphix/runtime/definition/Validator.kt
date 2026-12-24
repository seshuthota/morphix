package com.morphix.runtime.definition

import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.ParamCapability
import com.morphix.core.api.Query
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.RowType
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Static limits (plan §4.1). */
object Limits {
    const val MAX_SCREENS = 20
    const val MAX_NODES_PER_SCREEN = 40
    const val MAX_DEPTH = 4
    const val MAX_DATA_SOURCES = 30

    /** The row at the top scrolls, so this only keeps a definition from growing without end. */
    const val MAX_TABS = 12
    const val MAX_TAB_LABEL = 20
    const val MAX_SCREEN_TITLE = 60
    const val MAX_KEYWORDS = 50
    const val MAX_KEYWORD_LENGTH = 60
    const val MAX_BLOCKED_CHANNELS = 100
    const val MAX_MIN_DURATION_SEC = 86_400L
    const val MAX_PATCH_OPS = 50
    const val MAX_COLLECTION_TYPES = 20
    const val MAX_COLLECTION_FIELDS = 30
    const val MAX_COLLECTION_NAME = 60
    const val MAX_ENUM_VALUES = 30
    const val MAX_SCREEN_PARAMS = 10
    const val MAX_WORKFLOWS = 20
    const val MAX_WORKFLOW_ACTIONS = 5
    const val MAX_WORKFLOW_CONDITIONS = 10
    const val MAX_WORKFLOW_NAME = 60
    const val MAX_MODES = 10
}

/** Identifier syntax for screens, nodes, tabs, data sources, collection types and fields. */
val ID_PATTERN: Regex = Regex("^[a-zA-Z][a-zA-Z0-9_-]{0,39}$")

private val SEED_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

/**
 * The two channels of a validation run. Errors block a commit; warnings are advice an agent or the
 * user can follow up on, and a definition with warnings is still committed.
 */
data class ValidationReport(val errors: List<DefinitionError> = emptyList(), val warnings: List<DefinitionError> = emptyList()) {
    val isValid: Boolean get() = errors.isEmpty()
}

/**
 * Static validation of a whole definition (plan §4.5). The order is structural → referential →
 * semantic; every problem is reported, not just the first, so an agent can fix them in one turn.
 */
object ExperienceValidator {
    private const val MAX_COUNT = 100

    fun check(experience: Experience, catalog: CapabilityCatalog = CapabilityCatalog.Default): ValidationReport {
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

    fun validate(experience: Experience, catalog: CapabilityCatalog = CapabilityCatalog.Default): List<DefinitionError> =
        check(experience, catalog).errors

    // -----------------------------------------------------------------------------------------
    // Structural

    private fun structural(e: Experience, add: Add) {
        if (e.schemaVersion != SCHEMA_VERSION) {
            add(
                Codes.SCHEMA_UNSUPPORTED,
                "schemaVersion",
                "schemaVersion ${e.schemaVersion} is not $SCHEMA_VERSION.",
                "Write schemaVersion $SCHEMA_VERSION."
            )
        }
        if (e.screens.size > Limits.MAX_SCREENS) {
            add(Codes.LIMIT_EXCEEDED, "screens", "${e.screens.size} screens; the limit is ${Limits.MAX_SCREENS}.", "Remove a screen.")
        }
        if (e.dataSources.size > Limits.MAX_DATA_SOURCES) {
            add(
                Codes.LIMIT_EXCEEDED,
                "dataSources",
                "${e.dataSources.size} data sources; the limit is ${Limits.MAX_DATA_SOURCES}.",
                "Remove unused data sources."
            )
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
            add(
                Codes.INVALID_VALUE,
                "contentRules.blockedKeywords",
                "Blocked keywords must be 1–${Limits.MAX_KEYWORD_LENGTH} characters.",
                "Remove blank or very long terms."
            )
        }
        if (rules.blockedChannels.size > Limits.MAX_BLOCKED_CHANNELS) {
            add(
                Codes.LIMIT_EXCEEDED,
                "contentRules.blockedChannels",
                "Too many blocked channels.",
                "Keep at most ${Limits.MAX_BLOCKED_CHANNELS}."
            )
        }
        if (rules.blockedChannels.any { it.isBlank() }) {
            add(
                Codes.INVALID_VALUE,
                "contentRules.blockedChannels",
                "Blocked channel ids must not be blank.",
                "Use channel ids such as UC..."
            )
        }
        rules.minDurationSec?.let {
            if (it < 0 || it > Limits.MAX_MIN_DURATION_SEC) {
                add(
                    Codes.INVALID_VALUE,
                    "contentRules.minDurationSec",
                    "minDurationSec must be 0–${Limits.MAX_MIN_DURATION_SEC}.",
                    "Use a number of seconds, or null."
                )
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
                add(
                    Codes.INVALID_VALUE,
                    tab.id,
                    "Tab label must be 1–${Limits.MAX_TAB_LABEL} characters.",
                    "Use a short label such as 'Home'."
                )
            }
        }

        // Collection types
        if (e.collectionTypes.size > Limits.MAX_COLLECTION_TYPES) {
            add(
                Codes.LIMIT_EXCEEDED,
                "collectionTypes",
                "${e.collectionTypes.size} collection types; the limit is ${Limits.MAX_COLLECTION_TYPES}.",
                "Remove a type."
            )
        }
        duplicates(e.collectionTypes.map { it.id }).forEach {
            add(Codes.DUPLICATE_ID, it, "Collection type id '$it' is used more than once.", "Give every type a unique id.")
        }
        e.collectionTypes.forEach { type -> checkCollectionType(type, add) }

        // Video screen
        checkVideoScreen(e.videoScreen, add)

        // Workflows
        if (e.workflows.size > Limits.MAX_WORKFLOWS) {
            add(
                Codes.LIMIT_EXCEEDED,
                "workflows",
                "${e.workflows.size} workflows; the limit is ${Limits.MAX_WORKFLOWS}.",
                "Remove a workflow."
            )
        }
        duplicates(e.workflows.map { it.id }).forEach {
            add(Codes.DUPLICATE_ID, it, "Workflow id '$it' is used more than once.", "Give every workflow a unique id.")
        }
        e.workflows.forEach { workflow -> checkWorkflowShape(workflow, add) }
        checkModes(e, add)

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
                add(
                    Codes.INVALID_VALUE,
                    screen.id,
                    "Screen title must be 1–${Limits.MAX_SCREEN_TITLE} characters.",
                    "Give the screen a short title."
                )
            }
            checkScreenParams(screen, add)
            val nodes = screen.root.allNodes()
            if (nodes.size > Limits.MAX_NODES_PER_SCREEN) {
                add(
                    Codes.LIMIT_EXCEEDED,
                    screen.id,
                    "Screen has ${nodes.size} nodes; the limit is ${Limits.MAX_NODES_PER_SCREEN}.",
                    "Remove nodes or split the screen."
                )
            }
            screen.root.walk { node, depth, ancestors ->
                if (depth == Limits.MAX_DEPTH + 1) {
                    add(Codes.LIMIT_EXCEEDED, node.id, "Node is nested $depth deep; the limit is ${Limits.MAX_DEPTH}.", "Flatten the tree.")
                }
                checkId(node.id, "node", add)
                when (node) {
                    is Node.Container -> checkContainer(node, isRoot = depth == 1, hasAncestors = ancestors.isNotEmpty(), add)
                    is Node.Component -> checkComponent(node, add)
                }
            }
        }
    }

    private fun checkScreenParams(screen: Screen, add: Add) {
        if (screen.params.size > Limits.MAX_SCREEN_PARAMS) {
            add(
                Codes.LIMIT_EXCEEDED,
                screen.id,
                "Screen has ${screen.params.size} params; the limit is ${Limits.MAX_SCREEN_PARAMS}.",
                "Remove a param."
            )
        }
        duplicates(screen.params.map { it.name }).forEach {
            add(
                Codes.DUPLICATE_ID,
                "$screen.id.$it",
                "Param '$it' is declared more than once on screen '${screen.id}'.",
                "Keep one declaration per param."
            )
        }
        screen.params.forEach { param ->
            if (!ID_PATTERN.matches(param.name)) {
                add(
                    Codes.INVALID_SCREEN_PARAM,
                    param.name.ifEmpty {
                        "(empty)"
                    },
                    "'${param.name}' is not a valid param name.",
                    "Use a letter then up to 39 letters, digits, '_' or '-'."
                )
            }
            if (param.required && param.default != null) {
                add(
                    Codes.INVALID_SCREEN_PARAM,
                    param.name,
                    "Required param '${param.name}' has a default.",
                    "Only an optional param can have a default; make it optional or remove the default."
                )
            }
            if ((param.default?.length ?: 0) > 200) {
                add(
                    Codes.INVALID_SCREEN_PARAM,
                    param.name,
                    "Param '${param.name}' default is longer than 200 characters.",
                    "Use a shorter default."
                )
            }
        }
    }

    private fun checkCollectionType(type: CollectionType, add: Add) {
        checkId(type.id, "collection type", add)
        if (type.name.isBlank() || type.name.length > Limits.MAX_COLLECTION_NAME) {
            add(
                Codes.INVALID_COLLECTION_TYPE,
                type.id,
                "Collection type name must be 1–${Limits.MAX_COLLECTION_NAME} characters.",
                "Give the type a short name."
            )
        }
        if (type.fields.size > Limits.MAX_COLLECTION_FIELDS) {
            add(
                Codes.LIMIT_EXCEEDED,
                type.id,
                "Collection type has ${type.fields.size} fields; the limit is ${Limits.MAX_COLLECTION_FIELDS}.",
                "Remove a field."
            )
        }
        duplicates(type.fields.map { it.key }).forEach {
            add(Codes.DUPLICATE_ID, "${type.id}.$it", "Field key '$it' is used more than once.", "Give every field a unique key.")
        }
        type.fields.forEach { field ->
            if (!ID_PATTERN.matches(field.key)) {
                add(
                    Codes.INVALID_COLLECTION_TYPE,
                    field.key,
                    "'${field.key}' is not a valid field key.",
                    "Use a letter then up to 39 letters, digits, '_' or '-'."
                )
            }
            when {
                field.type == CollectionFieldType.Enum && field.values.isEmpty() ->
                    add(
                        Codes.INVALID_COLLECTION_TYPE,
                        "${type.id}.${field.key}",
                        "Enum field '${field.key}' needs values.",
                        "List the allowed values."
                    )

                field.type != CollectionFieldType.Enum && field.values.isNotEmpty() ->
                    add(
                        Codes.INVALID_COLLECTION_TYPE,
                        "${type.id}.${field.key}",
                        "Only an enum field has values.",
                        "Remove values or use type enum."
                    )

                field.values.size > Limits.MAX_ENUM_VALUES ->
                    add(
                        Codes.LIMIT_EXCEEDED,
                        "${type.id}.${field.key}",
                        "Enum field has ${field.values.size} values; the limit is ${Limits.MAX_ENUM_VALUES}.",
                        "Use fewer values."
                    )

                field.values.any { it.isBlank() || it.length > 60 } ->
                    add(
                        Codes.INVALID_COLLECTION_TYPE,
                        "${type.id}.${field.key}",
                        "Enum values must be 1–60 characters.",
                        "Fix the blank or long value."
                    )

                duplicates(field.values).isNotEmpty() ->
                    add(
                        Codes.INVALID_COLLECTION_TYPE,
                        "${type.id}.${field.key}",
                        "Enum values must be unique.",
                        "Remove the duplicate value."
                    )
            }
        }
    }

    private fun checkModes(e: Experience, add: Add) {
        if (e.modes.size > Limits.MAX_MODES) {
            add(Codes.LIMIT_EXCEEDED, "modes", "${e.modes.size} modes; the limit is ${Limits.MAX_MODES}.", "Remove a mode.")
        }
        duplicates(e.modes.map { it.id }).forEach {
            add(Codes.DUPLICATE_ID, it, "Mode id '$it' is used more than once.", "Give every mode its own id.")
        }
        val nodes = e.allNodes().map { it.id }.toSet()
        val roots = e.screens.map { it.root.id }.toSet()
        e.modes.forEach { mode ->
            fun bad(message: String, hint: String) = add(Codes.INVALID_MODE, mode.id, message, hint)
            checkId(mode.id, "mode", add)
            if (mode.name.isBlank() || mode.name.length > Limits.MAX_WORKFLOW_NAME) {
                bad("A mode name must be 1–${Limits.MAX_WORKFLOW_NAME} characters.", "Give the mode a short name.")
            }
            mode.moment.problems().forEach { (message, hint) -> bad(message, hint) }
            if (mode.changesNothing) bad("The mode changes nothing.", "Give it theme, show, hide or settings.")
            val themed = e.theme.withFields(mode.theme)
            if (themed == null || themed.seedColor?.let { !SEED_COLOR.matches(it) } == true) {
                bad("The mode's theme does not decode.", "Use the same fields and values as set_theme.")
            }
            (mode.show + mode.hide).distinct().forEach {
                when (it) {
                    !in nodes -> bad("There is no section or component '$it'.", "Use the id of a section or component on a screen.")
                    in roots -> bad("'$it' is a whole screen.", "Name sections or components inside it.")
                }
            }
            (mode.show intersect mode.hide.toSet()).forEach { bad("'$it' is in both show and hide.", "Keep it in one of them.") }
        }
        // Every mode alone and none at all: a screen that has content must keep some.
        (listOf(null) + e.modes).forEach { mode ->
            e.withSections(listOfNotNull(mode)).screens.zip(e.screens).forEach { (left, full) ->
                if (left.root.components().isEmpty() && full.root.components().isNotEmpty()) {
                    val whenText = if (mode == null) "while no mode holds" else "in the mode '${mode.id}'"
                    add(Codes.INVALID_MODE, mode?.id ?: full.id, "Screen '${full.id}' would be empty $whenText.", "Leave something on it.")
                }
            }
        }
    }

    private fun checkWorkflowShape(workflow: Workflow, add: Add) {
        checkId(workflow.id, "workflow", add)
        if (workflow.name.isBlank() || workflow.name.length > Limits.MAX_WORKFLOW_NAME) {
            add(
                Codes.INVALID_WORKFLOW,
                workflow.id,
                "Workflow name must be 1–${Limits.MAX_WORKFLOW_NAME} characters.",
                "Give the workflow a short name."
            )
        }
        if (workflow.actions.isEmpty()) {
            add(Codes.INVALID_WORKFLOW, workflow.id, "A workflow needs at least one action.", "Add an action.")
        }
        if (workflow.actions.size > Limits.MAX_WORKFLOW_ACTIONS) {
            add(
                Codes.LIMIT_EXCEEDED,
                workflow.id,
                "${workflow.actions.size} actions; the limit is ${Limits.MAX_WORKFLOW_ACTIONS}.",
                "Split the workflow."
            )
        }
        if (workflow.conditions.size > Limits.MAX_WORKFLOW_CONDITIONS) {
            add(
                Codes.LIMIT_EXCEEDED,
                workflow.id,
                "${workflow.conditions.size} conditions; the limit is ${Limits.MAX_WORKFLOW_CONDITIONS}.",
                "Remove a condition."
            )
        }
        workflow.conditions.forEach { condition -> checkCondition(workflow.id, condition, add) }
    }

    private fun checkCondition(workflowId: String, condition: WorkflowCondition, add: Add) {
        when (condition) {
            is WorkflowCondition.InCollectionOfType -> if (condition.type.isBlank()) {
                add(Codes.INVALID_WORKFLOW, workflowId, "inCollectionOfType needs a type.", "Name a declared collection type.")
            }

            is WorkflowCondition.InCollection -> if (condition.collectionId.isBlank()) {
                add(Codes.INVALID_WORKFLOW, workflowId, "inCollection needs a collectionId.", "Use a real collection id.")
            }

            is WorkflowCondition.FieldEquals -> {
                if (condition.key.isBlank() || condition.value.isBlank()) {
                    add(Codes.INVALID_WORKFLOW, workflowId, "fieldEquals needs a key and a value.", "Fill both in.")
                }
            }

            is WorkflowCondition.SettingEnabled -> if (condition.key !in WorkflowSettingsKeys.all) {
                add(
                    Codes.UNKNOWN_SETTING,
                    workflowId,
                    "Unknown setting '${condition.key}'.",
                    "Use one of: ${WorkflowSettingsKeys.all.joinToString()}."
                )
            }

            is WorkflowCondition.CountAtLeast -> if (condition.count !in 1..MAX_COUNT) {
                add(Codes.INVALID_WORKFLOW, workflowId, "countAtLeast must be 1–$MAX_COUNT.", "\"More than 3 times\" is count 4.")
            }

            is WorkflowCondition.WatchStateIs, is WorkflowCondition.ChangeIs -> Unit

            WorkflowCondition.NotInAnyCollection -> Unit

            is WorkflowCondition.During -> condition.moment.problems().forEach { (message, hint) ->
                add(Codes.INVALID_WORKFLOW, workflowId, "moment: $message", hint)
            }

            is WorkflowCondition.VideoMatches -> {
                if (condition.match.isEmpty) {
                    add(
                        Codes.INVALID_WORKFLOW,
                        workflowId,
                        "videoMatches fits every video.",
                        "Give match.about, channels, channelSet, a length or an age."
                    )
                }
                condition.match.problems().forEach { (message, hint) ->
                    add(Codes.INVALID_WORKFLOW, workflowId, "videoMatches: $message", hint)
                }
            }
        }
    }

    private fun checkVideoScreen(spec: VideoScreenSpec, add: Add) {
        if (spec.sections.isEmpty()) {
            add(
                Codes.INVALID_VIDEO_SCREEN,
                "videoScreen.sections",
                "The video screen needs at least one section.",
                "Keep player and at least one more."
            )
        }
        if (VideoSection.Player !in spec.sections) {
            add(
                Codes.MISSING_PLAYER_SECTION,
                "videoScreen.sections",
                "The video screen needs the player section.",
                "Add player to sections."
            )
        }
        duplicates(spec.sections.map { it.name.lowercase() }).forEach {
            add(Codes.DUPLICATE_ID, "videoScreen.sections", "Section '$it' is listed more than once.", "Keep one entry per section.")
        }
        val speed = spec.player.defaultSpeed
        if (speed < 0.25f || speed > 3f) {
            add(Codes.INVALID_VALUE, "videoScreen.player.defaultSpeed", "defaultSpeed must be 0.25–3.", "Use a speed such as 1.0 or 1.5.")
        }
        val seek = spec.player.doubleTapSeekSec
        if (seek !in 5..60) {
            add(Codes.INVALID_VALUE, "videoScreen.player.doubleTapSeekSec", "doubleTapSeekSec must be 5–60.", "Use a number of seconds.")
        }
        val hold = spec.player.holdSpeed
        if (hold != 0f && hold !in 1.25f..3f) {
            add(Codes.INVALID_VALUE, "videoScreen.player.holdSpeed", "holdSpeed must be 1.25–3, or 0 for off.", "Use a speed such as 2.")
        }
    }

    private fun checkContainer(node: Node.Container, isRoot: Boolean, hasAncestors: Boolean, add: Add) {
        val descriptor = ComponentRegistry.container(node.kind)
        val title = node.title
        if (title != null && !descriptor.acceptsTitle) {
            add(
                Codes.INVALID_CONTAINER,
                node.id,
                "A ${node.kind.name.lowercase()} has no title.",
                "Wrap the children in a section to give them a title."
            )
        }
        if (descriptor.requiresTitle && (title.isNullOrBlank() || title.length > ComponentRegistry.MAX_SECTION_TITLE)) {
            add(
                Codes.INVALID_CONTAINER,
                node.id,
                "A section needs a title of 1–${ComponentRegistry.MAX_SECTION_TITLE} characters.",
                "Set title on the section."
            )
        }
        val columns = node.columns
        if (columns != null && !descriptor.acceptsColumns) {
            add(Codes.INVALID_CONTAINER, node.id, "Only a grid has columns.", "Remove columns or use kind grid.")
        }
        if (descriptor.acceptsColumns && (columns == null || columns !in 1..4)) {
            add(Codes.INVALID_CONTAINER, node.id, "A grid needs columns between 1 and 4.", "Set columns to 2.")
        }
        if (descriptor.rootOnly && !isRoot) {
            add(Codes.TABS_NOT_ROOT, node.id, "A tabs container is only legal as a screen root.", "Move the sections into a column.")
        }
        if (descriptor.rootOnly && hasAncestors) {
            add(Codes.TABS_NOT_ROOT, node.id, "A tabs container cannot be nested.", "Use one tabs container as the screen root.")
        }
        if (descriptor.childrenAreSections) {
            if (node.children.size !in descriptor.minChildren..descriptor.maxChildren) {
                add(
                    Codes.INVALID_TABS,
                    node.id,
                    "A tabs container needs ${descriptor.minChildren}–${descriptor.maxChildren} sections, not ${node.children.size}.",
                    "Add or remove a section."
                )
            }
            node.children.filterNot { it is Node.Container && it.kind == ContainerKind.Section }.forEach {
                add(Codes.INVALID_TABS, it.id, "A tabs child must be a section.", "Use kind section with a title.")
            }
        }
    }

    private fun checkComponent(node: Node.Component, add: Add) {
        val descriptor = ComponentRegistry.component(node.component)
        if (descriptor == null) {
            add(
                Codes.UNKNOWN_COMPONENT,
                node.id,
                "Unknown component '${node.component}'.",
                "Use one of: ${ComponentRegistry.components.joinToString {
                    it.name
                }}."
            )
            return
        }
        node.props.forEach { (name, value) ->
            val prop = descriptor.prop(name)
            if (prop == null) {
                add(
                    Codes.UNKNOWN_PROP,
                    node.id,
                    "${descriptor.name} has no prop '$name'.",
                    "Props: ${descriptor.props.joinToString {
                        it.name
                    }}."
                )
            } else {
                PropChecks.check(prop.type, value)?.let { (code, message) ->
                    add(code, node.id, "Prop '$name': $message", PropChecks.hint(prop))
                }
            }
        }
        descriptor.requiredProps.filterNot { it in node.props }.forEach {
            add(Codes.MISSING_PROP, node.id, "${descriptor.name} needs the '$it' prop.", "Add props.$it.")
        }
        if (node.data != null && descriptor.rowTypes.isEmpty()) {
            add(Codes.UNEXPECTED_DATA, node.id, "${descriptor.name} does not take data.", "Remove data.")
        }
        if (node.onItemClick != null && !descriptor.itemClick) {
            add(Codes.UNEXPECTED_ITEM_CLICK, node.id, "${descriptor.name} has no items to tap.", "Remove onItemClick.")
        }
        if (node.itemActions.isNotEmpty() && !descriptor.itemActions) {
            add(Codes.UNEXPECTED_ITEM_ACTION, node.id, "${descriptor.name} has no item overflow menu.", "Remove itemActions.")
        }
        if (node.itemActions.size > ComponentRegistry.MAX_ITEM_ACTIONS) {
            add(
                Codes.LIMIT_EXCEEDED,
                node.id,
                "${node.itemActions.size} item actions; the limit is ${ComponentRegistry.MAX_ITEM_ACTIONS}.",
                "Keep at most three."
            )
        }
        node.itemActions.forEach { item ->
            if (item.label.isBlank() || item.label.length > ComponentRegistry.MAX_ACTION_LABEL) {
                add(
                    Codes.INVALID_ITEM_ACTION,
                    node.id,
                    "Item action label must be 1–${ComponentRegistry.MAX_ACTION_LABEL} characters.",
                    "Use a short label."
                )
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Referential

    private fun referential(e: Experience, catalog: CapabilityCatalog, add: Add) {
        val screenIds = e.screens.map { it.id }.toSet()

        // Each data source is validated as the runtime will observe it: after the content rules.
        e.dataSources.forEach { (name, spec) ->
            val resolved = spec.forValidation()
            if (resolved == null) {
                add(
                    Codes.INVALID_QUERY,
                    name,
                    "Data source '$name' has a param that is neither a string nor a {\"ref\": ...} object.",
                    "Write a literal string or a screen.param reference."
                )
            } else {
                val effective = e.contentRules.applyTo(resolved)
                QueryValidator.validate(effective, catalog).forEach { problem ->
                    add(
                        Codes.INVALID_QUERY,
                        name,
                        "Data source '$name' ${problem.field}: ${problem.message} (${problem.code})",
                        problem.hint
                    )
                }
                validateCollectionTypeParam(spec, e, name, add)
            }
        }

        e.navigation.tabs.forEach { tab -> checkScreenRef(tab.screen, tab.id, screenIds, add) }
        checkScreenRef(e.navigation.startScreen, "navigation.startScreen", screenIds, add)

        e.workflows.forEach { workflow -> checkWorkflowReferential(workflow, e, catalog, add) }

        e.screens.forEach { screen ->
            val declared = screen.params.map { it.name }.toSet()
            screen.root.components().forEach { node ->
                val descriptor = ComponentRegistry.component(node.component) ?: return@forEach
                val dataName = node.data
                if (descriptor.requiresData && dataName == null) {
                    add(Codes.MISSING_DATA_SOURCE, node.id, "${descriptor.name} needs a data source.", "Set data to a name in dataSources.")
                }
                val itemRefs = descriptor.itemRefs.toMutableSet()
                if (dataName != null && descriptor.rowTypes.isNotEmpty()) {
                    val spec = e.dataSources[dataName]
                    if (spec == null) {
                        add(
                            Codes.UNKNOWN_DATA_SOURCE,
                            node.id,
                            "Data source '$dataName' does not exist.",
                            "Add it with set_data_source or use one of: ${e.dataSources.keys.joinToString()}."
                        )
                    } else {
                        val produced = catalog.source(spec.source)?.rowTypes.orEmpty().toSet()
                        if (produced.isNotEmpty() && produced.intersect(descriptor.rowTypes).isEmpty()) {
                            add(
                                Codes.ROW_TYPE_MISMATCH,
                                node.id,
                                "${descriptor.name} shows ${descriptor.rowTypes.names()} but '$dataName' (${spec.source}) returns ${produced.names()}.",
                                "Bind a source that returns ${descriptor.rowTypes.names()}."
                            )
                        }
                        checkQueryRefs(spec, screen, declared, dataName, add)
                        if (node.component == ComponentNames.COLLECTION_PROGRESS && spec.source != Sources.COLLECTION) {
                            add(
                                Codes.WRONG_DATA_SOURCE,
                                node.id,
                                "CollectionProgress needs a collection source, but '$dataName' is '${spec.source}'.",
                                "Bind a data source whose source is collection."
                            )
                        }
                        if (node.component == ComponentNames.VIDEO_LIST && VideoListSpec.of(node).noteField != null &&
                            spec.source != Sources.COLLECTION
                        ) {
                            add(
                                Codes.WRONG_DATA_SOURCE,
                                node.id,
                                "noteField edits a collection item's field, but '$dataName' is '${spec.source}'.",
                                "Bind a collection source, or set noteField to \"\"."
                            )
                        }
                        if (node.component == ComponentNames.STAT && StatSpec.of(node).measure != StatMeasure.Count &&
                            spec.source != Sources.WATCH_DAYS
                        ) {
                            add(
                                Codes.WRONG_DATA_SOURCE,
                                node.id,
                                "Stat measures watch time and streaks from days, but '$dataName' is '${spec.source}'.",
                                "Bind a ${Sources.WATCH_DAYS} source with the same filters, or use measure count."
                            )
                        }
                        if (spec.source == Sources.COLLECTION ||
                            spec.source == Sources.COLLECTION_CHANNELS
                        ) {
                            itemRefs += Refs.ITEM_COLLECTION_ID
                        }
                    }
                }
                val paramRefs = declared.map { "${ScreenParamRefs.PREFIX}$it" }.toSet()
                val refs = itemRefs + paramRefs
                node.onItemClick?.let { spec -> checkAction(spec, node.id, refs, e, catalog, add) }
                node.itemActions.forEach { item -> checkAction(item.action, node.id, refs, e, catalog, add) }
                emptyAndButtonActions(node, paramRefs, e, catalog, add)
                val writes = when (node.component) {
                    ComponentNames.SEARCH_BAR -> SearchBarSpec.of(node).writes
                    ComponentNames.FILTER_CHIPS -> FilterChipsSpec.of(node).writes
                    else -> null
                }
                val showWhen = if (node.component == ComponentNames.FILTER_CHIPS) FilterChipsSpec.of(node).showWhen else null
                if (showWhen != null && (screen.param(showWhen.first) == null || showWhen.second.isEmpty())) {
                    add(
                        Codes.UNKNOWN_SCREEN_PARAM,
                        node.id,
                        "showWhen must name a param of screen '${screen.id}' and its values.",
                        "Write it as \"param=value|value\"."
                    )
                }
                writes?.let { name ->
                    val label = node.component
                    val param = screen.param(name)
                    when {
                        param == null -> add(
                            Codes.UNKNOWN_SCREEN_PARAM,
                            node.id,
                            "$label writes '$name', but screen '${screen.id}' has no such param.",
                            "Declare params.$name on the screen."
                        )

                        param.required -> add(
                            Codes.INVALID_SCREEN_PARAM,
                            node.id,
                            "$label writes required param '$name'.",
                            "Make the param optional."
                        )

                        param.default == null -> add(
                            Codes.INVALID_SCREEN_PARAM,
                            node.id,
                            "$label writes '$name', which has no default.",
                            "Give params.$name a default (an empty string shows all rows)."
                        )
                    }
                }
            }
        }
    }

    private fun checkWorkflowReferential(workflow: Workflow, e: Experience, catalog: CapabilityCatalog, add: Add) {
        val event = catalog.events.firstOrNull { it.name == workflow.trigger.event }
        if (event == null) {
            add(
                Codes.UNKNOWN_EVENT,
                workflow.id,
                "Unknown event '${workflow.trigger.event}'.",
                "Use one of: ${catalog.events.joinToString { it.name }}."
            )
            return
        }
        workflow.conditions.forEach { condition ->
            if (condition is WorkflowCondition.InCollectionOfType && e.collectionType(condition.type) == null) {
                add(
                    Codes.UNKNOWN_COLLECTION_TYPE,
                    workflow.id,
                    "Collection type '${condition.type}' is not declared.",
                    "Declare it in collectionTypes or use one of: ${e.collectionTypes.joinToString { it.id }}."
                )
            }
            if (condition is WorkflowCondition.VideoMatches && event.payload.none { it.name == "videoId" }) {
                add(
                    Codes.INVALID_WORKFLOW,
                    workflow.id,
                    "'${event.name}' has no video for videoMatches to look at.",
                    "Use an event with a videoId, such as playback.started."
                )
            }
            if (condition is WorkflowCondition.CountAtLeast && event.payload.none { it.name == "count" }) {
                add(Codes.INVALID_WORKFLOW, workflow.id, "'${event.name}' counts nothing for countAtLeast.", "Use trigger video.skipped.")
            }
            if (condition is WorkflowCondition.ChangeIs && event.name != WorkflowActionEvents.COLLECTION_CHANGED) {
                add(
                    Codes.INVALID_WORKFLOW,
                    workflow.id,
                    "changeIs only works with $WorkflowActionEvents.COLLECTION_CHANGED, not '${event.name}'.",
                    "Use trigger $WorkflowActionEvents.COLLECTION_CHANGED or remove the condition."
                )
            }
            if (condition is WorkflowCondition.FieldEquals) {
                e.collectionTypes.singleOrNull()?.let { type -> checkKnownField(type, condition.key, condition.value, workflow.id, add) }
            }
        }
        // The user may finish a video by opening another one, which must not be replaced.
        val plays = workflow.actions.firstOrNull { "playback.started" in WorkflowActionEvents.byAction[it.action].orEmpty() }
        if (event.name == "video.finished" && plays != null) {
            add(
                Codes.INVALID_WORKFLOW,
                workflow.id,
                "'${plays.action}' on video.finished would interrupt the video the user went on to.",
                "Use playback.completed, which is the very end, for what plays next."
            )
        }
        if (event.name == "part.finished" && plays != null && plays.action != "playNextInCollection") {
            add(
                Codes.INVALID_WORKFLOW,
                workflow.id,
                "'${plays.action}' on part.finished would interrupt the video. Only playNextInCollection may.",
                "Use playNextInCollection, which runs only while that video is still playing."
            )
        }
        val refs = event.payload.map { "event.${it.name}" }.toSet()
        workflow.actions.forEach { action -> checkAction(action, workflow.id, refs, e, catalog, add) }
        val emitted = workflow.actions.flatMap { WorkflowActionEvents.byAction[it.action].orEmpty() }.toSet()
        if (emitted == setOf(workflow.trigger.event) && !changesOtherCollections(workflow)) {
            add(
                Codes.WORKFLOW_SELF_TRIGGER,
                workflow.id,
                "These actions only re-emit '${workflow.trigger.event}', so the workflow would loop.",
                "Trigger on a different event or add an action that changes state."
            )
        }
    }

    /** "Added to A, so add it to B" re-emits its own trigger, but for a collection it does not listen to. */
    private fun changesOtherCollections(workflow: Workflow): Boolean {
        val watched = workflow.conditions.filterIsInstance<WorkflowCondition.InCollection>().map { it.collectionId }
        return workflow.trigger.event == WorkflowActionEvents.COLLECTION_CHANGED && watched.isNotEmpty() && workflow.actions.all { action ->
            val target = (action.args["collectionId"] as? JsonPrimitive)?.contentOrNull
            WorkflowActionEvents.COLLECTION_CHANGED !in WorkflowActionEvents.byAction[action.action].orEmpty() ||
                (target != null && target !in watched)
        }
    }

    private fun validateCollectionTypeParam(spec: QuerySpec, e: Experience, name: String, add: Add) {
        if (spec.source != Sources.COLLECTIONS) return
        val type = (spec.params["type"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return
        if (e.collectionType(type) == null) {
            add(
                Codes.UNKNOWN_COLLECTION_TYPE,
                name,
                "Collection type '$type' is not declared.",
                "Declare it in collectionTypes or use one of: ${e.collectionTypes.joinToString { it.id }}."
            )
        }
    }

    private fun checkQueryRefs(spec: QuerySpec, screen: Screen, declared: Set<String>, dataName: String, add: Add) {
        spec.refs().forEach { (param, ref) ->
            val name = ScreenParamRefs.name(ref)
            when {
                name == null -> add(
                    Codes.UNKNOWN_REF,
                    dataName,
                    "Data source param '$param' references '$ref'; only screen.param.* is available here.",
                    "Use {\"ref\": \"screen.param.<name>\"}."
                )

                name !in declared -> add(
                    Codes.UNKNOWN_SCREEN_PARAM,
                    dataName,
                    "Screen '${screen.id}' binds '$dataName' which uses screen.param.$name, but the screen does not declare it.",
                    "Declare the param on the screen or use another data source."
                )
            }
        }
    }

    /** Button and EmptyHint carry actions inside props, not in `onItemClick`. */
    private fun emptyAndButtonActions(node: Node.Component, refs: Set<String>, e: Experience, catalog: CapabilityCatalog, add: Add) {
        when (node.component) {
            ComponentNames.VIDEO_LIST ->
                VideoListSpec.of(node).emptyAction?.let { checkAction(it.action, node.id, refs, e, catalog, add) }

            ComponentNames.BUTTON ->
                ButtonSpec.of(node).action?.let { checkAction(it, node.id, refs, e, catalog, add) }

            ComponentNames.EMPTY_HINT ->
                EmptyHintSpec.of(node).action?.let { checkAction(it.action, node.id, refs, e, catalog, add) }
        }
    }

    private fun checkScreenRef(screen: String, target: String, screenIds: Set<String>, add: Add) {
        if (NativeScreens.isNative(screen) || screen in screenIds) return
        if (screen.startsWith(NativeScreens.PREFIX)) {
            add(
                Codes.UNKNOWN_NATIVE_SCREEN,
                target,
                "'$screen' is not a native screen.",
                "Native screens: ${NativeScreens.all.joinToString()}."
            )
        } else {
            add(
                Codes.UNKNOWN_SCREEN,
                target,
                "Screen '$screen' does not exist.",
                "Use a screen id (${screenIds.joinToString()}) or a native screen."
            )
        }
    }

    /** Checks an action against the core catalog. [refs] are the item and screen-param refs here. */
    internal fun checkAction(
        spec: ActionSpec,
        target: String,
        refs: Set<String>,
        experience: Experience,
        catalog: CapabilityCatalog,
        add: Add
    ) {
        val capability = catalog.action(spec.action)
        if (capability == null) {
            add(
                Codes.UNKNOWN_ACTION,
                target,
                "Unknown action '${spec.action}'.",
                "Use one of: ${catalog.actions.joinToString {
                    it.name
                }}."
            )
            return
        }
        val params = capability.params
        spec.args.keys.filter { key -> params.none { it.name == key } }.forEach { key ->
            add(
                Codes.UNKNOWN_ARG,
                target,
                "Action '${spec.action}' has no argument '$key'.",
                "Arguments: ${params.joinToString { it.name }.ifEmpty { "none" }}."
            )
        }
        params.filter { it.required && it.name !in spec.args }.forEach { param ->
            add(Codes.MISSING_ARG, target, "Action '${spec.action}' needs '${param.name}'.", "Add args.${param.name}.")
        }
        if (spec.action == "navigate") {
            checkNavigate(spec, target, refs, experience, add)
            return
        }
        spec.args.forEach { (key, value) ->
            val param = params.firstOrNull { it.name == key } ?: return@forEach
            checkArg(param, value, target, refs, add)
        }
        checkCollectionTypedArgs(spec, target, experience, add)
    }

    /** `collection.create` and `item.setField` name collection types and typed fields. */
    private fun checkCollectionTypedArgs(spec: ActionSpec, target: String, experience: Experience, add: Add) {
        if (spec.action == "collection.create") {
            val type = (spec.args["collectionType"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return
            if (experience.collectionType(type) == null) {
                add(
                    Codes.UNKNOWN_COLLECTION_TYPE,
                    target,
                    "Collection type '$type' is not declared.",
                    "Declare it in collectionTypes or use one of: ${experience.collectionTypes.joinToString { it.id }}."
                )
            }
            return
        }
        if (spec.action != "item.setField") return
        // The type is statically known only when the definition declares exactly one.
        val type = experience.collectionTypes.singleOrNull() ?: return
        val key = (spec.args["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return
        val value = (spec.args["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return
        checkKnownField(type, key, value, target, add)
    }

    private fun checkKnownField(type: CollectionType, key: String, value: String, target: String, add: Add) {
        val field = type.fields.firstOrNull { it.key == key }
        if (field == null) {
            add(
                Codes.UNKNOWN_COLLECTION_FIELD,
                target,
                "Collection type '${type.id}' has no field '$key'.",
                "Fields: ${type.fields.joinToString { it.key }}."
            )
            return
        }
        val valid = when (field.type) {
            CollectionFieldType.Enum -> value in field.values
            CollectionFieldType.Bool -> value == "true" || value == "false"
            CollectionFieldType.Int -> value.toIntOrNull() != null
            CollectionFieldType.Timestamp -> value.toLongOrNull() != null || runCatching { java.time.Instant.parse(value) }.isSuccess
            CollectionFieldType.Text -> true
        }
        if (!valid) {
            add(
                Codes.INVALID_ARG,
                target,
                "Value '$value' does not fit '${type.id}.$key' (${field.type.name.lowercase()}).",
                if (field.type ==
                    CollectionFieldType.Enum
                ) {
                    "Use one of: ${field.values.joinToString()}."
                } else {
                    "Use a ${field.type.name.lowercase()} value."
                }
            )
        }
    }

    private fun checkArg(param: ParamCapability, value: JsonElement, target: String, refs: Set<String>, add: Add) {
        val ref = refOf(value)
        when {
            ref != null && param.type != "string" ->
                add(Codes.INVALID_ARG, target, "Argument '${param.name}' cannot be a reference.", "Use a literal ${param.type}.")

            ref != null && ref !in refs -> add(
                Codes.UNKNOWN_REF,
                target,
                "Reference '$ref' is not available here.",
                if (refs.isEmpty()) "No refs exist here; use a literal." else "Available refs: ${refs.joinToString()}."
            )

            ref == null && !literalMatches(param, value) ->
                add(Codes.INVALID_ARG, target, "Argument '${param.name}' must be a ${expected(param)}.", "Write a literal ${param.type}.")
        }
    }

    private fun checkNavigate(spec: ActionSpec, target: String, refs: Set<String>, experience: Experience, add: Add) {
        val screenArg = spec.args["screen"]
        val screenRef = refOf(screenArg)
        if (screenArg != null && screenRef != null) {
            add(Codes.INVALID_ARG, target, "navigate.screen must be a literal screen id.", "Write the screen id.")
        }
        val screenValue = (screenArg as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (screenArg != null && screenValue == null) {
            add(Codes.INVALID_ARG, target, "navigate.screen must be a string.", "Write the screen id.")
        }
        val screenIds = experience.screens.map { it.id }.toSet()
        if (screenValue != null) {
            checkScreenRef(screenValue, target, screenIds, add)
        }
        val destinationId = screenValue?.let { id ->
            experience.navigation.tabs.firstOrNull { it.id == id }?.screen ?: id
        }
        val destination = destinationId?.let { experience.screen(it) }
        val paramsArg = spec.args["params"]
        if (paramsArg != null && paramsArg !is JsonObject) {
            add(Codes.INVALID_ARG, target, "navigate.params must be an object.", "Write {\"name\": \"value\"}.")
            return
        }
        val params = paramsArg as? JsonObject ?: JsonObject(emptyMap())
        if (params.isNotEmpty() && destination == null) {
            add(
                Codes.INVALID_ARG,
                target,
                "Only a definition screen with declared params can receive navigate.params.",
                "Point navigate at a screen that declares params, or remove params."
            )
        }
        destination?.let { dest ->
            val declared = dest.params.associateBy { it.name }
            params.keys.filterNot { it in declared }.forEach { key ->
                add(
                    Codes.UNKNOWN_SCREEN_PARAM,
                    target,
                    "Screen '${dest.id}' has no param '$key'.",
                    "Params: ${declared.keys.joinToString().ifEmpty { "none" }}."
                )
            }
            dest.params.filter { it.required && it.name !in params }.forEach { param ->
                add(Codes.MISSING_ARG, target, "navigate to '${dest.id}' needs param '${param.name}'.", "Add params.${param.name}.")
            }
        }
        params.forEach { (key, value) ->
            val ref = refOf(value)
            when {
                ref != null && ref !in refs -> add(
                    Codes.UNKNOWN_REF,
                    target,
                    "Reference '$ref' is not available here.",
                    "Available refs: ${refs.joinToString()}."
                )

                ref == null && (value as? JsonPrimitive)?.takeIf { it.isString } == null ->
                    add(
                        Codes.INVALID_ARG,
                        target,
                        "navigate.params.$key must be a string or a reference.",
                        "Write a literal or {\"ref\": ...}."
                    )
            }
        }
    }

    /** The ref path when [value] is `{"ref": "..."}` and nothing else, else null. */
    fun refOf(value: JsonElement?): String? = refPath(value)

    private fun literalMatches(param: ParamCapability, value: JsonElement): Boolean {
        val primitive = value as? JsonPrimitive ?: return false
        if (primitive is JsonNull) return false
        return when (param.type) {
            "string", "enum" ->
                primitive.isString &&
                    (param.values.isEmpty() || primitive.content in param.values)

            "int" -> !primitive.isString && primitive.intOrNull != null && inRange(param, primitive)

            "number" -> !primitive.isString && primitive.doubleOrNull != null && inRange(param, primitive)

            "long" -> !primitive.isString && primitive.longOrNull != null

            "bool" -> !primitive.isString && primitive.booleanOrNull != null

            else -> false
        }
    }

    private fun inRange(param: ParamCapability, value: JsonPrimitive): Boolean {
        val number = value.doubleOrNull ?: return false
        return number >= (param.min ?: number) && number <= (param.max ?: number)
    }

    private fun expected(param: ParamCapability): String = param.type +
        (if (param.values.isNotEmpty()) " out of ${param.values.joinToString()}" else "") +
        (if (param.min != null || param.max != null) " from ${param.min} to ${param.max}" else "")

    // -----------------------------------------------------------------------------------------
    // Semantic

    private fun semantic(e: Experience, add: Add) {
        val tabs = e.navigation.tabs
        if (tabs.isEmpty()) {
            add(Codes.NO_TABS, "navigation.tabs", "Navigation needs at least one tab.", "Add a tab for the home screen.")
        }
        if (tabs.none { it.screen == e.navigation.startScreen }) {
            add(
                Codes.START_SCREEN_NOT_TAB,
                "navigation.startScreen",
                "Start screen '${e.navigation.startScreen}' is not a tab.",
                "Use the screen of one of the tabs."
            )
        }

        e.screens.forEach { screen ->
            // A tabs screen shows one tab at a time, so each tab may have its own paginating list.
            screen.paginationScopes().forEach { scope ->
                val paginating = mutableListOf<Node.Component>()
                scope.walk { node, _, ancestors ->
                    if (node !is Node.Component) return@walk
                    val layout = node.pagingLayout() ?: return@walk
                    paginating += node
                    val blocked = ancestors.firstOrNull { it.kind == ContainerKind.Row || it.kind == ContainerKind.Grid }
                    if (blocked != null) {
                        add(
                            Codes.PAGINATE_NOT_FLATTENABLE,
                            node.id,
                            "A paginating list cannot sit inside a ${blocked.kind.name.lowercase()} ('${blocked.id}').",
                            "Move it under a column or section, or set paginate false."
                        )
                    }
                    if (layout == ListLayout.Carousel) {
                        add(
                            Codes.PAGINATE_NOT_FLATTENABLE,
                            node.id,
                            "A carousel cannot paginate.",
                            "Use layout list or grid, or set paginate false."
                        )
                    }
                }
                // Lists of different rows over one source load together, so they count as one.
                val together = paginating.map { it.data }.distinct().size <= 1 &&
                    paginating.distinctBy { it.component }.size == paginating.size
                if (!together) {
                    val where = if (scope === screen.root) "Screen '${screen.id}'" else "Tab '${scope.id}' of screen '${screen.id}'"
                    add(
                        Codes.MULTIPLE_PAGINATING,
                        screen.id,
                        "$where has ${paginating.size} paginating lists (${paginating.joinToString { it.id }}).",
                        "Keep paginate true on one list only${if (scope === screen.root) "" else " in this tab"}."
                    )
                }
            }
        }
    }

    /** The parts of a screen that scroll on their own: each tab of a tabs root, else the root. */
    private fun Screen.paginationScopes(): List<Node> {
        val root = root
        return if (root is Node.Container && root.kind == ContainerKind.Tabs) root.children else listOf(root)
    }

    // -----------------------------------------------------------------------------------------
    // Warnings

    /**
     * Advice, not rules: a definition with warnings still commits. Workflows that can trigger each
     * other in a loop (A's actions emit B's trigger, B's emit A's).
     * A warning, not an error: conditions often break the loop, and the runtime stops a chain after
     * each workflow has run once. One warning per cycle, on its first workflow in definition order.
     */
    private fun workflowCycles(e: Experience, warn: Add) {
        val enabled = e.workflows.filter { it.enabled }
        val emits = enabled.associate { workflow ->
            workflow.id to workflow.actions.flatMap { WorkflowActionEvents.byAction[it.action].orEmpty() }.toSet()
        }
        val next = enabled.associate { workflow ->
            workflow.id to enabled.filter { it.trigger.event in emits.getValue(workflow.id) }.map { it.id }
        }
        val reported = mutableSetOf<Set<String>>()
        enabled.forEach { start ->
            // Shortest path from start back to itself through at least one other workflow.
            val queue = ArrayDeque(next.getValue(start.id).filter { it != start.id }.map { listOf(start.id, it) })
            val seen = mutableSetOf(start.id)
            while (queue.isNotEmpty()) {
                val path = queue.removeFirst()
                val last = path.last()
                if (!seen.add(last)) continue
                if (start.id in next.getValue(last)) {
                    if (reported.add(path.toSet())) {
                        warn(
                            Codes.WORKFLOW_CYCLE,
                            start.id,
                            "Workflows ${(path + start.id).joinToString(" → ")} can trigger each other in a loop.",
                            "Each runs at most once per chain. Add a condition or change a trigger if the loop is not intended."
                        )
                    }
                    break
                }
                next.getValue(last).forEach { queue.addLast(path + it) }
            }
        }
    }

    private fun warningPass(e: Experience, warn: Add) {
        workflowCycles(e, warn)
        e.screens.forEach { screen ->
            screen.paginationScopes().forEach { scope ->
                val order = scope.allNodes()
                order.filterIsInstance<Node.Component>().lastOrNull {
                    it.pagingLayout().let { layout -> layout != null && layout != ListLayout.Carousel }
                }?.let { node ->
                    val rest = order.dropWhile { it !== node }.drop(1)
                    val after = rest.filter { it.hasContent() }
                    if (after.isNotEmpty()) {
                        warn(
                            Codes.CONTENT_AFTER_PAGINATING_LIST,
                            node.id,
                            "Content follows the paginating list '${node.id}' (${after.joinToString {
                                it.id
                            }}); it sits below a list that can grow to hundreds of rows.",
                            "Move the paginating list last on the screen."
                        )
                    }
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
            add(
                Codes.INVALID_ID,
                id.ifEmpty {
                    "(empty)"
                },
                "'$id' is not a valid $what id.",
                "Use a letter then up to 39 letters, digits, '_' or '-'."
            )
        }
    }

    private fun duplicates(ids: List<String>): Set<String> = ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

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

        PropType.Action -> checkActionObject(value)

        is PropType.Choices -> checkChoices(type, value)
    }

    private fun checkChoices(type: PropType.Choices, value: JsonElement): Pair<String, String>? {
        val array = value as? kotlinx.serialization.json.JsonArray ?: return Codes.INVALID_PROP_TYPE to "expected [{label, value}, ...]."
        if (array.size !in type.minItems..type.maxItems) {
            return Codes.PROP_OUT_OF_RANGE to "needs ${type.minItems} to ${type.maxItems} options."
        }
        val values = mutableSetOf<String>()
        array.forEach { element ->
            val obj = element as? JsonObject ?: return Codes.INVALID_PROP_TYPE to "each option is {label, value}."
            if (!obj.keys.all { it == "label" || it == "value" }) return Codes.INVALID_PROP_TYPE to "an option has only label and value."
            val label = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return Codes.INVALID_PROP_TYPE to "option label must be a string."
            val choice = (obj["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return Codes.INVALID_PROP_TYPE to "option value must be a string."
            if (label.isBlank() || label.length > type.maxLabelLength) {
                return Codes.PROP_OUT_OF_RANGE to "option label must be 1–${type.maxLabelLength} characters."
            }
            if (choice.length > type.maxValueLength) return Codes.PROP_OUT_OF_RANGE to "option value is longer than ${type.maxValueLength}."
            if (!values.add(choice)) return Codes.PROP_OUT_OF_RANGE to "option value '$choice' appears twice."
        }
        return null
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
        return checkActionObject(action)
    }

    private fun checkActionObject(value: JsonElement): Pair<String, String>? {
        val action = value as? JsonObject ?: return Codes.INVALID_PROP_TYPE to "expected {action, args}."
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
        PropType.Action -> "Use {\"action\": \"navigate\", \"args\": {...}}."
        is PropType.Choices -> "Use ${type.minItems}–${type.maxItems} options like [{\"label\": \"All\", \"value\": \"all\"}]."
    }
}
