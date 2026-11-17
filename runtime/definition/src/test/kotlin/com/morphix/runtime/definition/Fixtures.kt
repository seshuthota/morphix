package com.morphix.runtime.definition

import com.morphix.core.api.Sources
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.assertTrue
import kotlin.test.fail

internal fun props(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(
    pairs.associate { (k, v) ->
        k to when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is String -> JsonPrimitive(v)
            is JsonObject -> v
            else -> error("unsupported $v")
        }
    },
)

internal fun ref(path: String) = buildJsonObject { put("ref", path) }

internal fun videoList(id: String, data: String?, vararg p: Pair<String, Any?>) =
    Node.Component(id, ComponentNames.VIDEO_LIST, props(*p), data)

internal fun section(id: String, title: String, vararg children: Node) =
    Node.Container(id, ContainerKind.Section, title = title, children = children.toList())

internal fun column(id: String, vararg children: Node) =
    Node.Container(id, ContainerKind.Column, children = children.toList())

internal fun row(id: String, vararg children: Node) =
    Node.Container(id, ContainerKind.Row, children = children.toList())

internal fun grid(id: String, columns: Int, vararg children: Node) =
    Node.Container(id, ContainerKind.Grid, columns = columns, children = children.toList())

internal fun text(id: String, value: String) =
    Node.Component(id, ComponentNames.TEXT, props("text" to value))

/** The default experience with Home's root replaced. */
internal fun withHomeRoot(root: Node, extraSources: Map<String, QuerySpec> = emptyMap()): Experience {
    val base = defaultExperience()
    return base.copy(
        dataSources = base.dataSources + extraSources,
        screens = base.screens.map { if (it.id == DefaultIds.HOME) it.copy(root = root) else it },
    )
}

internal val feedQuery = QuerySpec.of(Sources.FEED, limit = 20)

internal fun Experience.errors() = ExperienceValidator.validate(this)

internal fun Experience.assertValid() {
    val errors = errors()
    assertTrue(errors.isEmpty(), "expected valid, got $errors")
}

internal fun Experience.assertError(code: String, target: String? = null) {
    val errors = errors()
    val match = errors.any { it.code == code && (target == null || it.targetId == target) }
    if (!match) fail("expected $code${target?.let { " on $it" } ?: ""}, got $errors")
}

internal fun PatchResult.applied(): Experience = when (this) {
    is PatchResult.Applied -> experience
    is PatchResult.Rejected -> fail("expected applied, got $errors")
}

internal fun PatchResult.rejectedCodes(): List<String> = when (this) {
    is PatchResult.Applied -> fail("expected rejection")
    is PatchResult.Rejected -> errors.map { it.code }
}


/** A real schema-v1 definition: one Home screen, a `native.library` tab and navigate target. */
internal fun v1Json(): String = """
{
  "schemaVersion": 1,
  "navigation": {
    "tabs": [
      {"id": "home", "screen": "home", "label": "Home"},
      {"id": "library", "screen": "native.library", "label": "Library", "icon": "library"}
    ],
    "startScreen": "home"
  },
  "dataSources": {
    "latest": {"source": "feed", "sort": {"field": "uploadedAt"}, "limit": 50}
  },
  "screens": [
    {
      "id": "home",
      "title": "Morphix",
      "root": {
        "type": "container",
        "id": "home_root",
        "kind": "column",
        "children": [
          {
            "type": "component",
            "id": "for_you_list",
            "component": "VideoList",
            "props": {
              "whenEmpty": "message",
              "emptyMessage": "Import your subscriptions.",
              "emptyAction": {
                "label": "Import subscriptions",
                "action": {"action": "navigate", "args": {"screen": "native.library"}}
              }
            },
            "data": "latest"
          }
        ]
      }
    }
  ]
}
""".trimIndent()
