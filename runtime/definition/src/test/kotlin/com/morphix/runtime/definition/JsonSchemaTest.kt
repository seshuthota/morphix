package com.morphix.runtime.definition

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.jupiter.api.Test

class JsonSchemaTest {

    private val schema = JsonSchemaGenerator.experienceSchema()
    private val patchSchema = JsonSchemaGenerator.patchSchema()
    private val defs = schema["\$defs"]!!.jsonObject

    @Test
    fun `schema is well formed json with every ref resolvable`() {
        val text = schema.toString()
        Json.parseToJsonElement(text)
        Regex("#/\\\$defs/([A-Za-z_]+)").findAll(text).forEach {
            assertTrue(it.groupValues[1] in defs, "dangling ref ${it.value}")
        }
    }

    @Test
    fun `every component and prop is present`() {
        ComponentRegistry.components.forEach { descriptor ->
            val node = defs["Component_${descriptor.name}"]!!.jsonObject
            val props = node["properties"]!!.jsonObject["props"]!!.jsonObject["properties"]!!.jsonObject
            assertEquals(descriptor.props.map { it.name }.toSet(), props.keys, descriptor.name)
            descriptor.props.forEach { prop ->
                assertTrue(props[prop.name]!!.jsonObject["description"]!!.jsonPrimitive.content.isNotBlank())
            }
        }
        val kinds = defs["Container"]!!.jsonObject["properties"]!!.jsonObject["kind"]!!.jsonObject["enum"]!!.jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(listOf("column", "row", "grid", "section", "tabs"), kinds)
    }

    @Test
    fun `enums and ranges come from the descriptors`() {
        val props = defs["Component_VideoList"]!!.jsonObject["properties"]!!.jsonObject["props"]!!.jsonObject["properties"]!!.jsonObject
        assertEquals(
            listOf("16:9", "4:3", "1:1"),
            props["thumbnailRatio"]!!.jsonObject["enum"]!!.jsonArray.map {
                it.jsonPrimitive.content
            }
        )
        assertEquals(4, props["columns"]!!.jsonObject["maximum"]!!.jsonPrimitive.int)
        assertEquals(50, props["maxItems"]!!.jsonObject["maximum"]!!.jsonPrimitive.int)
    }

    @Test
    fun `no later-phase concepts leak into the schema`() {
        val text = schema.toString() + patchSchema.toString()
        listOf("agent", "llm", "chat", "preset", "prompt")
            .forEach { assertFalse(text.contains(it), "schema mentions $it") }
        val kinds = defs["Container"].toString()
        assertTrue(kinds.contains("\"tabs\""))
        assertTrue(schema.toString().contains("workflow"))
    }

    @Test
    fun `schema covers every schema v2 concept`() {
        listOf(
            "CollectionType",
            "CollectionField",
            "VideoScreen",
            "Player",
            "ScreenParam",
            "ItemAction",
            "Workflow",
            "WorkflowTrigger",
            "WorkflowCondition",
            "Moment",
            "Mode",
        ).forEach {
            assertTrue(it in defs, "missing $it")
        }
        val experience = defs["Experience"]!!.jsonObject["properties"]!!.jsonObject
        assertTrue("collectionTypes" in experience)
        assertTrue("videoScreen" in experience)
        assertTrue("workflows" in experience)
        val screen = defs["Screen"]!!.jsonObject["properties"]!!.jsonObject
        assertTrue("params" in screen)
        val patch = patchSchema.toString()
        listOf(
            "set_video_screen",
            "upsert_collection_type",
            "remove_collection_type",
            "upsert_workflow",
            "remove_workflow",
            "set_mode",
            "remove_mode",
        ).forEach {
            assertTrue(patch.contains(it), "missing op $it")
        }
        val component = defs["Component_VideoList"]!!.jsonObject["properties"]!!.jsonObject
        assertTrue("itemActions" in component)
        assertTrue(defs["Ref"].toString().contains("screen\\\\.param"))
        assertTrue(defs["Ref"].toString().contains("event"))
    }

    @Test
    fun `native screens are listed`() {
        val text = defs["ScreenRef"].toString()
        NativeScreens.all.forEach { assertTrue(text.contains(it)) }
    }

    @Test
    fun `default definition validates against the generated schema`() {
        val element = Json.parseToJsonElement(ExperienceCodec.encode(defaultExperience()))
        val problems = MiniSchema(schema).validate(element)
        assertEquals(emptyList(), problems)
    }

    @Test
    fun `demo patches validate against the patch schema`() {
        DemoPatches.all.forEach { (name, patch) ->
            val element = Json.parseToJsonElement(PatchCodec.encode(patch))
            assertEquals(emptyList(), MiniSchema(patchSchema).validate(element), name)
        }
    }

    @Test
    fun `mini schema catches violations`() {
        val bad = Json.parseToJsonElement(
            ExperienceCodec.encode(defaultExperience()).replace("\"cardStyle\":\"feed\"", "\"cardStyle\":\"huge\""),
        )
        assertTrue(MiniSchema(schema).validate(bad).isNotEmpty())
        val extra = Json.parseToJsonElement(
            ExperienceCodec.encode(
                defaultExperience()
            ).replace("\"schemaVersion\":$SCHEMA_VERSION", "\"schemaVersion\":$SCHEMA_VERSION,\"agents\":[]"),
        )
        assertTrue(MiniSchema(schema).validate(extra).isNotEmpty())
    }
}

/**
 * The subset of JSON Schema the generator emits: `$ref`, `type`, `const`, `enum`, `properties`,
 * `required`, `additionalProperties`, `propertyNames`, `items`, `min/maxItems`, `min/maxLength`,
 * `pattern`, `minimum/maximum`, `maxProperties`, `oneOf`, `anyOf`, `not`.
 */
private class MiniSchema(private val root: JsonObject) {
    private val defs = root["\$defs"]!!.jsonObject

    fun validate(value: JsonElement): List<String> = check(root, value, "$")

    private fun check(schema: JsonObject, value: JsonElement, path: String): List<String> {
        schema["\$ref"]?.let { ref ->
            val name = ref.jsonPrimitive.content.removePrefix("#/\$defs/")
            return check(defs[name]!!.jsonObject, value, path)
        }
        val errors = mutableListOf<String>()
        schema["const"]?.let { if (it != value) errors += "$path: expected const $it" }
        schema["enum"]?.let { if (value !in it.jsonArray) errors += "$path: $value not in enum" }
        schema["type"]?.jsonPrimitive?.content?.let { type ->
            if (!typeMatches(type, value)) return listOf("$path: expected $type, got $value")
        }
        schema["oneOf"]?.jsonArray?.let { options ->
            val passing = options.count { check(it.jsonObject, value, path).isEmpty() }
            if (passing != 1) errors += "$path: oneOf matched $passing"
        }
        schema["anyOf"]?.jsonArray?.let { options ->
            if (options.none { check(it.jsonObject, value, path).isEmpty() }) errors += "$path: anyOf matched none"
        }
        schema["not"]?.jsonObject?.let { if (check(it, value, path).isEmpty()) errors += "$path: matched not" }
        if (value is JsonPrimitive && value.isString) {
            val s = value.content
            schema["minLength"]?.let { if (s.length < it.jsonPrimitive.int) errors += "$path: too short" }
            schema["maxLength"]?.let { if (s.length > it.jsonPrimitive.int) errors += "$path: too long" }
            schema["pattern"]?.let { if (!Regex(it.jsonPrimitive.content).containsMatchIn(s)) errors += "$path: pattern" }
        }
        if (value is JsonPrimitive && !value.isString && value.doubleOrNull != null) {
            val n = value.doubleOrNull!!
            schema["minimum"]?.let { if (n < it.jsonPrimitive.doubleOrNull!!) errors += "$path: below minimum" }
            schema["maximum"]?.let { if (n > it.jsonPrimitive.doubleOrNull!!) errors += "$path: above maximum" }
        }
        if (value is JsonArray) {
            schema["minItems"]?.let { if (value.size < it.jsonPrimitive.int) errors += "$path: too few items" }
            schema["maxItems"]?.let { if (value.size > it.jsonPrimitive.int) errors += "$path: too many items" }
            schema["items"]?.jsonObject?.let { items ->
                value.forEachIndexed { i, item -> errors += check(items, item, "$path[$i]") }
            }
        }
        if (value is JsonObject) {
            val properties = schema["properties"]?.jsonObject ?: JsonObject(emptyMap())
            schema["required"]?.jsonArray?.forEach { key ->
                if (key.jsonPrimitive.content !in value) errors += "$path: missing ${key.jsonPrimitive.content}"
            }
            schema["maxProperties"]?.let { if (value.size > it.jsonPrimitive.int) errors += "$path: too many properties" }
            schema["propertyNames"]?.jsonObject?.let { names ->
                value.keys.forEach { errors += check(names, JsonPrimitive(it), "$path.<$it>") }
            }
            value.forEach { (key, child) ->
                val propertySchema = properties[key]?.jsonObject
                when {
                    propertySchema != null -> errors += check(propertySchema, child, "$path.$key")

                    schema["additionalProperties"] is JsonObject ->
                        errors += check(schema["additionalProperties"]!!.jsonObject, child, "$path.$key")

                    schema["additionalProperties"]?.jsonPrimitive?.booleanOrNull == false && schema["properties"] != null ->
                        errors += "$path: unexpected $key"
                }
            }
        }
        return errors
    }

    private fun typeMatches(type: String, value: JsonElement): Boolean = when (type) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value is JsonPrimitive && value.isString
        "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        "integer" -> value is JsonPrimitive && !value.isString && value.longOrNull != null
        "number" -> value is JsonPrimitive && !value.isString && value.doubleOrNull != null
        "null" -> value is JsonNull
        else -> false
    }
}
