package com.morphix.runtime.definition

import com.morphix.core.api.CapabilityCatalog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Generates the JSON Schema (draft 2020-12) the P6 agent will see, from the registry descriptors
 * and the capability catalog. Nothing here is hand-maintained per component: adding a descriptor
 * adds it to the schema.
 */
object JsonSchemaGenerator {

    fun experienceSchema(catalog: CapabilityCatalog = CapabilityCatalog.Default): JsonObject = buildJsonObject {
        put("\$schema", "https://json-schema.org/draft/2020-12/schema")
        put("title", "Morphix Experience Definition v$SCHEMA_VERSION")
        put("\$ref", "#/\$defs/Experience")
        put("\$defs", definitions(catalog))
    }

    fun patchSchema(catalog: CapabilityCatalog = CapabilityCatalog.Default): JsonObject = buildJsonObject {
        put("\$schema", "https://json-schema.org/draft/2020-12/schema")
        put("title", "Morphix Experience Patch v$SCHEMA_VERSION")
        put("\$ref", "#/\$defs/Patch")
        put("\$defs", definitions(catalog))
    }

    private fun definitions(catalog: CapabilityCatalog): JsonObject = buildJsonObject {
        put("Experience", obj(
            required = listOf("schemaVersion", "navigation"),
            properties = mapOf(
                "schemaVersion" to buildJsonObject { put("const", SCHEMA_VERSION) },
                "theme" to ref("Theme"),
                "navigation" to ref("Navigation"),
                "contentRules" to ref("ContentRules"),
                "dataSources" to buildJsonObject {
                    put("type", "object")
                    put("maxProperties", Limits.MAX_DATA_SOURCES)
                    put("propertyNames", idSchema())
                    put("additionalProperties", ref("Query"))
                },
                "screens" to array(ref("Screen"), max = Limits.MAX_SCREENS),
            ),
        ))
        put("Id", idSchema())
        put("Theme", obj(
            properties = mapOf(
                "mode" to enumOf(ThemeMode.entries.map { it.name.lowercase() }),
                "dynamicColor" to type("boolean"),
                "seedColor" to buildJsonObject { put("type", "string"); put("pattern", "^#[0-9A-Fa-f]{6}$") },
                "density" to enumOf(listOf("compact", "comfortable")),
                "cornerRadius" to enumOf(listOf("none", "small", "medium", "large")),
                "typeScale" to enumOf(listOf("small", "default", "large")),
            ),
        ))
        put("Navigation", obj(
            required = listOf("tabs", "startScreen"),
            properties = mapOf(
                "tabs" to array(ref("NavTab"), min = 1, max = Limits.MAX_TABS),
                "startScreen" to ref("ScreenRef"),
            ),
        ))
        put("NavTab", obj(
            required = listOf("id", "screen", "label"),
            properties = mapOf(
                "id" to ref("Id"),
                "screen" to ref("ScreenRef"),
                "label" to text(Limits.MAX_TAB_LABEL, min = 1),
                "icon" to enumOf(TabIcon.entries.map { it.name.lowercase() }),
            ),
        ))
        put("ScreenRef", buildJsonObject {
            put("description", "A screen id from screens, or one of: ${NativeScreens.all.joinToString()}.")
            putJsonArray("anyOf") {
                add(idSchema())
                add(enumOf(NativeScreens.all.toList()))
            }
        })
        put("ContentRules", obj(
            description = "Applied to discovery sources only (${DISCOVERY_SOURCES.joinToString()}); never to history or collections.",
            properties = mapOf(
                "hideShorts" to type("boolean"),
                "blockedKeywords" to array(text(Limits.MAX_KEYWORD_LENGTH, min = 1), max = Limits.MAX_KEYWORDS),
                "blockedChannels" to array(text(200, min = 1), max = Limits.MAX_BLOCKED_CHANNELS),
                "minDurationSec" to buildJsonObject {
                    put("type", "integer"); put("minimum", 0); put("maximum", Limits.MAX_MIN_DURATION_SEC)
                },
            ),
        ))
        put("Query", querySchema(catalog))
        put("Screen", obj(
            required = listOf("id", "title", "root"),
            properties = mapOf(
                "id" to ref("Id"),
                "title" to text(Limits.MAX_SCREEN_TITLE, min = 1),
                "root" to ref("Node"),
            ),
        ))
        put("Node", buildJsonObject {
            putJsonArray("oneOf") {
                add(ref("Container"))
                ComponentRegistry.components.forEach { add(ref("Component_${it.name}")) }
            }
        })
        put("Container", obj(
            required = listOf("type", "id", "kind"),
            description = ComponentRegistry.containers.joinToString(" ") { "${it.kind.name.lowercase()}: ${it.description}" },
            properties = mapOf(
                "type" to buildJsonObject { put("const", "container") },
                "id" to ref("Id"),
                "kind" to enumOf(ComponentRegistry.containers.map { it.kind.name.lowercase() }),
                "title" to text(ComponentRegistry.MAX_SECTION_TITLE, min = 1, description = "Section only."),
                "columns" to buildJsonObject {
                    put("type", "integer"); put("minimum", 1); put("maximum", 4); put("description", "Grid only.")
                },
                "children" to array(ref("Node")),
            ),
        ))
        ComponentRegistry.components.forEach { descriptor ->
            put("Component_${descriptor.name}", componentSchema(descriptor))
        }
        put("ActionSpec", obj(
            required = listOf("action"),
            properties = mapOf(
                "action" to enumOf(catalog.actions.map { it.name }),
                "args" to buildJsonObject {
                    put("type", "object")
                    put("additionalProperties", buildJsonObject {
                        putJsonArray("anyOf") {
                            add(type("string")); add(type("number")); add(type("boolean")); add(ref("Ref"))
                        }
                    })
                },
            ),
            description = "A catalog action. navigate takes only screen in this version.",
        ))
        put("Ref", obj(
            required = listOf("ref"),
            properties = mapOf("ref" to enumOf(Refs.videoItem.toList())),
            description = "A value read from the tapped row.",
        ))
        put("LabelledAction", obj(
            required = listOf("label", "action"),
            properties = mapOf("label" to text(40, min = 1), "action" to ref("ActionSpec")),
        ))
        put("Patch", obj(
            required = listOf("ops"),
            properties = mapOf("ops" to array(ref("PatchOp"), min = 1, max = Limits.MAX_PATCH_OPS)),
        ))
        put("PatchOp", buildJsonObject { putJsonArray("oneOf") { patchOps().forEach { add(it) } } })
    }

    private fun componentSchema(descriptor: ComponentDescriptor): JsonObject {
        val props = descriptor.props.associate { prop -> prop.name to propSchema(prop) }
        val properties = buildMap {
            put("type", buildJsonObject { put("const", "component") })
            put("id", ref("Id"))
            put("component", buildJsonObject { put("const", descriptor.name) })
            put("props", obj(properties = props))
            if (descriptor.rowTypes.isNotEmpty()) {
                put("data", buildJsonObject {
                    put("type", "string")
                    put("description", "Name of a data source returning ${descriptor.rowTypes.joinToString { it.name.lowercase() }} rows.")
                })
            }
            if (descriptor.itemClick) put("onItemClick", ref("ActionSpec"))
        }
        val required = buildList {
            add("type"); add("id"); add("component")
            if (descriptor.requiresData) add("data")
        }
        return obj(required = required, properties = properties, description = descriptor.description)
    }

    private fun propSchema(prop: PropDescriptor): JsonObject {
        val base: JsonObject = when (val type = prop.type) {
            PropType.Bool -> type("boolean")
            is PropType.IntRange -> buildJsonObject {
                put("type", "integer"); put("minimum", type.min); put("maximum", type.max)
            }
            is PropType.Enum -> enumOf(type.values)
            is PropType.Text -> text(type.maxLength)
            is PropType.LabelledAction -> ref("LabelledAction")
        }
        return JsonObject(base + buildMap<String, JsonElement> {
            put("description", JsonPrimitive(prop.description))
            prop.default?.let { put("default", it) }
        })
    }

    private fun querySchema(catalog: CapabilityCatalog): JsonObject {
        val filterNames = catalog.sources.flatMap { s -> s.filters.map { it.name } }.distinct()
        val filterProps = filterNames.associateWith { name ->
            when (name) {
                "durationMinSec", "durationMaxSec" -> buildJsonObject { put("type", "integer"); put("minimum", 0) }
                "uploadedWithinDays" -> buildJsonObject { put("type", "integer"); put("minimum", 1) }
                "isShort", "isLive" -> type("boolean")
                "watchState" -> enumOf(listOf("unwatched", "inProgress", "completed"))
                "inCollection" -> type("string")
                "fieldEquals" -> buildJsonObject {
                    put("type", "object"); put("additionalProperties", type("string"))
                }
                else -> array(text(200, min = 1))
            }
        }
        val description = catalog.sources.joinToString(" ") { s ->
            "${s.name} (${s.kind.name.lowercase()}, limit ≤ ${s.maxLimit}" +
                (if (s.requiredParams.isEmpty()) "" else ", params ${s.requiredParams.joinToString()}") +
                (if (s.sorts.isEmpty()) ", no sort" else ", sort ${s.sorts.joinToString("|") { it.field }}") + ")."
        }
        return obj(
            required = listOf("source"),
            description = description,
            properties = mapOf(
                "source" to enumOf(catalog.sources.map { it.name }),
                "params" to buildJsonObject { put("type", "object"); put("additionalProperties", type("string")) },
                "filters" to obj(properties = filterProps),
                "sort" to obj(
                    required = listOf("field"),
                    properties = mapOf("field" to type("string"), "descending" to type("boolean")),
                ),
                "limit" to buildJsonObject {
                    put("type", "integer"); put("minimum", 1); put("maximum", catalog.sources.maxOf { it.maxLimit })
                },
            ),
        )
    }

    private fun patchOps(): List<JsonObject> = listOf(
        op("set_props", "Merge props into a component, or title/columns into a container. null resets a key.",
            "id" to ref("Id"), "props" to type("object")),
        op("insert", "Insert a node under a container; index is clamped, absent appends.",
            "parentId" to ref("Id"), "node" to ref("Node"), "index" to type("integer"), required = listOf("parentId", "node")),
        op("move", "Move a node to a container; index is clamped, absent appends.",
            "id" to ref("Id"), "parentId" to ref("Id"), "index" to type("integer"), required = listOf("id", "parentId")),
        op("remove", "Remove a node and its children.", "id" to ref("Id")),
        op("add_screen", "Add a screen.", "screen" to ref("Screen"), "index" to type("integer"), required = listOf("screen")),
        op("remove_screen", "Remove a screen.", "id" to ref("Id")),
        op("set_data_source", "Add or replace a data source.", "name" to ref("Id"), "query" to ref("Query")),
        op("remove_data_source", "Remove a data source.", "name" to ref("Id")),
        op("set_theme", "Merge theme fields.", "theme" to ref("Theme")),
        op("set_navigation", "Merge navigation fields (tabs replaces the whole list).", "navigation" to type("object")),
        op("set_content_rules", "Merge content rule fields.", "rules" to ref("ContentRules")),
    )

    private fun op(
        name: String,
        description: String,
        vararg fields: Pair<String, JsonObject>,
        required: List<String>? = null,
    ): JsonObject = obj(
        required = listOf("op") + (required ?: fields.map { it.first }),
        description = description,
        properties = mapOf("op" to buildJsonObject { put("const", name) }) + fields.toMap(),
    )

    // -------------------------------------------------------------------------------------------

    private fun obj(
        properties: Map<String, JsonObject>,
        required: List<String> = emptyList(),
        description: String? = null,
    ): JsonObject = buildJsonObject {
        put("type", "object")
        description?.let { put("description", it) }
        put("properties", JsonObject(properties))
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        put("additionalProperties", false)
    }

    private fun ref(name: String) = buildJsonObject { put("\$ref", "#/\$defs/$name") }

    private fun type(name: String) = buildJsonObject { put("type", name) }

    private fun enumOf(values: List<String>) = buildJsonObject {
        put("type", "string")
        put("enum", JsonArray(values.map(::JsonPrimitive)))
    }

    private fun text(max: Int, min: Int = 0, description: String? = null) = buildJsonObject {
        put("type", "string")
        if (min > 0) put("minLength", min)
        put("maxLength", max)
        description?.let { put("description", it) }
    }

    private fun array(items: JsonObject, min: Int? = null, max: Int? = null) = buildJsonObject {
        put("type", "array")
        put("items", items)
        min?.let { put("minItems", it) }
        max?.let { put("maxItems", it) }
    }

    private fun idSchema() = buildJsonObject {
        put("type", "string")
        put("pattern", ID_PATTERN.pattern)
        put("not", buildJsonObject { put("pattern", "^native\\.") })
    }
}
