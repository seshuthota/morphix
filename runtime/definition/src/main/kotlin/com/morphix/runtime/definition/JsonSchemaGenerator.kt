package com.morphix.runtime.definition

import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.FeedRule
import com.morphix.core.api.WatchState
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
        put(
            "Experience",
            obj(
                required = listOf("schemaVersion", "navigation"),
                properties = mapOf(
                    "schemaVersion" to buildJsonObject { put("const", SCHEMA_VERSION) },
                    "theme" to ref("Theme"),
                    "navigation" to ref("Navigation"),
                    "contentRules" to ref("ContentRules"),
                    "collectionTypes" to array(ref("CollectionType"), max = Limits.MAX_COLLECTION_TYPES),
                    "dataSources" to buildJsonObject {
                        put("type", "object")
                        put("maxProperties", Limits.MAX_DATA_SOURCES)
                        put("propertyNames", idSchema())
                        put("additionalProperties", ref("Query"))
                    },
                    "screens" to array(ref("Screen"), max = Limits.MAX_SCREENS),
                    "videoScreen" to ref("VideoScreen"),
                    "workflows" to array(ref("Workflow"), max = Limits.MAX_WORKFLOWS),
                    "modes" to array(ref("Mode"), max = Limits.MAX_MODES)
                )
            )
        )
        put("Id", idSchema())
        put(
            "Theme",
            obj(
                properties = mapOf(
                    "mode" to enumOf(ThemeMode.entries.map { it.name.lowercase() }),
                    "dynamicColor" to type("boolean"),
                    "seedColor" to buildJsonObject {
                        put("type", "string")
                        put("pattern", "^#[0-9A-Fa-f]{6}$")
                    },
                    "density" to enumOf(listOf("compact", "comfortable")),
                    "cornerRadius" to enumOf(listOf("none", "small", "medium", "large")),
                    "typeScale" to enumOf(listOf("small", "default", "large")),
                    "fontFamily" to enumOf(listOf("sans", "serif", "mono")),
                    "colorStyle" to enumOf(listOf("tonal", "vibrant", "expressive", "neutral", "monochrome", "contrast")),
                    "pureBlack" to type("boolean"),
                    "cardSurface" to enumOf(listOf("flat", "tonal", "outlined"))
                )
            )
        )
        put(
            "Navigation",
            obj(
                required = listOf("tabs", "startScreen"),
                properties = mapOf(
                    "tabs" to array(ref("NavTab"), min = 1, max = Limits.MAX_TABS),
                    "startScreen" to ref("ScreenRef"),
                    "labels" to enumOf(listOf("always", "selected", "never"))
                )
            )
        )
        put(
            "NavTab",
            obj(
                required = listOf("id", "screen", "label"),
                properties = mapOf(
                    "id" to ref("Id"),
                    "screen" to ref("ScreenRef"),
                    "label" to text(Limits.MAX_TAB_LABEL, min = 1),
                    "icon" to enumOf(TabIcon.entries.map { it.name.lowercase() })
                )
            )
        )
        put(
            "ScreenRef",
            buildJsonObject {
                put("description", "A screen id from screens, or one of: ${NativeScreens.all.joinToString()}.")
                putJsonArray("anyOf") {
                    add(idSchema())
                    add(enumOf(NativeScreens.all.toList()))
                }
            }
        )
        put(
            "ContentRules",
            obj(
                description = "Applied to discovery sources only (${DISCOVERY_SOURCES.joinToString()}); never to history or collections.",
                properties = mapOf(
                    "hideShorts" to type("boolean"),
                    "hideAllCapsTitles" to type("boolean"),
                    "blockedKeywords" to array(text(Limits.MAX_KEYWORD_LENGTH, min = 1), max = Limits.MAX_KEYWORDS),
                    "blockedChannels" to array(text(200, min = 1), max = Limits.MAX_BLOCKED_CHANNELS),
                    "minDurationSec" to buildJsonObject {
                        put("type", "integer")
                        put("minimum", 0)
                        put("maximum", Limits.MAX_MIN_DURATION_SEC)
                    }
                )
            )
        )
        put("Query", querySchema(catalog))
        put("FeedRule", feedRuleSchema())
        put("RuleMatch", ruleMatchSchema())
        put(
            "Screen",
            obj(
                required = listOf("id", "title", "root"),
                properties = mapOf(
                    "id" to ref("Id"),
                    "title" to text(Limits.MAX_SCREEN_TITLE, min = 1),
                    "params" to array(ref("ScreenParam"), max = Limits.MAX_SCREEN_PARAMS),
                    "root" to ref("Node")
                )
            )
        )
        put(
            "ScreenParam",
            obj(
                required = listOf("name"),
                properties = mapOf(
                    "name" to ref("Id"),
                    "required" to type("boolean"),
                    "default" to type("string")
                ),
                description = "Read with {\"ref\": \"screen.param.<name>\"} in query params and action args. " +
                    "Only an optional param may have a default (at most 200 characters); it fills the param " +
                    "when the screen opens without a value and before a SearchBar writes it."
            )
        )
        put(
            "CollectionType",
            obj(
                required = listOf("id", "name"),
                properties = mapOf(
                    "id" to ref("Id"),
                    "name" to text(Limits.MAX_COLLECTION_NAME, min = 1),
                    "fields" to array(ref("CollectionField"), max = Limits.MAX_COLLECTION_FIELDS)
                )
            )
        )
        put(
            "CollectionField",
            obj(
                required = listOf("key", "type"),
                properties = mapOf(
                    "key" to ref("Id"),
                    "type" to enumOf(CollectionFieldType.entries.map { it.name.lowercase() }),
                    "values" to array(text(60, min = 1, description = "Enum only; required there."), max = Limits.MAX_ENUM_VALUES)
                )
            )
        )
        put(
            "VideoScreen",
            obj(
                properties = mapOf(
                    "sections" to buildJsonObject {
                        put("type", "array")
                        put("items", enumOf(VideoSection.entries.map { it.name.lowercase() }))
                        put("minItems", 1)
                        put("uniqueItems", true)
                        put("description", "Ordered sections; player is required. Defaults to all five.")
                    },
                    "player" to ref("Player"),
                    "showLikeCounts" to type("boolean")
                )
            )
        )
        put(
            "Moment",
            obj(
                properties = mapOf(
                    "from" to text(TIME_LENGTH, min = TIME_LENGTH),
                    "to" to text(TIME_LENGTH, min = TIME_LENGTH),
                    "days" to array(enumOf(Weekday.entries.map { it.name.lowercase() })),
                    "network" to enumOf(NetworkKind.entries.map { it.name.lowercase() }),
                    "screen" to enumOf(ScreenPower.entries.map { it.name.lowercase() })
                ),
                description = "Every field given must hold. from and to are local HH:mm, come together and may cross midnight."
            )
        )
        put(
            "Mode",
            obj(
                required = listOf("id", "name", "when"),
                properties = mapOf(
                    "id" to ref("Id"),
                    "name" to text(Limits.MAX_WORKFLOW_NAME, min = 1),
                    "enabled" to type("boolean"),
                    "when" to ref("Moment"),
                    "theme" to ref("Theme"),
                    "show" to array(ref("Id")),
                    "hide" to array(ref("Id")),
                    "settings" to obj(properties = mapOf("autoplayNext" to type("boolean")))
                ),
                description = "What is different while a moment holds. It goes back by itself."
            )
        )
        put(
            "Workflow",
            obj(
                required = listOf("id", "name", "trigger", "actions"),
                properties = mapOf(
                    "id" to ref("Id"),
                    "name" to text(Limits.MAX_WORKFLOW_NAME, min = 1),
                    "enabled" to type("boolean"),
                    "trigger" to ref("WorkflowTrigger"),
                    "conditions" to array(ref("WorkflowCondition"), max = Limits.MAX_WORKFLOW_CONDITIONS),
                    "actions" to array(ref("ActionSpec"), min = 1, max = Limits.MAX_WORKFLOW_ACTIONS)
                ),
                description = "One event trigger, fixed conditions and ordered core actions."
            )
        )
        put(
            "WorkflowTrigger",
            obj(
                required = listOf("event"),
                properties = mapOf("event" to enumOf(catalog.events.map { it.name }))
            )
        )
        put(
            "WorkflowCondition",
            buildJsonObject {
                putJsonArray("oneOf") {
                    add(
                        condition(
                            "inCollectionOfType",
                            "type" to ref("Id"),
                            description = "The video is in a collection of this declared type."
                        )
                    )
                    add(
                        condition(
                            "inCollection",
                            "collectionId" to text(200, min = 1),
                            description = "The video is in this collection."
                        )
                    )
                    add(
                        condition(
                            "changeIs",
                            "change" to enumOf(CollectionChange.entries.map { it.name.replaceFirstChar(Char::lowercase) }),
                            description = "Only with collection.changed: what happened. With it, inCollection means the changed collection."
                        )
                    )
                    add(
                        condition(
                            "countAtLeast",
                            "count" to buildJsonObject {
                                put("type", "integer")
                                put("minimum", 1)
                            },
                            description = "Only with an event that has count (video.skipped): it is at least this."
                        )
                    )
                    add(
                        condition(
                            "fieldEquals",
                            "key" to ref("Id"),
                            "value" to text(200, min = 1),
                            description = "The video's item field equals value."
                        )
                    )
                    add(
                        condition(
                            "watchStateIs",
                            "state" to enumOf(WatchState.entries.map { it.name.lowercase() }),
                            description = "The video's watch state is this."
                        )
                    )
                    add(condition("notInAnyCollection", description = "The video is in none of the user's collections."))
                    add(condition("moment", "when" to ref("Moment"), description = "The moment holds when the event happens."))
                    add(condition("videoMatches", "match" to ref("RuleMatch"), description = "The video fits, as in a feed rule."))
                    add(
                        condition(
                            "settingEnabled",
                            "key" to enumOf(WorkflowSettingsKeys.all.toList()),
                            description = "An app preference is on."
                        )
                    )
                }
            }
        )
        put(
            "Player",
            obj(
                properties = mapOf(
                    "defaultSpeed" to buildJsonObject {
                        put("type", "number")
                        put("minimum", 0.25)
                        put("maximum", 3.0)
                    },
                    "doubleTapSeekSec" to buildJsonObject {
                        put("type", "integer")
                        put("minimum", 5)
                        put("maximum", 60)
                    },
                    "holdSpeed" to buildJsonObject {
                        put("type", "number")
                        put("minimum", 0)
                        put("maximum", 3)
                        put("description", "Speed while the video is held, 1.25 to 3. 0 is off.")
                    },
                    "shortsPlayer" to buildJsonObject {
                        put("type", "boolean")
                        put("description", "Shorts open full screen and swipe to the next. false opens them like other videos.")
                    }
                )
            )
        )
        put(
            "Node",
            buildJsonObject {
                putJsonArray("oneOf") {
                    add(ref("Container"))
                    ComponentRegistry.components.forEach { add(ref("Component_${it.name}")) }
                }
            }
        )
        put(
            "Container",
            obj(
                required = listOf("type", "id", "kind"),
                description = ComponentRegistry.containers.joinToString(" ") { "${it.kind.name.lowercase()}: ${it.description}" },
                properties = mapOf(
                    "type" to buildJsonObject { put("const", "container") },
                    "id" to ref("Id"),
                    "kind" to enumOf(ComponentRegistry.containers.map { it.kind.name.lowercase() }),
                    "title" to text(ComponentRegistry.MAX_SECTION_TITLE, min = 1, description = "Section only."),
                    "columns" to buildJsonObject {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", 4)
                        put("description", "Grid only.")
                    },
                    "children" to array(ref("Node"))
                )
            )
        )
        ComponentRegistry.components.forEach { descriptor ->
            put("Component_${descriptor.name}", componentSchema(descriptor))
        }
        put(
            "ActionSpec",
            obj(
                required = listOf("action"),
                properties = mapOf(
                    "action" to enumOf(catalog.actions.map { it.name }),
                    "args" to buildJsonObject {
                        put("type", "object")
                        put(
                            "additionalProperties",
                            buildJsonObject {
                                putJsonArray("anyOf") {
                                    add(type("string"))
                                    add(type("number"))
                                    add(type("boolean"))
                                    add(ref("Ref"))
                                    add(
                                        buildJsonObject {
                                            put("type", "object")
                                            put("description", "navigate params: name to literal or ref.")
                                            put(
                                                "additionalProperties",
                                                buildJsonObject {
                                                    putJsonArray("anyOf") {
                                                        add(type("string"))
                                                        add(ref("Ref"))
                                                    }
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    }
                ),
                description = "A catalog action. navigate takes screen (a screen or tab id) and optional params ({name: literal or ref})."
            )
        )
        put(
            "Ref",
            buildJsonObject {
                put("type", "object")
                put("required", JsonArray(listOf(JsonPrimitive("ref"))))
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "ref",
                            buildJsonObject {
                                put("type", "string")
                                put("pattern", "^(item|screen\\.param|event)\\.[A-Za-z0-9_-]+$")
                            }
                        )
                    }
                )
                put("additionalProperties", false)
                put(
                    "description",
                    "A value read from the tapped row (item.*), the screen's params (screen.param.*) " +
                        "or a workflow event (event.*)."
                )
            }
        )
        put(
            "LabelledAction",
            obj(
                required = listOf("label", "action"),
                properties = mapOf("label" to text(40, min = 1), "action" to ref("ActionSpec"))
            )
        )
        put(
            "ItemAction",
            obj(
                required = listOf("label", "action"),
                properties = mapOf("label" to text(ComponentRegistry.MAX_ACTION_LABEL, min = 1), "action" to ref("ActionSpec")),
                description = "One entry of a list card's overflow menu; up to three per node."
            )
        )
        put(
            "Patch",
            obj(
                required = listOf("ops"),
                properties = mapOf("ops" to array(ref("PatchOp"), min = 1, max = Limits.MAX_PATCH_OPS))
            )
        )
        put("PatchOp", buildJsonObject { putJsonArray("oneOf") { patchOps().forEach { add(it) } } })
    }

    private fun componentSchema(descriptor: ComponentDescriptor): JsonObject {
        val props = descriptor.props.associate { prop -> prop.name to propSchema(prop) }
        val properties = buildMap {
            put("type", buildJsonObject { put("const", "component") })
            put("id", ref("Id"))
            put("component", buildJsonObject { put("const", descriptor.name) })
            put("props", obj(properties = props, required = descriptor.requiredProps.toList()))
            if (descriptor.rowTypes.isNotEmpty()) {
                put(
                    "data",
                    buildJsonObject {
                        put("type", "string")
                        put(
                            "description",
                            "Name of a data source returning ${descriptor.rowTypes.joinToString {
                                it.name.lowercase()
                            }} rows."
                        )
                    }
                )
            }
            if (descriptor.itemClick) put("onItemClick", ref("ActionSpec"))
            if (descriptor.itemActions) put("itemActions", array(ref("ItemAction"), max = ComponentRegistry.MAX_ITEM_ACTIONS))
        }
        val required = buildList {
            add("type")
            add("id")
            add("component")
            if (descriptor.requiresData) add("data")
            if (descriptor.requiredProps.isNotEmpty()) add("props")
        }
        return obj(required = required, properties = properties, description = descriptor.description)
    }

    private fun propSchema(prop: PropDescriptor): JsonObject {
        val base: JsonObject = when (val type = prop.type) {
            PropType.Bool -> type("boolean")

            is PropType.IntRange -> buildJsonObject {
                put("type", "integer")
                put("minimum", type.min)
                put("maximum", type.max)
            }

            is PropType.Enum -> enumOf(type.values)

            is PropType.Text -> text(type.maxLength)

            is PropType.LabelledAction -> ref("LabelledAction")

            PropType.Action -> ref("ActionSpec")

            is PropType.Choices -> buildJsonObject {
                put("type", "array")
                put("minItems", type.minItems)
                put("maxItems", type.maxItems)
                put(
                    "items",
                    obj(
                        required = listOf("label", "value"),
                        properties = mapOf("label" to text(type.maxLabelLength), "value" to text(type.maxValueLength))
                    )
                )
            }
        }
        return JsonObject(
            base + buildMap<String, JsonElement> {
                put("description", JsonPrimitive(prop.description))
                prop.default?.let { put("default", it) }
            }
        )
    }

    private fun querySchema(catalog: CapabilityCatalog): JsonObject {
        val filterNames = catalog.sources.flatMap { s -> s.filters.map { it.name } }.distinct()
        val filterProps = filterNames.associateWith { name ->
            when (name) {
                "durationMinSec", "durationMaxSec" -> buildJsonObject {
                    put("type", "integer")
                    put("minimum", 0)
                }

                "uploadedWithinDays" -> buildJsonObject {
                    put("type", "integer")
                    put("minimum", 1)
                }

                "isShort", "isLive", "completed" -> type("boolean")

                "watchState" -> enumOf(listOf("unwatched", "inProgress", "completed"))

                "channelSet" -> enumOf(listOf("mostWatched", "neverWatched", "subscribed"))

                "inCollection", "channelInCollection" -> type("string")

                "titleAllCaps" -> type("boolean")

                "fieldEquals" -> buildJsonObject {
                    put("type", "object")
                    put("additionalProperties", type("string"))
                }

                else -> array(text(200, min = 1))
            }
        }
        val maxLimit = catalog.sources.maxOf { it.maxLimit }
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
                "params" to buildJsonObject {
                    put("type", "object")
                    put(
                        "additionalProperties",
                        buildJsonObject {
                            putJsonArray("anyOf") {
                                add(type("string"))
                                add(ref("Ref"))
                            }
                        }
                    )
                    put("description", "Source params. Values are strings or screen.param refs.")
                },
                "filters" to obj(properties = filterProps),
                "sort" to obj(
                    required = listOf("field"),
                    properties = mapOf("field" to type("string"), "descending" to type("boolean"))
                ),
                "limit" to buildJsonObject {
                    put("type", "integer")
                    put("minimum", 1)
                    put("maximum", maxLimit)
                },
                "rules" to array(ref("FeedRule"), max = FeedRule.MAX_RULES),
                "hold" to enumOf(listOf("day"))
            )
        )
    }

    private fun ruleMatchSchema(): JsonObject {
        val seconds = buildJsonObject {
            put("type", "integer")
            put("minimum", 0)
        }
        return obj(
            description = "Every field given must hold. about: whole words in the title, channel or topic.",
            properties = mapOf(
                "about" to array(text(60, min = 1), max = FeedRule.MAX_TERMS),
                "channels" to array(text(200, min = 1), max = FeedRule.MAX_CHANNELS),
                "channelSet" to enumOf(listOf("mostWatched", "neverWatched", "subscribed")),
                "durationMinSec" to seconds,
                "durationMaxSec" to seconds,
                "uploadedWithinDays" to buildJsonObject {
                    put("type", "integer")
                    put("minimum", 1)
                }
            )
        )
    }

    private fun feedRuleSchema(): JsonObject = obj(
        required = listOf("id"),
        description = "recommended only: less (at most 1 in 10), more (at least 4 in 10) or one in every N of what matches. " +
            "Exactly one of amount and every.",
        properties = mapOf(
            "id" to ref("Id"),
            "match" to ref("RuleMatch"),
            "amount" to enumOf(listOf("less", "more")),
            "every" to buildJsonObject {
                put("type", "integer")
                put("minimum", FeedRule.EVERY.first)
                put("maximum", FeedRule.EVERY.last)
            },
            "from" to obj(
                required = listOf("source"),
                description = "Where matching videos also come from.",
                properties = mapOf(
                    "source" to enumOf(FeedRule.SOURCES.toList()),
                    "params" to buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", type("string"))
                    }
                )
            )
        )
    )

    private const val TIME_LENGTH = 5

    private fun patchOps(): List<JsonObject> = listOf(
        op(
            "set_props",
            "Merge props into a component, or title/columns into a container. null resets a key.",
            "id" to ref("Id"),
            "props" to type("object")
        ),
        op(
            "insert",
            "Insert a node under a container; index is clamped, absent appends.",
            "parentId" to ref("Id"),
            "node" to ref("Node"),
            "index" to type("integer"),
            required = listOf("parentId", "node")
        ),
        op(
            "move",
            "Move a node to a container; index is clamped, absent appends.",
            "id" to ref("Id"),
            "parentId" to ref("Id"),
            "index" to type("integer"),
            required = listOf("id", "parentId")
        ),
        op("remove", "Remove a node and its children.", "id" to ref("Id")),
        op("add_screen", "Add a screen.", "screen" to ref("Screen"), "index" to type("integer"), required = listOf("screen")),
        op("remove_screen", "Remove a screen.", "id" to ref("Id")),
        op(
            "set_screen_params",
            "Replace a screen's params.",
            "screen" to ref("Id"),
            "params" to array(ref("ScreenParam"), max = Limits.MAX_SCREEN_PARAMS),
            required = listOf("screen", "params")
        ),
        op("set_data_source", "Add or replace a data source.", "name" to ref("Id"), "query" to ref("Query")),
        op(
            "tune_feed",
            "Add or replace rules of a For you data source by id; remove drops rules by id.",
            "name" to ref("Id"),
            "rules" to array(ref("FeedRule"), max = FeedRule.MAX_RULES),
            "remove" to array(ref("Id")),
            required = listOf("name")
        ),
        op("remove_data_source", "Remove a data source.", "name" to ref("Id")),
        op("set_theme", "Merge theme fields.", "theme" to ref("Theme")),
        op("set_navigation", "Merge navigation fields (tabs replaces the whole list).", "navigation" to type("object")),
        op("set_content_rules", "Merge content rule fields.", "rules" to ref("ContentRules")),
        op("set_video_screen", "Merge the video screen; player merges key by key, sections replaces.", "videoScreen" to ref("VideoScreen")),
        op("upsert_collection_type", "Add or replace a collection type.", "collectionType" to ref("CollectionType")),
        op("remove_collection_type", "Remove a collection type; collections and fields are kept.", "id" to ref("Id")),
        op("upsert_workflow", "Add or replace a workflow by id.", "workflow" to ref("Workflow")),
        op("remove_workflow", "Remove a workflow; user data is untouched.", "id" to ref("Id")),
        op("set_mode", "Add a mode, or replace the one with its id.", "mode" to ref("Mode")),
        op("remove_mode", "Remove a mode.", "id" to ref("Id"))
    )

    private fun condition(name: String, vararg fields: Pair<String, JsonObject>, description: String): JsonObject = obj(
        required = listOf("condition") + fields.map { it.first },
        description = description,
        properties = mapOf("condition" to buildJsonObject { put("const", name) }) + fields.toMap()
    )

    private fun op(name: String, description: String, vararg fields: Pair<String, JsonObject>, required: List<String>? = null): JsonObject =
        obj(
            required = listOf("op") + (required ?: fields.map { it.first }),
            description = description,
            properties = mapOf("op" to buildJsonObject { put("const", name) }) + fields.toMap()
        )

    // -------------------------------------------------------------------------------------------

    private fun obj(properties: Map<String, JsonObject>, required: List<String> = emptyList(), description: String? = null): JsonObject =
        buildJsonObject {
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
