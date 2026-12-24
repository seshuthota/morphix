package com.morphix.runtime.engine

import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionErrorCodes
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.ExperienceCodec
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.SCHEMA_VERSION
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.findNode
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class DefinitionEngineTest {

    private var ids = 0
    private val store = FakeStore()
    private val engine = DefinitionEngine(store, clock = { 1_000L + ids }, newId = { "v${ids++}" })

    @Test
    fun `nothing is published before start`() {
        assertNull(engine.current)
    }

    @Test
    fun `empty store is seeded once with the provided theme`() = runTest {
        val report = engine.start { defaultExperience(ThemeSpec(mode = ThemeMode.Dark, dynamicColor = false)) }
        assertIs<LoadReport.Seeded>(report)
        assertEquals(ThemeMode.Dark, engine.current!!.theme.mode)
        assertEquals(VersionSource.Default, store.head()!!.source)
        assertEquals(1, store.commits)

        // A second engine over the same store loads the head and never re-seeds.
        val again = DefinitionEngine(store)
        assertIs<LoadReport.Head>(again.start { error("must not seed") })
        assertEquals(ThemeMode.Dark, again.current!!.theme.mode)
        assertEquals(1, store.commits)
    }

    @Test
    fun `start is idempotent`() = runTest {
        val first = engine.start()
        assertEquals(first, engine.start())
        assertEquals(1, store.commits)
    }

    @Test
    fun `apply commits a child of the head and publishes`() = runTest {
        engine.start()
        val result = assertIs<ApplyResult.Committed>(engine.apply(DemoPatches.hideShorts, summary = "Hide Shorts"))
        assertTrue(engine.current!!.contentRules.hideShorts)
        assertEquals(result.versionId, store.headId)
        assertEquals("v0", store.head()!!.parentId)
        assertEquals("Hide Shorts", engine.state.value.head!!.summary)
        assertTrue(engine.state.value.canUndo)
    }

    @Test
    fun `rejected patch changes nothing`() = runTest {
        engine.start()
        val result = assertIs<ApplyResult.Rejected>(engine.applyJson("""{"ops":[{"op":"remove","id":"home_root"}]}""", summary = "x"))
        assertEquals(DefinitionErrorCodes.CANNOT_REMOVE_ROOT, result.errors.single().code)
        assertEquals(1, store.commits)
        assertEquals(defaultExperience(), engine.current)
    }

    @Test
    fun `malformed patch json is a structured error`() = runTest {
        engine.start()
        val result = assertIs<ApplyResult.Rejected>(engine.applyJson("{", summary = "x"))
        assertEquals(DefinitionErrorCodes.DECODE_FAILED, result.errors.single().code)
    }

    @Test
    fun `a preview is shown without being saved, and ends where it began`() = runTest {
        engine.start()
        assertIs<PatchResult.Applied>(engine.preview("a", DemoPatches.hideShorts, "Hide Shorts"))
        assertTrue(engine.state.value.shown!!.contentRules.hideShorts)
        assertTrue(!engine.current!!.contentRules.hideShorts)
        assertEquals(1, store.commits)

        engine.endPreview("another")
        assertEquals("a", engine.state.value.preview!!.key)
        engine.endPreview("a")
        assertNull(engine.state.value.preview)
        assertEquals(engine.current, engine.state.value.shown)
    }

    @Test
    fun `saving any version ends the preview, also when the patch changes nothing`() = runTest {
        engine.start()
        engine.preview("a", DemoPatches.hideShorts, "Hide Shorts")
        engine.apply(DemoPatches.theme, summary = "Theme")
        assertNull(engine.state.value.preview)
        assertTrue(!engine.state.value.shown!!.contentRules.hideShorts)

        engine.preview("b", DemoPatches.theme, "Theme")
        engine.apply(DemoPatches.theme, summary = "Theme")
        assertNull(engine.state.value.preview)
    }

    @Test
    fun `a preview that does not fit leaves the app as it is`() = runTest {
        engine.start()
        assertIs<PatchResult.Rejected>(engine.preview("a", Patch(listOf(PatchOp.Remove("nope"))), "x"))
        assertNull(engine.state.value.preview)
    }

    @Test
    fun `undo of a named version leaves a later one alone`() = runTest {
        engine.start()
        val first = assertIs<ApplyResult.Committed>(engine.apply(DemoPatches.hideShorts, summary = "a"))
        engine.apply(DemoPatches.theme, summary = "b")
        assertIs<UndoResult.NothingToUndo>(engine.undoLast(first.versionId))
        engine.undoLast()
        assertIs<UndoResult.Undone>(engine.undoLast(first.versionId))
        assertEquals(defaultExperience(), engine.current)
    }

    @Test
    fun `a no-op patch does not create a version`() = runTest {
        engine.start()
        engine.apply(DemoPatches.forYouFirst, summary = "a")
        engine.apply(DemoPatches.forYouFirst, summary = "b")
        assertEquals(2, store.commits)
    }

    @Test
    fun `undo moves the head to the parent and keeps the undone version`() = runTest {
        engine.start()
        engine.apply(DemoPatches.hideShorts, summary = "Hide Shorts")
        engine.apply(DemoPatches.compactList, summary = "Compact")
        val undone = assertIs<UndoResult.Undone>(engine.undoLast())
        assertEquals("Compact", undone.summary)
        assertEquals("v1", store.headId)
        assertTrue(engine.current!!.contentRules.hideShorts)
        assertTrue("v2" in store.versions)
        assertIs<UndoResult.Undone>(engine.undoLast())
        assertEquals(defaultExperience(), engine.current)
        assertIs<UndoResult.NothingToUndo>(engine.undoLast())
    }

    @Test
    fun `reset commits the default as an undoable version`() = runTest {
        engine.start()
        engine.apply(DemoPatches.theme, summary = "Theme")
        assertIs<ApplyResult.Committed>(engine.resetToDefault())
        assertEquals(defaultExperience(), engine.current)
        assertEquals(VersionSource.Default, store.head()!!.source)
        engine.undoLast()
        assertEquals(ThemeMode.Dark, engine.current!!.theme.mode)
    }

    @Test
    fun `invalid head falls back to the nearest valid ancestor`() = runTest {
        val good = ExperienceCodec.encode(defaultExperience().copy(contentRules = defaultExperience().contentRules.copy(hideShorts = true)))
        store.commit(StoredVersion("good", null, good, VersionSource.Manual, "good", null, 1))
        store.commit(StoredVersion("bad1", "good", "{broken", VersionSource.Agent, "bad", null, 2))
        store.commit(
            StoredVersion(
                "bad2",
                "bad1",
                good.replace("\"schemaVersion\":$SCHEMA_VERSION", "\"schemaVersion\":9"),
                VersionSource.Agent,
                "bad",
                null,
                3
            )
        )

        val report = assertIs<LoadReport.FellBack>(engine.start())
        assertEquals("bad2", report.brokenId)
        assertEquals("good", report.versionId)
        assertEquals(1, report.restoredAt)
        assertEquals(DefinitionErrorCodes.SCHEMA_TOO_NEW, report.errors.single().code)
        assertEquals("good", store.headId)
        assertTrue(engine.current!!.contentRules.hideShorts)
    }

    @Test
    fun `a broken head over an older schema ancestor is still reported as a fallback`() = runTest {
        val old = ExperienceCodec.encode(defaultExperience()).replace("\"schemaVersion\":$SCHEMA_VERSION", "\"schemaVersion\":4")
        store.commit(StoredVersion("old", null, old, VersionSource.Manual, "old", null, 7))
        store.commit(StoredVersion("bad", "old", "{broken", VersionSource.Agent, "bad", null, 8))

        val report = assertIs<LoadReport.FellBack>(engine.start())
        assertEquals("bad", report.brokenId)
        assertEquals(7, report.restoredAt)
        assertEquals(report.versionId, store.headId)
    }

    @Test
    fun `no valid version falls back to the built-in default`() = runTest {
        store.commit(StoredVersion("bad", null, """{"schemaVersion":1}""", VersionSource.Agent, "bad", null, 1))
        val report = assertIs<LoadReport.BuiltInDefault>(engine.start())
        assertEquals("bad", report.brokenId)
        assertEquals(defaultExperience(), engine.current)
        assertEquals(report.versionId, store.headId)
    }

    @Test
    fun `a recovery to the default keeps the user's seed settings`() = runTest {
        store.commit(StoredVersion("bad", null, """{"schemaVersion":1}""", VersionSource.Agent, "bad", null, 1))
        val seeded = defaultExperience().copy(theme = defaultExperience().theme.copy(pureBlack = true))
        assertIs<LoadReport.BuiltInDefault>(engine.start(seed = { seeded }))
        assertEquals(seeded, engine.current)
    }

    @Test
    fun `a definition that decodes but fails validation also falls back`() = runTest {
        val invalid = defaultExperience().copy(navigation = defaultExperience().navigation.copy(startScreen = "nowhere"))
        store.commit(StoredVersion("valid", null, ExperienceCodec.encode(defaultExperience()), VersionSource.Default, "d", null, 1))
        store.commit(StoredVersion("invalid", "valid", ExperienceCodec.encode(invalid), VersionSource.Agent, "x", null, 2))
        val report = assertIs<LoadReport.FellBack>(engine.start())
        assertEquals("valid", report.versionId)
    }

    @Test
    fun `apply returns warnings without blocking the commit`() = runTest {
        engine.start()
        val result = assertIs<ApplyResult.Committed>(
            engine.applyJson(
                """{"ops":[{"op":"insert","parentId":"home_tab","node":{"type":"component","id":"tail","component":"Text","props":{"text":"Tail"}}}]}""",
                summary = "tail",
            ),
        )
        assertEquals(DefinitionErrorCodes.CONTENT_AFTER_PAGINATING_LIST, result.warnings.single().code)
        assertEquals("tail", engine.state.value.head!!.summary)
    }

    @Test
    fun `schema 1 head is upgraded and committed once`() = runTest {
        val v1 = """
            {"schemaVersion":1,
             "navigation":{"tabs":[{"id":"home","screen":"home","label":"Home"}],"startScreen":"home"},
             "dataSources":{},
             "screens":[{"id":"home","title":"Home","root":{"type":"container","id":"home_root","kind":"column","children":[]}}]}
        """.trimIndent()
        store.commit(StoredVersion("old", null, v1, VersionSource.Manual, "v1", null, 1))

        var upgrades = 0
        val first = engine.start(upgrade = { experience, from ->
            upgrades++
            assertEquals(1, from)
            experience.copy(
                videoScreen = com.morphix.runtime.definition.VideoScreenSpec(
                    player = com.morphix.runtime.definition.PlayerSpec(defaultSpeed = 1.5f),
                )
            )
        })
        val report = assertIs<LoadReport.Upgraded>(first)
        assertEquals(1, report.fromVersion)
        assertEquals("old", report.previousId)
        assertEquals("old", store.head()!!.parentId)
        assertEquals("Upgrade to schema 6", store.head()!!.summary)
        assertEquals(1.5f, engine.current!!.videoScreen.player.defaultSpeed)
        assertEquals(2, store.commits)

        // A second engine sees a schema-2 head and does not upgrade again.
        val again = DefinitionEngine(store)
        assertIs<LoadReport.Head>(again.start(upgrade = { _, _ -> error("must not upgrade") }))
        assertEquals(1, upgrades)
    }

    @Test
    fun `list versions newest first`() = runTest {
        engine.start()
        engine.apply(DemoPatches.hideShorts, summary = "one")
        engine.apply(DemoPatches.compactList, summary = "two")
        assertEquals(listOf("two", "one", "Default experience"), engine.listVersions().map { it.summary })
    }

    @Test
    fun `demo sequence ends where expected`() = runTest {
        engine.start()
        DemoPatches.all.forEach { (name, patch) -> assertIs<ApplyResult.Committed>(engine.apply(patch, summary = name)) }
        val homeTab = engine.current!!.findNode(DefaultIds.HOME_TAB)!!.second
        val children = (homeTab as com.morphix.runtime.definition.Node.Container).children
        // Step 3 moved For you to the top; Continue watching follows.
        assertEquals(
            listOf(DefaultIds.FOR_YOU_SECTION, DefaultIds.CONTINUE_SECTION),
            children.map { it.id },
        )
        assertEquals(com.morphix.runtime.definition.NavLabels.Selected, engine.current!!.navigation.labels)
    }
}
