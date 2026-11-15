package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class MigrationsTest {

    private val v1 = ExperienceCodec.encode(defaultExperience())

    @Test
    fun `current version decodes without steps`() {
        assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v1))
    }

    @Test
    fun `newer version is rejected`() {
        val newer = v1.replace("\"schemaVersion\":1", "\"schemaVersion\":7")
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode(newer))
        assertEquals(DefinitionErrorCodes.SCHEMA_TOO_NEW, failed.errors.single().code)
    }

    @Test
    fun `older than supported is rejected`() {
        val older = v1.replace("\"schemaVersion\":1", "\"schemaVersion\":0")
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode(older))
        assertEquals(DefinitionErrorCodes.SCHEMA_UNSUPPORTED, failed.errors.single().code)
    }

    @Test
    fun `missing version is a decode error`() {
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode("""{"navigation":{}}"""))
        assertEquals(DefinitionErrorCodes.DECODE_FAILED, failed.errors.single().code)
    }

    @Test
    fun `an older version migrates through the chain`() {
        // A hypothetical v0 that called contentRules "filters". The chain renames it and bumps the
        // version, then the current classes decode it.
        val v0 = Json.parseToJsonElement(v1).jsonObject.let { obj ->
            val rules = obj["contentRules"] ?: JsonObject(emptyMap())
            JsonObject(obj - "contentRules" + ("filters" to rules) + ("schemaVersion" to JsonPrimitive(0)))
        }
        val migrations = ExperienceMigrations(
            steps = mapOf(0 to MigrationStep { json -> JsonObject(json - "filters" + ("contentRules" to json["filters"]!!)) }),
            oldestSupported = 0,
        )
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v0.toString(), migrations)).value
        assertEquals(defaultExperience(), decoded)
    }

    @Test
    fun `a gap in the chain is rejected`() {
        val v0 = v1.replace("\"schemaVersion\":1", "\"schemaVersion\":0")
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode(v0, ExperienceMigrations(oldestSupported = 0)))
        assertEquals(DefinitionErrorCodes.SCHEMA_UNSUPPORTED, failed.errors.single().code)
    }
}

class ContentRulesTest {

    private val rules = ContentRules(
        hideShorts = true,
        blockedKeywords = listOf("spoiler"),
        blockedChannels = listOf("UC_blocked"),
        minDurationSec = 60,
    )

    @Test
    fun `rules merge into every discovery source`() {
        DISCOVERY_SOURCES.forEach { source ->
            val merged = rules.applyTo(Query(source)).filters
            assertEquals(false, merged.isShort, source)
            assertEquals(listOf("spoiler"), merged.titleContainsNone)
            assertEquals(listOf("UC_blocked"), merged.channelNotIn)
            assertEquals(60L, merged.durationMinSec)
        }
    }

    @Test
    fun `rules never touch the user's own sources`() {
        listOf(Sources.HISTORY, Sources.COLLECTION, Sources.COLLECTIONS, Sources.SUBSCRIPTIONS).forEach { source ->
            val query = Query(source, filters = VideoFilters(isShort = true))
            assertSame(query, rules.applyTo(query), source)
        }
    }

    @Test
    fun `rules win over the data source`() {
        val wantsShorts = Query(Sources.FEED, filters = VideoFilters(isShort = true, durationMinSec = 10, titleContainsNone = listOf("x", "spoiler")))
        val merged = rules.applyTo(wantsShorts).filters
        assertEquals(false, merged.isShort)
        assertEquals(60L, merged.durationMinSec)
        assertEquals(listOf("x", "spoiler"), merged.titleContainsNone)
    }

    @Test
    fun `a stricter data source floor is kept`() {
        val strict = Query(Sources.FEED, filters = VideoFilters(durationMinSec = 600))
        assertEquals(600L, rules.applyTo(strict).filters.durationMinSec)
    }

    @Test
    fun `empty rules return the same query`() {
        val query = Query(Sources.FEED)
        assertSame(query, ContentRules().applyTo(query))
    }
}
