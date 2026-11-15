package com.morphix.agent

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
)

data class ToolOutcome(val content: String, val proposal: Proposal? = null)

/**
 * Contract 3: everything the model can do. The read tools return JSON about the definition, the
 * capability catalog and summaries of the user's data. The single write tool, `propose_changes`,
 * validates a patch and hands it back for confirmation. There is no tool that commits, and none
 * that runs code.
 */
class AgentTools(
    private val core: MorphixCore,
    private val currentExperience: () -> Experience?,
    private val catalog: CapabilityCatalog = core.catalog,
    private val queryTimeoutMs: Long = 10_000,
) {
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            GET_DEFINITION,
            "Read the current experience definition. scope: outline (screen and node ids, the cheapest " +
                "place to start), all, theme, navigation, contentRules, videoScreen, workflows, " +
                "collectionTypes, dataSources, or screen:<screenId>.",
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
            "Run a query and return the row count and up to 5 sample rows. Use it to check that a new " +
                "data source is valid and not empty before proposing it.",
            params("query" to "object"),
        ),
        ToolSpec(
            PROPOSE_CHANGES,
            "Validate a patch and show it to the user for confirmation. Nothing changes until the user " +
                "accepts. On errors, fix the ops using each error's hint and call this again. summary " +
                "is one plain sentence the user will read.",
            buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("ops", buildJsonObject {
                        put("type", "array")
                        put("description", "Patch operations, each an object with an \"op\" key.")
                        put("items", buildJsonObject { put("type", "object") })
                    })
                    put("summary", buildJsonObject { put("type", "string") })
                })
            },
        ),
    )

    suspend fun execute(call: ToolCall): ToolOutcome = try {
        when (call.name) {
            GET_DEFINITION -> ToolOutcome(getDefinition(call.arguments.text("scope") ?: "outline"))
            GET_CAPABILITIES -> ToolOutcome(getCapabilities(call.arguments.text("scope") ?: "sources"))
            LIST_USER_DATA -> ToolOutcome(listUserData(call.arguments.text("kind") ?: "collections"))
            PREVIEW_QUERY -> ToolOutcome(previewQuery(call.arguments["query"]))
            PROPOSE_CHANGES -> proposeChanges(call.arguments)
            else -> ToolOutcome(error("unknown_tool", "There is no tool '${call.name}'.", "Use one of: ${specs.joinToString { it.name }}."))
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ToolOutcome(error("tool_failed", e.message?.lineSequence()?.first() ?: e.javaClass.simpleName, "Check the arguments."))
    }

    // -----------------------------------------------------------------------------------------

    private fun getDefinition(scope: String): String {
        val experience = currentExperience() ?: return error("not_loaded", "The definition is not loaded yet.", "Try again.")
        val json = DefinitionJson.encodeToJsonElement(Experience.serializer(), experience).jsonObject
        if (scope == "all") return json.toString()
        if (scope == "outline") return outline(experience).toString()
        if (scope.startsWith("screen:")) {
            val id = scope.removePrefix("screen:")
            val screen = (json["screens"] as? JsonArray)?.firstOrNull { (it as? JsonObject)?.get("id").text() == id }
                ?: return error("unknown_screen", "There is no screen '$id'.", "Screens: ${experience.screens.joinToString { it.id }}.")
            return screen.toString()
        }
        if (scope !in DEFINITION_SCOPES) {
            return error("unknown_scope", "Unknown scope '$scope'.", "Use outline, all, screen:<id> or one of: ${DEFINITION_SCOPES.joinToString()}.")
        }
        // Canonical JSON omits values equal to their default, so an absent key means "default".
        return (json[scope] ?: JsonObject(emptyMap())).toString()
    }

    private fun outline(experience: Experience): JsonObject = buildJsonObject {
        put("schemaVersion", experience.schemaVersion)
        put("tabs", buildJsonArray {
            experience.navigation.tabs.forEach { tab ->
                add(buildJsonObject {
                    put("id", tab.id)
                    put("screen", tab.screen)
                    put("label", tab.label)
                })
            }
        })
        put("screens", buildJsonArray {
            experience.screens.forEach { screen ->
                add(buildJsonObject {
                    put("id", screen.id)
                    put("title", screen.title)
                    put("root", outline(screen.root))
                })
            }
        })
        put("dataSources", buildJsonObject {
            experience.dataSources.forEach { (name, spec) -> put(name, spec.source) }
        })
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
                val name = scope.removePrefix("schema:")
                val schema = schemas()[name].takeIf { scope.startsWith("schema:") }
                schema?.toString() ?: error(
                    "unknown_scope",
                    "Unknown scope '$scope'.",
                    "Use sources, actions, events, patch, components or schema:<Name>; names are in get_capabilities(patch).",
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
                put("collections", buildJsonArray {
                    rows.forEach { row ->
                        add(buildJsonObject {
                            put("id", row.id)
                            put("name", row.name)
                            row.type?.let { put("collectionType", it) }
                            put("items", row.itemCount)
                            put("completed", row.completedCount)
                        })
                    }
                })
            }.toString()
        }
        "subscriptions" -> buildJsonObject { put("count", rows(Query(Sources.SUBSCRIPTIONS, limit = 500)).size) }.toString()
        "history" -> buildJsonObject { put("count", rows(Query(Sources.HISTORY, limit = 500)).size) }.toString()
        else -> error("unknown_kind", "Unknown kind '$kind'.", "Use collections, subscriptions or history.")
    }

    private suspend fun previewQuery(argument: JsonElement?): String {
        val element = argument.asObject()
            ?: return error("invalid_query", "query must be an object.", "Pass {\"source\": \"feed\", ...}.")
        val query = runCatching { LenientJson.decodeFromJsonElement(Query.serializer(), element) }
            .getOrElse { return error("invalid_query", it.message?.lineSequence()?.first() ?: "cannot read the query", "See get_capabilities(sources).") }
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
                put("sample", buildJsonArray { state.rows.take(SAMPLE_ROWS).forEach { add(JsonPrimitive(it.label())) } })
            }.toString()
            else -> error("query_failed", "The query failed.", "Check the params and try again.")
        }
    }

    private fun proposeChanges(arguments: JsonObject): ToolOutcome {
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
        val ops = preserveTabIcons(rawOps)

        val patch = when (val decoded = PatchCodec.decode(JsonObject(mapOf("ops" to ops)).toString())) {
            is DecodeResult.Failed -> return ToolOutcome(errors(decoded.errors))
            is DecodeResult.Ok -> decoded.value
        }
        return when (val result = DefinitionPipeline.apply(current, patch, catalog)) {
            is PatchResult.Rejected -> ToolOutcome(errors(result.errors))
            is PatchResult.Applied ->
                if (result.experience == current) {
                    ToolOutcome(error("no_change", "The definition already looks like that.", "Tell the user nothing needs to change."))
                } else {
                    ToolOutcome(
                        content = buildJsonObject {
                            put("ok", true)
                            put("status", "Shown to the user. It is applied only if they accept.")
                            put("warnings", encode(result.warnings))
                        }.toString(),
                        proposal = Proposal(patch, summary, result.experience, result.warnings),
                    )
                }
        }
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

    private fun error(code: String, message: String, hint: String): String =
        errors(listOf(DefinitionError(code, "tool", message, hint)))

    companion object {
        const val GET_DEFINITION = "get_definition"
        const val GET_CAPABILITIES = "get_capabilities"
        const val LIST_USER_DATA = "list_user_data"
        const val PREVIEW_QUERY = "preview_query"
        const val PROPOSE_CHANGES = "propose_changes"

        const val MAX_SUMMARY = 200
        private const val SAMPLE_ROWS = 5
        private const val COMPONENT_PREFIX = "Component_"
        private val DEFINITION_SCOPES =
            setOf("theme", "navigation", "contentRules", "videoScreen", "workflows", "collectionTypes", "dataSources")

        private val LenientJson = Json(MorphixJson) { ignoreUnknownKeys = true }

        private fun params(vararg fields: Pair<String, String>): JsonObject = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                fields.forEach { (name, type) -> put(name, buildJsonObject { put("type", type) }) }
            })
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
