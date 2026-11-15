package com.morphix.runtime.definition

import com.morphix.core.api.Query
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
internal fun withHomeRoot(root: Node, extraSources: Map<String, Query> = emptyMap()): Experience {
    val base = defaultExperience()
    return base.copy(
        dataSources = base.dataSources + extraSources,
        screens = listOf(base.screens.single().copy(root = root)),
    )
}

internal val feedQuery = Query(Sources.FEED, limit = 20)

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
