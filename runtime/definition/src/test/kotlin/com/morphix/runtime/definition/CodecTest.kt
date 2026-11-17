package com.morphix.runtime.definition

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CodecTest {

    @Test
    fun `default definition is valid`() {
        defaultExperience().assertValid()
    }

    @Test
    fun `default definition round-trips to identical bytes`() {
        val json = ExperienceCodec.encode(defaultExperience())
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(json)).value
        assertEquals(defaultExperience(), decoded)
        assertEquals(json, ExperienceCodec.encode(decoded))
    }

    @Test
    fun `canonical encoding omits values equal to their defaults`() {
        // The stock theme is written out on purpose; a plain theme is all defaults.
        val json = ExperienceCodec.encode(defaultExperience(theme = ThemeSpec()))
        listOf(
            "\"theme\"",
            "\"contentRules\"",
            "\"collectionTypes\"",
            "\"videoScreen\"",
            "\"titleContainsAny\"",
            "\"channelIn\"",
            "\"fieldEquals\"",
            "\"blockedKeywords\"",
        ).forEach {
            assertTrue(!json.contains(it), "expected $it to be omitted from $json")
        }
        assertTrue(json.contains("\"schemaVersion\":5"))
        assertTrue(json.contains("\"tabs\""))
    }

    @Test
    fun `decoding accepts both canonical and fully expanded json`() {
        val canonical = ExperienceCodec.encode(defaultExperience())
        val expanded = kotlinx.serialization.json.Json(DefinitionJson) {
            encodeDefaults = true
        }.encodeToString(Experience.serializer(), defaultExperience())
        assertTrue(expanded.length > canonical.length)
        assertEquals(defaultExperience(), assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(expanded)).value)
    }

    @Test
    fun `pretty encoding decodes to the same value`() {
        val pretty = ExperienceCodec.encodePretty(defaultExperience())
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(pretty)).value
        assertEquals(defaultExperience(), decoded)
    }

    @Test
    fun `unknown keys are rejected, including later-phase concepts`() {
        val json = ExperienceCodec.encode(defaultExperience())
        listOf("triggers", "presets", "agent").forEach { key ->
            val element = kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject
            val withKey = JsonObject(element + (key to JsonObject(emptyMap())))
            val result = ExperienceCodec.decode(withKey.toString())
            val failed = assertIs<DecodeResult.Failed>(result, key)
            assertEquals(DefinitionErrorCodes.DECODE_FAILED, failed.errors.single().code)
        }
    }

    @Test
    fun `tabs container kind decodes`() {
        val json = ExperienceCodec.encode(defaultExperience()).replace("\"kind\":\"section\"", "\"kind\":\"tabs\"")
        assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(json))
    }

    @Test
    fun `malformed json is a structured error`() {
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode("{not json"))
        assertEquals(DefinitionErrorCodes.DECODE_FAILED, failed.errors.single().code)
    }

    @Test
    fun `decodeValid reports validation errors`() {
        val broken = defaultExperience().copy(navigation = Navigation(emptyList(), "home"))
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decodeValid(ExperienceCodec.encode(broken)))
        assertTrue(failed.errors.any { it.code == DefinitionErrorCodes.NO_TABS })
    }

    @Test
    fun `patch json decodes with op discriminator`() {
        val json = """{"ops":[{"op":"set_props","id":"for_you_list","props":{"cardStyle":"compact"}}]}"""
        val patch = assertIs<DecodeResult.Ok<Patch>>(PatchCodec.decode(json)).value
        val op = assertIs<PatchOp.SetProps>(patch.ops.single())
        assertEquals(JsonPrimitive("compact"), op.props["cardStyle"])
        assertEquals(json, PatchCodec.encode(patch))
    }

    @Test
    fun `unknown op is a decode error`() {
        val failed = assertIs<DecodeResult.Failed>(PatchCodec.decode("""{"ops":[{"op":"upsert_workflow"}]}"""))
        assertEquals(DefinitionErrorCodes.DECODE_FAILED, failed.errors.single().code)
    }
}
