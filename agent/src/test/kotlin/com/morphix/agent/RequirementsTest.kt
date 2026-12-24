package com.morphix.agent

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class RequirementsTest {

    private fun raw(text: String) = Json.parseToJsonElement(text)

    private fun parse(text: String, request: String = "x", ops: Int = 2, actions: Int = 1) =
        Requirements.parse(raw(text), request, ops, actions, multiPart = Requirements.looksMultiPart(request))

    @Test
    fun `a request with several parts is recognised`() {
        assertTrue(Requirements.looksMultiPart("learning progress and saved tutorials"))
        assertTrue(Requirements.looksMultiPart("Make me:\n- a screen\n- a collection"))
        assertTrue(Requirements.looksMultiPart("a cooking tab; auto-remove when watched"))
        assertTrue(Requirements.looksMultiPart("a screen, a collection, a workflow"))
        assertTrue(Requirements.looksMultiPart("add a screen plus a collection"))
        assertFalse(Requirements.looksMultiPart("Hide Shorts"))
        assertFalse(Requirements.looksMultiPart("dark teal theme with rounded corners"))
    }

    @Test
    fun `a multi-part one-op request still needs a checklist`() {
        val oneOp = Requirements.parse(null, "a black and white theme", 1, 0, multiPart = true)
        assertEquals("missing_requirements", oneOp.problems.single().code)
        val onePart = Requirements.parse(null, "a black theme", 1, 0, multiPart = false)
        assertTrue(onePart.problems.isEmpty())
    }

    @Test
    fun `a part without refs is linked to what carries its words, and to nothing else`() {
        val workflow = """{"op":"upsert_workflow","workflow":{"actions":[{"action":"history.markCompleted"},""" +
            """{"action":"playNextInCollection"}],"conditions":[{"condition":"inCollectionOfType","type":"course"}]}}"""
        fun check(text: String) = Requirements.parse(
            Json.parseToJsonElement("""[{"id":"9","text":"$text","status":"done"}]"""),
            "x",
            1,
            0,
            multiPart = false,
            contents = mapOf("op:0" to workflow),
        )
        listOf("mark it completed", "play the next one", "When I finish a video in one of my Course collections").forEach {
            assertEquals(listOf("op:0"), check(it).requirements.single().by, it)
        }
        listOf("hide the comments", "show a video list", "add a welcome message").forEach {
            assertEquals("unlinked_requirement", check(it).problems.single().code, it)
        }
    }

    @Test
    fun `a done requirement must point at an op or action`() {
        val ok = parse(
            """[{"id":"screen","text":"Add a screen","status":"done","by":["op:0","op:1"]},
                {"id":"fill","text":"Fill it","status":"done","by":["action:0"]}]"""
        )
        assertTrue(ok.problems.isEmpty(), ok.problems.toString())
        assertEquals(2, ok.requirements.size)
        assertEquals(listOf("op:0", "op:1"), ok.requirements.first().by)

        val none = parse("""[{"id":"screen","text":"Add a screen","status":"done"}]""")
        assertEquals("unlinked_requirement", none.problems.single().code)

        val unknown = parse("""[{"id":"screen","text":"Add a screen","status":"done","by":["op:9"]}]""")
        assertEquals("unknown_requirement_target", unknown.problems.single().code)
    }

    @Test
    fun `bare numbers mean ops for a patch and actions for an action list`() {
        assertEquals(listOf("op:1"), parse("""[{"id":"a","text":"A","status":"done","by":[1]}]""").requirements.single().by)
        val actionsOnly = Requirements.parse(
            raw("""[{"id":"a","text":"A","status":"done","by":[1]}]"""),
            "x",
            0,
            2,
            multiPart = false,
        )
        assertEquals(listOf("action:1"), actionsOnly.requirements.single().by)
    }

    @Test
    fun `a multi-part request without requirements is refused with a hint`() {
        val missing = Requirements.parse(null, "x and y", 2, 1, multiPart = true)
        assertEquals("missing_requirements", missing.problems.single().code)
        assertTrue(missing.problems.single().hint.contains("op:0"))

        // A one-part request may leave them out.
        val onePart = Requirements.parse(null, "hide shorts", 1, 0, multiPart = false)
        assertTrue(onePart.problems.isEmpty())
    }

    @Test
    fun `an unsupported part needs a one-line reason`() {
        val missing = parse("""[{"id":"topics","text":"Topics not covered","status":"unsupported"}]""")
        assertEquals("missing_reason", missing.problems.single().code)

        val ok = parse(
            """[{"id":"topics","text":"Topics not covered","status":"unsupported",
                "reason":"There is no source for enum values without a completed item."}]"""
        )
        assertTrue(ok.problems.isEmpty())
        assertEquals("There is no source for enum values without a completed item.", ok.requirements.single().reason)
    }

    @Test
    fun `ids and statuses are checked, and unclaimed work is only a warning`() {
        val duplicate = parse(
            """[{"id":"a","text":"A","status":"done","by":["op:0"]},
                {"id":"a","text":"B","status":"done","by":["op:1"]}]"""
        )
        assertEquals("duplicate_requirement", duplicate.problems.single().code)

        val badStatus = parse("""[{"id":"a","text":"A","status":"later"}]""")
        assertEquals("invalid_requirement", badStatus.problems.single().code)

        val partial = parse(
            """[{"id":"a","text":"A","status":"done","by":["op:0"]}]""",
            ops = 2,
            actions = 1,
        )
        assertTrue(partial.problems.isEmpty())
        assertEquals(2, partial.warnings.size)
        assertTrue(partial.warnings.first().contains("op 1"))
    }

    @Test
    fun `a one-entry checklist for a multi-part request is refused`() {
        val one = Requirements.parse(
            raw("""[{"id":"a","text":"A","status":"done","by":["op:0"]}]"""),
            "a Rust screen, a collection, a workflow and a progress update",
            4,
            0,
            multiPart = true,
        )
        assertEquals("incomplete_requirements", one.problems.single().code)
        assertTrue(one.problems.single().hint.contains("one entry per part"))
    }

    @Test
    fun `a summary may not claim more than the done parts`() {
        val requirements = parse(
            """[{"id":"a","text":"A","status":"done","by":["op:0"]},
                {"id":"b","text":"B","status":"unsupported","reason":"No source."}]"""
        ).requirements
        assertTrue(Requirements.overclaims("I did everything you asked.", requirements))
        assertTrue(Requirements.overclaims("Done.", requirements))
        assertTrue(Requirements.overclaims("Your workspace is ready.", requirements))
        assertTrue(Requirements.overclaims("It is all set.", requirements))
        assertTrue(Requirements.overclaims("Fully done.", requirements))
        assertFalse(Requirements.overclaims("Added the screen; topics are not possible yet.", requirements))
        assertFalse(Requirements.overclaims("Remove videos once fully watched.", requirements))
        assertFalse(Requirements.overclaims("Everything is ready.", emptyList()))
    }

    @Test
    fun `a ref on an unsupported part is not a claim`() {
        val checked = parse(
            """[{"id":"a","text":"A","status":"done","by":["op:0"]},
                {"id":"b","text":"B","status":"unsupported","reason":"No source.","by":["op:1"]}]"""
        )
        assertTrue(checked.problems.isEmpty())
        assertTrue(checked.requirements.single { it.id == "b" }.by.isEmpty())
        assertTrue(checked.warnings.contains("op 1 is not claimed by any requirement."), checked.warnings.toString())
    }

    @Test
    fun `a part that is already so needs a reason but no refs, and is not an overclaim`() {
        val raw = Json.parseToJsonElement(
            """[{"id":"rename","text":"Rename Weekend","status":"done","by":["action:0"]},
                {"id":"compact","text":"Make the cards compact","status":"already","reason":"They are already compact."}]""",
        )
        val checked = Requirements.parse(raw, "Rename Weekend and make the cards compact", 0, 1, multiPart = true)
        assertTrue(checked.problems.isEmpty(), checked.problems.toString())
        assertEquals(RequirementStatus.Already, checked.requirements[1].status)
        assertFalse(Requirements.overclaims("Done: renamed, and the cards were already compact", checked.requirements))

        val bare = Json.parseToJsonElement(
            """[{"id":"rename","text":"Rename Weekend","status":"done","by":["action:0"]},
                {"id":"compact","text":"Make the cards compact","status":"already"}]""",
        )
        val missing = Requirements.parse(bare, "Rename Weekend and make the cards compact", 0, 1, multiPart = true)
        assertEquals("missing_reason", missing.problems.single().code)
    }

    @Test
    fun `topics not yet covered cannot be marked done`() {
        val raw = Json.parseToJsonElement(
            """[{"id":"recent","text":"Recently watched Rust videos","status":"done","by":["op:0"]},
                {"id":"topics","text":"Topics not yet covered","status":"done","by":["op:1"]}]""",
        )
        val checked = Requirements.parse(raw, "Recent Rust videos and topics not yet covered", 2, 0, multiPart = true)
        assertEquals("no_topic_coverage", checked.problems.single().code)

        val honest = Json.parseToJsonElement(
            """[{"id":"recent","text":"Recently watched Rust videos","status":"done","by":["op:0"]},
                {"id":"topics","text":"Topics not yet covered","status":"unsupported","reason":"Shown as unwatched tutorials instead."}]""",
        )
        assertTrue(Requirements.parse(honest, "Recent Rust videos and topics not yet covered", 2, 0, multiPart = true).problems.isEmpty())
    }

    @Test
    fun `a part that happens on an event needs a workflow`() {
        fun flagged(text: String, status: RequirementStatus = RequirementStatus.Done) =
            Requirements.withoutWorkflow(listOf(Requirement("1", text, status, listOf("op:0")))).isNotEmpty()

        listOf(
            "auto-remove when watched",
            "Automatically remove watched recipes",
            "remove it from Recipes when I finish a cooking video",
            "When a video finishes, mark it completed",
            "Takes a recipe out of the collection once you've watched it",
        ).forEach { assertTrue(flagged(it), it) }
        listOf(
            "Remove the Library tab",
            "Hide watched videos",
            "auto-hide watched ones",
            "Move Subscriptions first",
            "A list of videos I haven't finished",
            "Mark this video finished",
        ).forEach { assertFalse(flagged(it), it) }
        assertFalse(flagged("auto-remove when watched", RequirementStatus.Unsupported))
        assertFalse(flagged("auto-remove when watched", RequirementStatus.Already))
    }
}
