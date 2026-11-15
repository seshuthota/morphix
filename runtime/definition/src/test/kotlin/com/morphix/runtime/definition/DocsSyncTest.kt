package com.morphix.runtime.definition

import java.io.File
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * `docs/experience-schema.md` prints the default definition and the Demo 1 patches verbatim. This
 * keeps it honest: if either changes in code, the doc must change with it. On failure the expected
 * blocks are written to build/docs-snippets/ to paste in.
 */
class DocsSyncTest {

    private val doc = File("../../docs/experience-schema.md")

    private fun blocks(): List<Pair<String, String>> =
        listOf("default definition" to ExperienceCodec.encodePretty(defaultExperience())) +
            DemoPatches.all.map { (name, patch) -> name to PatchCodec.encodePretty(patch) }

    @Test
    fun `schema doc prints the default definition and every demo patch exactly`() {
        val out = File("build/docs-snippets").apply { mkdirs() }
        blocks().forEachIndexed { i, (_, json) -> File(out, "$i.json").writeText(json) }
        assertTrue(doc.exists(), "missing ${doc.path}")
        val text = doc.readText()
        blocks().forEach { (name, json) ->
            assertTrue(text.contains("```json\n$json\n```"), "docs/experience-schema.md is out of date for: $name")
        }
    }
}
