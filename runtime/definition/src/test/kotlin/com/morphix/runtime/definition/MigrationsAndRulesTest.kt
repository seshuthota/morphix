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
import kotlin.test.assertTrue

class MigrationsTest {

    private val v1 = v1Json()
    private val v2 = ExperienceCodec.encode(defaultExperience())

    @Test
    fun `current version decodes without steps`() {
        assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v2))
    }

    @Test
    fun `newer version is rejected`() {
        val newer = v2.replace("\"schemaVersion\":$SCHEMA_VERSION", "\"schemaVersion\":7")
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode(newer))
        assertEquals(DefinitionErrorCodes.SCHEMA_TOO_NEW, failed.errors.single().code)
    }

    @Test
    fun `v4 upgrades to v5 without changing a customised definition`() {
        // A v4 Home with only the two original sections: the upgrade must not add the new stock ones.
        val home = defaultExperience().screen(DefaultIds.HOME)!!
        val root = home.root as Node.Container
        val oldRoot = root.copy(
            children = root.children.filter { it.id == DefaultIds.CONTINUE_SECTION || it.id == DefaultIds.FOR_YOU_SECTION },
        )
        val v4 = defaultExperience(theme = ThemeSpec()).let { e ->
            e.copy(
                schemaVersion = 4,
                navigation = e.navigation.copy(labels = NavLabels.Always),
                dataSources = e.dataSources - DefaultIds.FOR_YOU_SOURCE - DefaultIds.TRENDING_SOURCE,
                screens = e.screens.map { if (it.id == DefaultIds.HOME) it.copy(root = oldRoot) else it },
            )
        }
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(ExperienceCodec.encode(v4))).value
        assertEquals(v4.copy(schemaVersion = SCHEMA_VERSION), decoded)
        assertEquals(ThemeSpec(), decoded.theme)
        assertEquals(NavLabels.Always, decoded.navigation.labels)
    }

    @Test
    fun `older than supported is rejected`() {
        val older = v1.replace("\"schemaVersion\": 1", "\"schemaVersion\": 0")
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode(older))
        assertEquals(DefinitionErrorCodes.SCHEMA_UNSUPPORTED, failed.errors.single().code)
    }

    @Test
    fun `missing version is a decode error`() {
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode("""{"navigation":{}}"""))
        assertEquals(DefinitionErrorCodes.DECODE_FAILED, failed.errors.single().code)
    }

    @Test
    fun `v1 upgrades to v2 with a Library screen and a Settings navigate target`() {
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v1)).value
        assertEquals(SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(DefaultIds.LIBRARY, decoded.navigation.tabs.single { it.id == "library" }.screen)
        assertTrue(decoded.screen(DefaultIds.LIBRARY) != null)
        assertTrue(decoded.screen(DefaultIds.COLLECTION_SCREEN) != null)
        assertTrue(decoded.screen(DefaultIds.COLLECTION_SCREEN)!!.params.single().required)
        assertTrue(decoded.dataSources.containsKey(DefaultIds.LIBRARY_HISTORY_SOURCE))
        assertTrue(decoded.dataSources.containsKey(DefaultIds.COLLECTION_ITEMS_SOURCE))
        assertEquals(VideoScreenSpec(), decoded.videoScreen)

        val emptyAction = VideoListSpec.of(decoded.screen(DefaultIds.HOME)!!.root.components().single()).emptyAction!!
        assertEquals(NativeScreens.SETTINGS, (emptyAction.action.args["screen"] as JsonPrimitive).content)
        decoded.assertValid()
    }

    @Test
    fun `v1 upgrade keeps ids unique when the user already used the defaults`() {
        val taken = v1.replace(
            "\"screens\": [",
            "\"screens\": [{\"id\":\"library\",\"title\":\"Mine\",\"root\":{\"type\":\"container\",\"id\":\"home_root_extra\",\"kind\":\"column\",\"children\":[]}},",
        ).replace(
            "\"dataSources\": {",
            "\"dataSources\": {\"libraryHistory\":{\"source\":\"history\",\"limit\":5},",
        )
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(taken)).value
        assertEquals("Mine", decoded.screen("library")!!.title)
        assertTrue(decoded.screen("library-2") != null)
        assertTrue(decoded.dataSources.containsKey("libraryHistory-2"))
        decoded.assertValid()
    }

    @Test
    fun `v2 upgrades with both default autoplay workflows`() {
        val v2 = ExperienceCodec.encode(defaultExperience().copy(schemaVersion = 2, workflows = emptyList()))
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v2)).value
        assertEquals(SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(
            listOf(DefaultIds.WORKFLOW_AUTOPLAY, DefaultIds.WORKFLOW_AUTOPLAY_RELATED),
            decoded.workflows.map { it.id },
        )
        assertTrue(decoded.workflows.all { it.trigger.event == "playback.completed" })
        decoded.assertValid()
    }

    @Test
    fun `v2 upgrade keeps an author workflow with the default id`() {
        val own = defaultAutoplayWorkflow().copy(name = "Mine")
        val v2 = ExperienceCodec.encode(defaultExperience().copy(schemaVersion = 2, workflows = listOf(own)))
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v2)).value
        assertEquals("Mine", decoded.workflows.single { it.id == DefaultIds.WORKFLOW_AUTOPLAY }.name)
    }

    @Test
    fun `v3 upgrades to v4 with the related autoplay workflow and keeps the rest`() {
        val track = defaultAutoplayWorkflow().copy(id = "track-autoplay", name = "Track")
        val v3 = ExperienceCodec.encode(defaultExperience().copy(schemaVersion = 3, workflows = listOf(track)))
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v3)).value
        assertEquals(SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(listOf("track-autoplay", DefaultIds.WORKFLOW_AUTOPLAY_RELATED), decoded.workflows.map { it.id })
        assertEquals(defaultRelatedAutoplayWorkflow(), decoded.workflows.last())
        assertEquals(defaultExperience().screens, decoded.screens)
        decoded.assertValid()
    }

    @Test
    fun `v3 upgrade keeps an author workflow with the related id and respects the limit`() {
        val own = defaultRelatedAutoplayWorkflow().copy(name = "Mine")
        val v3 = ExperienceCodec.encode(defaultExperience().copy(schemaVersion = 3, workflows = listOf(own)))
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v3)).value
        assertEquals(listOf("Mine"), decoded.workflows.map { it.name })

        val full = (1..Limits.MAX_WORKFLOWS).map { defaultAutoplayWorkflow().copy(id = "w$it") }
        val atLimit = ExperienceCodec.encode(defaultExperience().copy(schemaVersion = 3, workflows = full))
        val kept = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(atLimit)).value
        assertEquals(Limits.MAX_WORKFLOWS, kept.workflows.size)
        kept.assertValid()
    }

    @Test
    fun `v1 upgrades through every step to the current schema`() {
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v1)).value
        assertEquals(SCHEMA_VERSION, decoded.schemaVersion)
        assertTrue(decoded.workflows.any { it.id == DefaultIds.WORKFLOW_AUTOPLAY })
        assertTrue(decoded.screen(DefaultIds.LIBRARY) != null)
        decoded.assertValid()
    }

    @Test
    fun `a gap in the chain is rejected`() {
        val v0 = v1.replace("\"schemaVersion\": 1", "\"schemaVersion\": 0")
        val failed = assertIs<DecodeResult.Failed>(ExperienceCodec.decode(v0, ExperienceMigrations(oldestSupported = 0)))
        assertEquals(DefinitionErrorCodes.SCHEMA_UNSUPPORTED, failed.errors.single().code)
    }

    @Test
    fun `a custom migration chain runs in order`() {
        val v0 = """{"schemaVersion":0,"navigation":{"tabs":[{"id":"h","screen":"h","label":"H"}],"startScreen":"h"},"filters":{"hideShorts":true},"screens":[{"id":"h","title":"H","root":{"type":"container","id":"r","kind":"column","children":[]}}]}"""
        val migrations = ExperienceMigrations(
            steps = mapOf(0 to MigrationStep { json -> JsonObject(json - "filters" + ("contentRules" to json["filters"]!!)) }),
            current = 1,
            oldestSupported = 0,
        )
        val decoded = assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(v0, migrations)).value
        assertTrue(decoded.contentRules.hideShorts)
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
