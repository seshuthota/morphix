package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DecodeResult
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DefinitionJson
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.JsonSchemaGenerator
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchCodec
import com.morphix.runtime.definition.PatchResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * A change the agent wants to make. It is validated but **not committed**: only the user's Apply
 * turns it into a definition version (plan D9).
 */
data class Proposal(
    val patch: Patch,
    val summary: String,
    val preview: Experience,
    val warnings: List<DefinitionError>,
    /** The parts of the request and where each is handled; empty for a one-part request. */
    val requirements: List<Requirement> = emptyList(),
    /** Ops or actions no requirement claims; diagnostics for the eval, not shown as a failure. */
    val requirementWarnings: List<String> = emptyList(),
)

/**
 * Changes the user must confirm: collections and their items, playback commands, downloads and a
 * few player settings. Like a [Proposal] it is checked but **not run**: only the user's
 * confirmation performs [actions], in order. [lines] describe each action in words for the card.
 */
data class ActionProposal(
    val actions: List<Action>,
    val summary: String,
    val lines: List<String>,
    /** What the user loses, stated before they confirm (a deleted collection cannot be restored). */
    val warnings: List<String> = emptyList(),
    /** The parts of the request and where each is handled; empty for a one-part request. */
    val requirements: List<Requirement> = emptyList(),
    /** Ops or actions no requirement claims; diagnostics for the eval, not shown as a failure. */
    val requirementWarnings: List<String> = emptyList(),
)

data class ToolOutcome(val content: String, val proposal: Proposal? = null, val actions: ActionProposal? = null,)

/**
 * Contract 3: everything the model can do. The read tools return JSON about the definition, the
 * capability catalog and summaries of the user's data. The single write tool, `propose_changes`,
 * validates a patch and hands it back for confirmation. `perform_actions` does the same for a short
 * list of collection and player actions. Nothing runs until the user confirms, and no tool runs
 * arbitrary code.
 */
class AgentTools(
    private val core: MorphixCore,
    private val currentExperience: () -> Experience?,
    private val catalog: CapabilityCatalog = core.catalog,
    private val queryTimeoutMs: Long = 10_000,
    /** The user's memory notes; null leaves out the remember and forget tools. */
    private val memory: MemoryNotes? = null,
) {
    /** Video ids the model has been shown, with their titles. `perform_actions` accepts only these. */
    private val seenVideos = java.util.concurrent.ConcurrentHashMap<String, String>()

    val specs: List<ToolSpec> get() = baseSpecs + memorySpecs

    private val memorySpecs: List<ToolSpec> = if (memory == null) {
        emptyList()
    } else {
        listOf(
            ToolSpec(
                REMEMBER,
                "Keep a short note about the user for later conversations, e.g. \"Learning Rust\" or " +
                    "\"Prefers short videos\". Only for a lasting preference the user states or asks you to " +
                    "remember, never for a one-off request, and never health, money, passwords or other " +
                    "sensitive details. The user sees and can delete every note. Under " +
                    "${MemoryNotes.MAX_LENGTH} characters.",
                params("text" to "string"),
            ),
            ToolSpec(
                FORGET,
                "Delete one memory note by its id (the ids are listed in the system prompt), when the user " +
                    "asks you to forget it or it is no longer true.",
                params("id" to "string"),
            ),
        )
    }

    /** The notes as a system-prompt section, or null when there are none. */
    fun memoryPrompt(): String? {
        val notes = memory?.all()?.takeIf { it.isNotEmpty() } ?: return null
        return "Notes the user let you keep about them (use them; do not repeat them back unless asked):\n" +
            notes.joinToString("\n") { "- [${it.id}] ${it.text}" }
    }

    private val baseSpecs: List<ToolSpec> = listOf(
        ToolSpec(
            GET_DEFINITION,
            "Read the current experience definition. scope: outline (screen and node ids, the cheapest " +
                "place to start), screens (every screen's nodes), all, theme, navigation, contentRules, " +
                "videoScreen, workflows, collectionTypes, dataSources, or screen:<screenId>.",
            params("scope" to "string"),
        ),
        ToolSpec(
            GET_CAPABILITIES,
            "Read what the app can do. scope: sources (queries, filters, sorts), actions, events, " +
                "patch (the patch operations and the names of every schema), components (names and " +
                "what each shows), or schema:<Name> for one schema, e.g. schema:Component_VideoList, " +
                "schema:Workflow, schema:Query. Read only the parts you need.",
            params("scope" to "string"),
        ),
        ToolSpec(
            LIST_USER_DATA,
            "Summaries of the user's data, never its contents. kind: collections, subscriptions or history.",
            params("kind" to "string"),
        ),
        ToolSpec(
            PREVIEW_QUERY,
            "Run a query and return the row count and sample rows (id and title). sample is how many " +
                "rows to return, 5 by default and at most $MAX_SAMPLE_ROWS. Use it to check that a new data source is " +
                "valid and not empty, and to find the ids of videos to put in a collection.",
            params("query" to "object", "sample" to "integer"),
        ),
        ToolSpec(
            PERFORM_ACTIONS,
            "Change the user's collections or control playback. The actions are shown to the user " +
                "and run only if they confirm. actions is an array of objects with a \"type\" key. " +
                "Collections: " +
                "{\"type\":\"collection.create\",\"id\":\"<new id you choose>\",\"name\":\"...\"," +
                "\"collectionType\":\"<optional type id>\"}, " +
                "{\"type\":\"collection.rename\",\"collectionId\":\"...\",\"name\":\"...\"}, " +
                "{\"type\":\"collection.delete\",\"collectionId\":\"...\"}, " +
                "{\"type\":\"collection.addItem\",\"collectionId\":\"...\",\"videoId\":\"...\"}, " +
                "{\"type\":\"collection.removeItem\",\"collectionId\":\"...\",\"videoId\":\"...\"}, " +
                "{\"type\":\"item.setField\",\"collectionId\":\"...\",\"videoId\":\"...\",\"key\":\"...\",\"value\":\"...\"}. " +
                "Playback: {\"type\":\"player.sleep\",\"minutes\":30,\"mode\":\"pause\"|\"closeApp\"}, " +
                "{\"type\":\"player.sleepEndOfItem\"}, {\"type\":\"player.cancelSleep\"}, " +
                "{\"type\":\"player.audioOnly\",\"enabled\":true}, " +
                "{\"type\":\"download.save\",\"videoId\":\"<optional, defaults to the current video>\"}, " +
                "{\"type\":\"download.remove\",\"videoId\":\"...\"}, " +
                "{\"type\":\"settings.set\",\"key\":\"sponsorBlock|deArrow|pictureInPicture|" +
                "autoplayNext|pauseHistory|pauseLearning\",\"enabled\":true}. " +
                "Collection ids come from list_user_data(collections) or from a collection.create earlier " +
                "in the same call. Video ids must come from a preview_query result. summary is one " +
                "plain sentence the user will read. requirements is required when the request has " +
                "more than one part: {id, text, status (done|unsupported|needs_user), by (0-based " +
                "\"op:0\"/\"action:1\" refs; done needs at least one), reason (a line, required for " +
                "unsupported)}.",
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "actions",
                            buildJsonObject {
                                put("type", "array")
                                put("items", buildJsonObject { put("type", "object") })
                            }
                        )
                        put("summary", buildJsonObject { put("type", "string") })
                        put(
                            "requirements",
                            buildJsonObject {
                                put("type", "array")
                                put("items", buildJsonObject { put("type", "object") })
                            }
                        )
                    }
                )
            },
        ),
        ToolSpec(
            PROPOSE_CHANGES,
            "Validate a patch and show it to the user for confirmation. Nothing changes until the user " +
                "accepts. On errors, fix the ops using each error's hint and call this again. summary " +
                "is one plain sentence the user will read. actions is optional: a request that needs " +
                "both a layout change and collection or playback changes is one call with both, so the " +
                "user sees one card. The actions are checked against the new layout (a collection may " +
                "use a type this patch adds), then applied after the layout.",
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "ops",
                            buildJsonObject {
                                put("type", "array")
                                put("description", "Patch operations, each an object with an \"op\" key.")
                                put("items", buildJsonObject { put("type", "object") })
                            }
                        )
                        put(
                            "actions",
                            buildJsonObject {
                                put("type", "array")
                                put("description", "Optional actions in the perform_actions format, shown and applied with the patch.")
                                put("items", buildJsonObject { put("type", "object") })
                            }
                        )
                        put("summary", buildJsonObject { put("type", "string") })
                        put(
                            "requirements",
                            buildJsonObject {
                                put("type", "array")
                                put(
                                    "description",
                                    "One entry per part of a multi-part request: {id, text, status, by, reason}.",
                                )
                                put("items", buildJsonObject { put("type", "object") })
                            }
                        )
                    }
                )
            },
        ),
    )

    suspend fun execute(call: ToolCall, request: String = ""): ToolOutcome = try {
        when (call.name) {
            GET_DEFINITION -> ToolOutcome(getDefinition(call.arguments.text("scope") ?: "outline"))
            GET_CAPABILITIES -> ToolOutcome(getCapabilities(call.arguments.text("scope") ?: "sources"))
            LIST_USER_DATA -> ToolOutcome(listUserData(call.arguments.text("kind") ?: "collections"))
            PREVIEW_QUERY -> ToolOutcome(previewQuery(call.arguments["query"], call.arguments["sample"]))
            PERFORM_ACTIONS -> performActions(call.arguments, request)
            PROPOSE_CHANGES -> proposeChanges(call.arguments, request)
            REMEMBER -> ToolOutcome(remember(call.arguments.text("text").orEmpty()))
            FORGET -> ToolOutcome(forget(call.arguments.text("id").orEmpty()))
            else -> ToolOutcome(error("unknown_tool", "There is no tool '${call.name}'.", "Use one of: ${specs.joinToString { it.name }}."))
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ToolOutcome(error("tool_failed", e.message?.lineSequence()?.first() ?: e.javaClass.simpleName, "Check the arguments."))
    }

    // -----------------------------------------------------------------------------------------

    private fun remember(text: String): String {
        val notes = memory ?: return error("unknown_tool", "Memory is off.", "Answer without it.")
        MemoryNotes.problem(notes.all(), text)?.let { return error("invalid_note", it, "Shorten or rephrase it, or skip it.") }
        val note = notes.add(text) ?: return error("invalid_note", "The note was not kept.", "Skip it.")
        return buildJsonObject {
            put("ok", true)
            put("id", note.id)
            put("status", "Remembered. The user can see and delete it.")
        }.toString()
    }

    private fun forget(id: String): String {
        val notes = memory ?: return error("unknown_tool", "Memory is off.", "Answer without it.")
        if (!notes.remove(id)) return error("unknown_note", "There is no note '$id'.", "Use an id from the notes in the system prompt.")
        return buildJsonObject { put("ok", true) }.toString()
    }

    private fun getDefinition(scope: String): String {
        val experience = currentExperience() ?: return error("not_loaded", "The definition is not loaded yet.", "Try again.")
        val json = DefinitionJson.encodeToJsonElement(Experience.serializer(), experience).jsonObject
        if (scope == "all") return json.toString()
        if (scope == "outline") return outline(experience).toString()
        if (scope == "screens") return (json["screens"] ?: JsonArray(emptyList())).toString()
        if (scope.startsWith("screen:")) {
            val id = scope.removePrefix("screen:")
            val screen = (json["screens"] as? JsonArray)?.firstOrNull { (it as? JsonObject)?.get("id").text() == id }
                ?: return error("unknown_screen", "There is no screen '$id'.", "Screens: ${experience.screens.joinToString { it.id }}.")
            return screen.toString()
        }
        if (scope !in DEFINITION_SCOPES) {
            val hint = when {
                scope == "screen" || scope == "screen:" -> "Name the screen: screen:<screenId>, e.g. screen:home."
                scope in CAPABILITY_SCOPES -> "That is a capability, not the definition: get_capabilities($scope)."
                else -> "Use outline, screens, all, screen:<id> or one of: ${DEFINITION_SCOPES.joinToString()}."
            }
            return error("unknown_scope", "Unknown scope '$scope'.", hint)
        }
        // Canonical JSON omits values equal to their default, so an absent key means "default".
        return (json[scope] ?: JsonObject(emptyMap())).toString()
    }

    private fun outline(experience: Experience): JsonObject = buildJsonObject {
        put("schemaVersion", experience.schemaVersion)
        put(
            "tabs",
            buildJsonArray {
                experience.navigation.tabs.forEach { tab ->
                    add(
                        buildJsonObject {
                            put("id", tab.id)
                            put("screen", tab.screen)
                            put("label", tab.label)
                        }
                    )
                }
            }
        )
        put(
            "screens",
            buildJsonArray {
                experience.screens.forEach { screen ->
                    add(
                        buildJsonObject {
                            put("id", screen.id)
                            put("title", screen.title)
                            put("root", outline(screen.root))
                        }
                    )
                }
            }
        )
        put(
            "dataSources",
            buildJsonObject {
                experience.dataSources.forEach { (name, spec) -> put(name, spec.source) }
            }
        )
        put("workflows", buildJsonArray { experience.workflows.forEach { add(JsonPrimitive(it.id)) } })
        put("collectionTypes", buildJsonArray { experience.collectionTypes.forEach { add(JsonPrimitive(it.id)) } })
    }

    private fun outline(node: Node): JsonObject = buildJsonObject {
        put("id", node.id)
        when (node) {
            is Node.Container -> {
                put("container", node.kind.name.lowercase())
                node.title?.let { put("title", it) }
                put("children", buildJsonArray { node.children.forEach { add(outline(it)) } })
            }

            is Node.Component -> {
                put("component", node.component)
                node.data?.let { put("data", it) }
            }
        }
    }

    private fun getCapabilities(scope: String): String {
        val json = MorphixJson.encodeToJsonElement(CapabilityCatalog.serializer(), catalog).jsonObject
        return when (scope) {
            "sources", "actions", "events" -> json.getValue(scope).toString()

            "patch" -> buildJsonObject {
                put("ops", schemas().getValue("PatchOp"))
                put("schemas", buildJsonArray { schemas().keys.filter { it != "PatchOp" }.forEach { add(JsonPrimitive(it)) } })
                put("hint", "Read one with get_capabilities(schema:<Name>).")
            }.toString()

            "components" -> buildJsonObject {
                schemas().filterKeys { it.startsWith(COMPONENT_PREFIX) || it == "Container" }.forEach { (name, schema) ->
                    put(name, (schema as? JsonObject)?.text("description").orEmpty())
                }
            }.toString()

            else -> {
                val isSchema = scope.startsWith("schema:")
                val name = scope.removePrefix("schema:")
                // The data source schema is named Query in the generator; accept the obvious guess.
                val schemaName = if (name == "DataSource") "Query" else name
                val schema = if (isSchema) schemas()[schemaName] else null
                schema?.toString() ?: error(
                    "unknown_scope",
                    "Unknown scope '$scope'.",
                    when {
                        scope in DEFINITION_SCOPES || scope in setOf("all", "outline", "screens") ->
                            "That is in the definition: get_definition($scope)."

                        isSchema && name in PATCH_OP_NAMES ->
                            "Patch operations have no separate schema; get_capabilities(patch) lists them with their fields. A data source query is schema:Query."

                        isSchema ->
                            "Schema names are in get_capabilities(patch): schema:Query (data sources), schema:Screen, schema:Node, schema:Container, schema:Component_<Name>, schema:Workflow."

                        scope in CAPABILITY_SCOPES -> "Use get_capabilities($scope)."

                        else -> "Use sources, actions, events, patch, components or schema:<Name>; names are in get_capabilities(patch)."
                    },
                )
            }
        }
    }

    /** The `$defs` of the generated patch schema: one entry per op set, component and value type. */
    private fun schemas(): JsonObject = JsonSchemaGenerator.patchSchema(catalog).getValue("\$defs").jsonObject

    private suspend fun listUserData(kind: String): String = when (kind) {
        "collections" -> {
            val rows = rows(Query(Sources.COLLECTIONS, limit = 100)).filterIsInstance<Row.Collection>()
            buildJsonObject {
                put("count", rows.size)
                put(
                    "collections",
                    buildJsonArray {
                        rows.forEach { row ->
                            add(
                                buildJsonObject {
                                    put("id", row.id)
                                    put("name", row.name)
                                    row.type?.let { put("collectionType", it) }
                                    put("items", row.itemCount)
                                    put("completed", row.completedCount)
                                }
                            )
                        }
                    }
                )
            }.toString()
        }

        "subscriptions" -> buildJsonObject { put("count", rows(Query(Sources.SUBSCRIPTIONS, limit = 500)).size) }.toString()

        "history" -> buildJsonObject { put("count", rows(Query(Sources.HISTORY, limit = 500)).size) }.toString()

        else -> error("unknown_kind", "Unknown kind '$kind'.", "Use collections, subscriptions or history.")
    }

    private suspend fun previewQuery(argument: JsonElement?, sample: JsonElement?): String {
        val sampleRows = ((sample as? JsonPrimitive)?.content?.toIntOrNull() ?: SAMPLE_ROWS).coerceIn(1, MAX_SAMPLE_ROWS)
        val element = argument.asObject()
            ?: return error("invalid_query", "query must be an object.", "Pass {\"source\": \"feed\", ...}.")
        val query = runCatching { LenientJson.decodeFromJsonElement(Query.serializer(), element) }
            .getOrElse {
                return error(
                    "invalid_query",
                    it.message?.lineSequence()?.first() ?: "cannot read the query",
                    "See get_capabilities(sources).",
                )
            }
        val errors = QueryValidator.validate(query, catalog)
        if (errors.isNotEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("errors", MorphixJson.encodeToJsonElement(ListSerializer(com.morphix.core.api.QueryError.serializer()), errors))
            }.toString()
        }
        val state = withTimeoutOrNull(queryTimeoutMs) {
            core.observe(query).first { it is QueryState.Data || it is QueryState.Failed }
        } ?: return error("timeout", "The query did not answer in time.", "Remote sources need a connection; try again.")
        return when (state) {
            is QueryState.Data -> buildJsonObject {
                put("ok", true)
                put("count", state.rows.size)
                put("more", state.cursor != null)
                put(
                    "sample",
                    buildJsonArray {
                        state.rows.take(sampleRows).forEach { row ->
                            if (row is Row.Video) seenVideos[row.id] = row.title
                            add(
                                buildJsonObject {
                                    put("id", row.rowId())
                                    put("title", row.label())
                                    (row as? Row.Video)?.channelName?.let { put("channel", it) }
                                }
                            )
                        }
                    }
                )
            }.toString()

            else -> error("query_failed", "The query failed.", "Check the params and try again.")
        }
    }

    private suspend fun proposeChanges(arguments: JsonObject, request: String): ToolOutcome {
        val current = currentExperience()
            ?: return ToolOutcome(error("not_loaded", "The definition is not loaded yet.", "Try again."))
        val summary = arguments.text("summary")?.trim().orEmpty().take(MAX_SUMMARY)
        if (summary.isEmpty()) {
            return ToolOutcome(error("missing_summary", "summary is required.", "Describe the change in one plain sentence."))
        }
        // Models sometimes send the array as a JSON string; accept both.
        val rawOps = when (val raw = arguments["ops"]) {
            is JsonArray -> raw
            is JsonPrimitive -> runCatching { Json.parseToJsonElement(raw.content) as? JsonArray }.getOrNull()
            else -> null
        } ?: return ToolOutcome(error("invalid_ops", "ops must be an array of patch operations.", "See get_capabilities(patch)."))
        val rawActions = parseActions(arguments["actions"])
        if (rawActions != null && rawActions.isEmpty()) {
            return ToolOutcome(
                error("invalid_actions", "actions must not be an empty array.", "Leave actions out when the patch needs none.")
            )
        }
        if (rawActions != null && rawActions.size > MAX_ACTIONS) {
            return ToolOutcome(error("too_many_actions", "At most $MAX_ACTIONS actions fit in one call.", "Send fewer actions."))
        }
        val ops = preserveTabIcons(rawOps)

        val patch = when (val decoded = PatchCodec.decode(JsonObject(mapOf("ops" to ops)).toString())) {
            is DecodeResult.Failed -> return ToolOutcome(errors(decoded.errors))
            is DecodeResult.Ok -> decoded.value
        }
        return when (val result = DefinitionPipeline.apply(current, patch, catalog)) {
            is PatchResult.Rejected -> ToolOutcome(errors(result.errors))

            is PatchResult.Applied ->
                if (result.experience == current && rawActions == null) {
                    ToolOutcome(error("no_change", "The definition already looks like that.", "Tell the user nothing needs to change."))
                } else {
                    // Actions are checked against the previewed definition, so a collection may use a
                    // type this same patch adds.
                    val checked = rawActions?.let { checkActions(result.experience, it, summary) }
                    if (checked != null && checked.problems.isNotEmpty()) {
                        return ToolOutcome(errors(checked.problems))
                    }
                    val requirements = Requirements.parse(
                        arguments["requirements"],
                        request,
                        ops.size,
                        checked?.proposal?.actions?.size ?: 0,
                        Requirements.looksMultiPart(request),
                    )
                    if (requirements.problems.isNotEmpty()) return ToolOutcome(errors(requirements.problems))
                    if (Requirements.overclaims(summary, requirements.requirements)) {
                        return ToolOutcome(
                            error(
                                "summary_overclaims",
                                "The summary claims the whole request, but a part is not done.",
                                "Say plainly what is done and what is not; the card shows the checklist.",
                            ),
                        )
                    }
                    ToolOutcome(
                        content = buildJsonObject {
                            put("ok", true)
                            put(
                                "status",
                                if (rawActions == null) {
                                    "Shown to the user. It is applied only if they accept."
                                } else {
                                    "Shown to the user as one change: the layout first, then the actions. It runs only if they accept."
                                },
                            )
                            put("warnings", encode(result.warnings))
                            put("requirementWarnings", encodeStrings(requirements.warnings))
                            checked?.let { put("newCollections", encodeStrings(it.newCollections)) }
                        }.toString(),
                        // An unchanged definition with actions is an action-only change: no new
                        // version, so the card must not promise that Undo covers the layout.
                        proposal = if (result.experience == current) {
                            null
                        } else {
                            Proposal(
                                patch,
                                summary,
                                result.experience,
                                result.warnings,
                                requirements.requirements,
                                requirements.warnings,
                            )
                        },
                        actions = checked?.proposal,
                    )
                }
        }
    }

    /**
     * Checks a list of collection actions without running any. Every id must be one the agent has
     * actually read: a collection from the user's data (or created earlier in the same list) and a
     * video from a `preview_query` result, so a model cannot act on an id it made up.
     */
    private suspend fun performActions(arguments: JsonObject, request: String): ToolOutcome {
        val summary = arguments.text("summary")?.trim().orEmpty().take(MAX_SUMMARY)
        if (summary.isEmpty()) {
            return ToolOutcome(error("missing_summary", "summary is required.", "Describe the change in one plain sentence."))
        }
        val raw = parseActions(arguments["actions"])
        if (raw == null || raw.isEmpty()) {
            return ToolOutcome(
                error(
                    "invalid_actions",
                    "actions must be a non-empty array.",
                    "Each action is an object with a \"type\" key.",
                ),
            )
        }
        if (raw.size > MAX_ACTIONS) {
            return ToolOutcome(error("too_many_actions", "At most $MAX_ACTIONS actions fit in one call.", "Send fewer actions."))
        }
        val checked = checkActions(currentExperience(), raw, summary)
        if (checked.problems.isNotEmpty()) return ToolOutcome(errors(checked.problems))
        val requirements = Requirements.parse(
            arguments["requirements"],
            request,
            0,
            raw.size,
            Requirements.looksMultiPart(request),
        )
        if (requirements.problems.isNotEmpty()) return ToolOutcome(errors(requirements.problems))
        if (Requirements.overclaims(summary, requirements.requirements)) {
            return ToolOutcome(
                error(
                    "summary_overclaims",
                    "The summary claims the whole request, but a part is not done.",
                    "Say plainly what is done and what is not; the card shows the checklist.",
                ),
            )
        }
        return ToolOutcome(
            content = buildJsonObject {
                put("ok", true)
                put("status", "Shown to the user. It runs only if they confirm.")
                put("newCollections", encodeStrings(checked.newCollections))
                put("requirementWarnings", encodeStrings(requirements.warnings))
            }.toString(),
            actions = checked.proposal?.copy(
                requirements = requirements.requirements,
                requirementWarnings = requirements.warnings,
            ),
        )
    }

    /** An action list from an argument, accepting an array or an array as a JSON string. */
    private fun parseActions(value: JsonElement?): JsonArray? = when (value) {
        is JsonArray -> value
        is JsonPrimitive -> runCatching { Json.parseToJsonElement(value.content) as? JsonArray }.getOrNull()
        else -> null
    }

    private data class CheckedActions(
        val proposal: ActionProposal?,
        val problems: List<DefinitionError>,
        val newCollections: List<String>,
    )

    /**
     * Checks a list of collection or player actions without running any, against [experience] (the
     * current definition, or the previewed one for a combined proposal). Every id must be one the
     * agent has actually read: a collection from the user's data (or created earlier in the same
     * list) and a video from a `preview_query` result, so a model cannot act on an id it made up.
     */
    private suspend fun checkActions(experience: Experience?, raw: JsonArray, summary: String): CheckedActions {
        val stored = rows(Query(Sources.COLLECTIONS, limit = 100)).filterIsInstance<Row.Collection>()
        val collections = stored.associate { it.id to it.name }.toMutableMap()
        val warnings = mutableListOf<String>()
        val existing = collections.keys.toSet()
        val types = experience?.collectionTypes.orEmpty().map { it.id }
        val problems = mutableListOf<DefinitionError>()
        val actions = mutableListOf<Action>()
        val lines = mutableListOf<String>()

        fun problem(index: Int, code: String, message: String, hint: String) {
            problems += DefinitionError(code, "actions[$index]", message, hint)
        }
        fun collection(index: Int, id: String): String? = collections[id] ?: run {
            val known = collections.entries.joinToString { "${it.key} (${it.value})" }.ifEmpty { "none yet" }
            problem(
                index,
                "unknown_collection",
                "There is no collection '$id'.",
                "Collections: $known. Create one first with collection.create.",
            )
            null
        }
        fun video(index: Int, id: String): String? = seenVideos[id] ?: run {
            problem(
                index,
                "unknown_video",
                "'$id' is not a video id from a preview_query result.",
                "Run preview_query and use the id of a sample row.",
            )
            null
        }

        raw.forEachIndexed { index, element ->
            val json = element.asObject()
            val type = json?.text("type")
            if (json == null || (type !in DATA_ACTIONS && type !in PLAYER_ACTIONS)) {
                problem(
                    index,
                    "action_not_allowed",
                    "'${type ?: "?"}' is not an action this tool can run.",
                    "Use one of: ${(DATA_ACTIONS + PLAYER_ACTIONS).joinToString()}.",
                )
                return@forEachIndexed
            }
            val action = runCatching { LenientJson.decodeFromJsonElement(Action.serializer(), json) }.getOrElse {
                problem(
                    index,
                    "invalid_action",
                    it.message?.lineSequence()?.first() ?: "cannot read the action",
                    "See the tool description for the fields of $type.",
                )
                return@forEachIndexed
            }
            when (action) {
                is Action.CollectionCreate -> {
                    val name = action.name.trim()
                    val id = action.id?.trim()?.takeIf { it.isNotEmpty() } ?: newCollectionId(name, collections.keys)
                    when {
                        name.isEmpty() -> problem(index, "invalid_action", "name must not be blank.", "Give the collection a name.")

                        id in collections -> problem(
                            index,
                            "duplicate_collection",
                            "A collection with id '$id' already exists.",
                            "Choose another id, or add to the existing collection.",
                        )

                        action.type != null && action.type !in types -> problem(
                            index,
                            "unknown_collection_type",
                            "There is no collection type '${action.type}'.",
                            if (types.isEmpty()) {
                                "Leave collectionType out."
                            } else {
                                "Use one of: ${types.joinToString()}, or leave collectionType out."
                            },
                        )

                        else -> {
                            collections[id] = name
                            actions += Action.CollectionCreate(id = id, name = name, type = action.type)
                            lines += "Create the collection \"$name\"" + (action.type?.let { " ($it)" } ?: "")
                        }
                    }
                }

                is Action.CollectionRename -> collection(index, action.collectionId)?.let { old ->
                    val name = action.name.trim()
                    if (name.isEmpty()) {
                        problem(index, "invalid_action", "name must not be blank.", "Give the new name.")
                    } else {
                        collections[action.collectionId] = name
                        actions += action.copy(name = name)
                        lines += "Rename \"$old\" to \"$name\""
                    }
                }

                is Action.CollectionDelete -> collection(index, action.collectionId)?.let { name ->
                    val items = stored.firstOrNull { it.id == action.collectionId }?.itemCount ?: 0
                    collections.remove(action.collectionId)
                    actions += action
                    lines += "Delete the collection \"$name\""
                    warnings += "Deleting \"$name\" removes its $items item(s) from the collection and cannot be undone. " +
                        "The videos and your watch history stay."
                }

                is Action.CollectionAddItem -> {
                    val name = collection(index, action.collectionId)
                    val title = video(index, action.videoId)
                    if (name != null && title != null) {
                        actions += action.copy(position = null)
                        lines += "Add \"$title\" to \"$name\""
                    }
                }

                is Action.CollectionRemoveItem -> {
                    val name = collection(index, action.collectionId)
                    val title = video(index, action.videoId)
                    if (name != null && title != null) {
                        actions += action
                        lines += "Remove \"$title\" from \"$name\""
                    }
                }

                is Action.ItemSetField -> {
                    val name = collection(index, action.collectionId)
                    val title = video(index, action.videoId)
                    if (action.key.isBlank()) {
                        problem(index, "invalid_action", "key must not be blank.", "Name the field to set.")
                    } else if (name != null && title != null) {
                        actions += action
                        lines += "Set ${action.key} to \"${action.value}\" on \"$title\" in \"$name\""
                    }
                }

                is Action.PlayerSleep -> when {
                    action.minutes !in 1..600 -> problem(
                        index,
                        "invalid_action",
                        "minutes must be between 1 and 600.",
                        "Use a whole number of minutes, for example 30."
                    )

                    action.mode !in setOf("pause", "closeApp") -> problem(
                        index,
                        "invalid_action",
                        "mode must be pause or closeApp.",
                        "Use pause to stop playback, or closeApp to close the app as well."
                    )

                    else -> {
                        actions += action
                        lines += if (action.mode == "closeApp") {
                            "Close the app after ${action.minutes} minutes"
                        } else {
                            "Pause playback after ${action.minutes} minutes"
                        }
                    }
                }

                Action.PlayerSleepEndOfItem -> {
                    actions += action
                    lines += "Stop after the current video"
                }

                Action.PlayerCancelSleep -> {
                    actions += action
                    lines += "Cancel the sleep timer"
                }

                is Action.PlayerAudioOnly -> {
                    actions += action
                    lines += if (action.enabled) "Play audio only" else "Show the video again"
                }

                is Action.DownloadSave -> {
                    val id = action.videoId
                    if (id == null) {
                        actions += action
                        lines += "Save the video playing now for offline playback"
                    } else {
                        video(index, id)?.let { title ->
                            actions += action
                            lines += "Save \"$title\" for offline playback"
                        }
                    }
                }

                is Action.DownloadRemove -> video(index, action.videoId)?.let { title ->
                    actions += action
                    lines += "Remove \"$title\" from downloads"
                }

                is Action.SettingsSet -> {
                    val label = SETTING_LABELS[action.key]
                    if (label == null) {
                        problem(
                            index,
                            "invalid_action",
                            "'${action.key}' is not a setting the assistant may change.",
                            "Use one of: ${SETTING_LABELS.keys.joinToString()}."
                        )
                    } else {
                        actions += action
                        lines += "${if (action.enabled) "Turn on" else "Turn off"} $label"
                    }
                }

                else -> problem(
                    index,
                    "action_not_allowed",
                    "'$type' is not an action this tool can run.",
                    "Use one of: ${(DATA_ACTIONS + PLAYER_ACTIONS).joinToString()}."
                )
            }
        }
        val proposal = if (problems.isEmpty()) {
            ActionProposal(actions, summary, lines, warnings)
        } else {
            null
        }
        return CheckedActions(proposal, problems, (collections.keys - existing).toList())
    }

    private fun newCollectionId(name: String, taken: Set<String>): String {
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifEmpty { "collection" }
        return generateSequence(1) { it + 1 }.map { if (it == 1) slug else "$slug-$it" }.first { it !in taken }
    }

    /**
     * `set_navigation` replaces the whole tab list, so a model that only changes labels or order can
     * silently lose the icons. Fill any missing icon from the tab with the same id or screen; an
     * explicit icon always wins.
     */
    private fun preserveTabIcons(ops: JsonArray): JsonArray {
        val currentTabs = currentExperience()?.navigation?.tabs.orEmpty()
        return JsonArray(
            ops.map { element ->
                val op = element as? JsonObject ?: return@map element
                if (op.text("op") != "set_navigation") return@map element
                val navigation = op["navigation"] as? JsonObject ?: return@map element
                val tabs = navigation["tabs"] as? JsonArray ?: return@map element
                val fixed = JsonArray(
                    tabs.map { tabElement ->
                        val tab = tabElement as? JsonObject ?: return@map tabElement
                        if (tab["icon"] != null) return@map tab
                        val match = currentTabs.firstOrNull {
                            it.id == tab.text("id") || it.screen == tab.text("screen")
                        } ?: return@map tab
                        JsonObject(tab + ("icon" to JsonPrimitive(match.icon.name.lowercase())))
                    },
                )
                JsonObject(op + ("navigation" to JsonObject(navigation + ("tabs" to fixed))))
            },
        )
    }

    // -----------------------------------------------------------------------------------------

    private suspend fun rows(query: Query): List<Row> {
        val state = withTimeoutOrNull(queryTimeoutMs) {
            core.observe(query).first { it is QueryState.Data || it is QueryState.Failed }
        }
        return (state as? QueryState.Data)?.rows.orEmpty()
    }

    private fun Row.rowId(): String = when (this) {
        is Row.Video -> id
        is Row.Channel -> id
        is Row.Collection -> id
    }

    private fun Row.label(): String = when (this) {
        is Row.Video -> title
        is Row.Channel -> name
        is Row.Collection -> name
    }

    private fun errors(list: List<DefinitionError>): String = buildJsonObject {
        put("ok", false)
        put("errors", encode(list))
    }.toString()

    private fun encode(list: List<DefinitionError>): JsonElement =
        DefinitionJson.encodeToJsonElement(ListSerializer(DefinitionError.serializer()), list)

    private fun encodeStrings(list: List<String>): JsonElement = buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }

    private fun error(code: String, message: String, hint: String): String = errors(listOf(DefinitionError(code, "tool", message, hint)))

    companion object {
        const val GET_DEFINITION = "get_definition"
        const val GET_CAPABILITIES = "get_capabilities"
        const val LIST_USER_DATA = "list_user_data"
        const val PREVIEW_QUERY = "preview_query"
        const val PROPOSE_CHANGES = "propose_changes"
        const val PERFORM_ACTIONS = "perform_actions"
        const val REMEMBER = "remember"
        const val FORGET = "forget"

        const val MAX_SUMMARY = 200
        const val MAX_ACTIONS = 30
        private const val SAMPLE_ROWS = 5
        private const val MAX_SAMPLE_ROWS = 25

        /** The data actions the agent may ask for. Subscriptions, history and playback are not among them. */
        val DATA_ACTIONS = listOf(
            "collection.create",
            "collection.rename",
            "collection.delete",
            "collection.addItem",
            "collection.removeItem",
            "item.setField",
        )

        /** Ephemeral player controls; they still wait for the user's confirmation. */
        val PLAYER_ACTIONS = listOf(
            "player.sleep",
            "player.sleepEndOfItem",
            "player.cancelSleep",
            "player.audioOnly",
            "download.save",
            "download.remove",
            "settings.set",
        )

        val SETTING_LABELS = mapOf(
            "sponsorBlock" to "Skip sponsors",
            "deArrow" to "Community titles and thumbnails",
            "pictureInPicture" to "Picture in picture",
            "autoplayNext" to "Autoplay next",
            "pauseHistory" to "Pause history",
            "pauseLearning" to "Pause learning",
        )
        private const val COMPONENT_PREFIX = "Component_"
        private val DEFINITION_SCOPES =
            setOf("theme", "navigation", "contentRules", "videoScreen", "workflows", "collectionTypes", "dataSources", "screens")
        private val CAPABILITY_SCOPES = setOf("sources", "actions", "events", "patch", "components")
        private val PATCH_OP_NAMES = setOf(
            "set_props", "insert", "move", "remove", "add_screen", "remove_screen", "set_data_source",
            "remove_data_source", "set_theme", "set_navigation", "set_content_rules", "set_video_screen",
            "upsert_collection_type", "remove_collection_type", "upsert_workflow", "remove_workflow",
        )

        private val LenientJson = Json(MorphixJson) { ignoreUnknownKeys = true }

        private fun params(vararg fields: Pair<String, String>): JsonObject = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    fields.forEach { (name, type) -> put(name, buildJsonObject { put("type", type) }) }
                }
            )
        }
    }
}

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonObject.text(key: String): String? = this[key].text()

/** An object, or a JSON string holding one (lenient argument parsing). */
internal fun JsonElement?.asObject(): JsonObject? = when (this) {
    is JsonObject -> this
    is JsonPrimitive -> runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull()
    else -> null
}
