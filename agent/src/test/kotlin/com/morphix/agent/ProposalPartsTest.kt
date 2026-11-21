package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.TabIcon
import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

/**
 * A proposal built over several propose_changes calls: each part is checked and kept, a failed
 * part is dropped on its own, and the call with a summary shows everything as one card.
 */
class ProposalPartsTest {

    private val rust = (1..8).map { Row.Video("r$it", "https://youtube.com/watch?v=r$it", "Rust tutorial $it") }
    private val core = FakeCore(
        mapOf(
            Sources.SEARCH to rust,
            Sources.COLLECTIONS to listOf(Row.Collection("c1", "Watch later", itemCount = 2, completedCount = 0)),
        ),
    )

    private fun tools(experience: Experience = defaultExperience()) = AgentTools(core, { experience })

    private fun call(name: String, arguments: String) = ToolCall("c", name, Json.parseToJsonElement(arguments).jsonObject)

    private suspend fun AgentTools.propose(arguments: String, request: String = RUST) = execute(call("propose_changes", arguments), request)

    private fun json(content: String): JsonObject = Json.parseToJsonElement(content).jsonObject

    @Test
    fun `the Rust workspace is built in parts and shown as one card`() = runTest {
        val tools = tools()
        tools.beginRequest()

        // Part 1: the track type, the collection and its videos, without copying an id.
        val track = tools.propose(
            """{"part":"progress","ops":[{"op":"upsert_collection_type","collectionType":{"id":"rust-track","name":"Rust track",
               "fields":[{"key":"status","type":"enum","values":["to_learn","done"]}]}}],
               "actions":[{"type":"collection.create","id":"rust-learning","name":"Rust learning","collectionType":"rust-track"},
                          {"type":"collection.addFromQuery","collectionId":"rust-learning",
                           "query":{"source":"search","params":{"text":"rust tutorial"}},"count":6,"fields":{"status":"to_learn"}}]}""",
        )
        assertNull(track.proposal)
        assertNull(track.actions)
        val kept = json(track.content)["kept"]!!.jsonArray.single().let { (it as JsonPrimitive).content }
        assertTrue(kept.startsWith("#1 part progress: op:0 upsert_collection_type rust-track; action:0-12"), kept)

        // Part 2: the sources and the screen use the collection id from part 1.
        val screen = tools.propose(
            """{"part":"progress","ops":[
                 {"op":"set_data_source","name":"rustItems","query":{"source":"collection","params":{"collectionId":"rust-learning"}}},
                 {"op":"set_data_source","name":"rustRecent","query":{"source":"history","params":{"q":"rust"},"limit":20}},
                 {"op":"add_screen","screen":{"id":"rust_ws","title":"Rust","root":{"type":"container","id":"rust_root","kind":"column",
                   "children":[{"type":"component","id":"rust_progress","component":"CollectionProgress","data":"rustItems"},
                               {"type":"component","id":"rust_recent","component":"VideoList","data":"rustRecent"}]}}},
                 {"op":"add_tab","tab":{"screen":"rust_ws","label":"Rust","icon":"school"}}]}""",
        )
        assertTrue(json(screen.content)["ok"].toString() == "true", screen.content)
        // The outline the model reads now includes what it added.
        val outline = tools.execute(call("get_definition", """{"scope":"outline"}""")).content
        assertTrue("CollectionProgress rust_progress ← rustItems" in outline, outline)

        // Part 3: the workflow names the type part 1 added.
        tools.propose(
            """{"part":"auto","ops":[{"op":"upsert_workflow","workflow":{"id":"rust-done","name":"Mark finished",
               "trigger":{"event":"playback.completed"},"conditions":[{"condition":"inCollectionOfType","type":"rust-track"}],
               "actions":[{"action":"item.setField","args":{"collectionId":{"ref":"event.collectionId"},
               "videoId":{"ref":"event.videoId"},"key":"status","value":"done"}}]}}]}""",
        ).also { assertTrue(it.content.startsWith("{\"ok\":true"), it.content) }

        // The summary call shows everything; requirements link through the parts.
        val shown = tools.propose(
            """{"part":"recent","ops":[],"summary":"Add a Rust tab with progress, recent Rust videos and auto-progress; topics not covered are not possible yet",
               "requirements":[
                 {"id":"progress","text":"Learning progress","status":"done"},
                 {"id":"recent","text":"Recently watched Rust videos","status":"done","by":["op:2"]},
                 {"id":"topics","text":"Topics not yet covered","status":"unsupported","reason":"No source lists the topics with no finished video."},
                 {"id":"auto","text":"Progress updated after a tutorial","status":"done"}]}""",
        )
        val proposal = assertNotNull(shown.proposal, shown.content)
        val actions = assertNotNull(shown.actions)
        assertEquals(6, proposal.patch.ops.size, "every part's ops in one patch")
        assertTrue(proposal.preview.screens.any { it.id == "rust_ws" })
        val tabs = proposal.preview.navigation.tabs
        assertEquals(listOf("home", "subscriptions", "library", "rust_ws"), tabs.map { it.id })
        assertEquals(TabIcon.School, tabs.last().icon)
        assertEquals(1 + 6 + 6, actions.actions.size)
        assertEquals(6, actions.actions.count { it is Action.CollectionAddItem })
        assertTrue(actions.lines.any { "Rust tutorial 1" in it }, "the card lists each video by title")
        val progress = proposal.requirements.single { it.id == "progress" }
        // Both calls tagged "progress": op:0 and its 13 actions, then op:1-4.
        assertEquals(listOf("op:0") + (0..12).map { "action:$it" } + (1..4).map { "op:$it" }, progress.by)
        assertEquals(listOf("op:5"), proposal.requirements.single { it.id == "auto" }.by)
        assertEquals(RequirementStatus.Unsupported, proposal.requirements.single { it.id == "topics" }.status)
        assertTrue(core.performed.isEmpty(), "nothing runs before the user confirms")
    }

    @Test
    fun `a failed part is not kept and the kept parts stay`() = runTest {
        val tools = tools()
        tools.beginRequest()
        tools.propose("""{"part":"a","ops":[{"op":"set_data_source","name":"rustRecent","query":{"source":"history","limit":5}}]}""")

        val failed = json(
            tools.propose(
                """{"part":"b","ops":[{"op":"insert","parentId":"subscriptions_root","node":{"type":"component","id":"x",
                   "component":"VideoList","data":"noSuchSource"}}]}""",
            ).content,
        )
        assertEquals("false", failed["ok"].toString())
        assertTrue("send only this call again" in failed["note"].toString(), failed.toString())
        assertEquals(1, failed["kept"]!!.jsonArray.size)

        val fixed = json(
            tools.propose(
                """{"part":"b","ops":[{"op":"insert","parentId":"subscriptions_root","node":{"type":"component","id":"x",
                   "component":"VideoList","data":"rustRecent"}}]}""",
            ).content,
        )
        assertEquals(2, fixed["kept"]!!.jsonArray.size)
        val shown = tools.propose("""{"summary":"Show recent videos on Subscriptions"}""", request = "show recent videos on subscriptions")
        assertEquals(2, assertNotNull(shown.proposal).patch.ops.size)
    }

    @Test
    fun `a valid part sent with a summary too early is kept, and the card waits for the checklist`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val early = json(
            tools.propose(
                """{"part":"progress","ops":[{"op":"upsert_collection_type","collectionType":{"id":"rust-track","name":"Rust"}}],
                   "summary":"Create a Rust type","requirements":[{"id":"progress","text":"Rust type","status":"done"}]}""",
            ).content,
        )
        assertEquals("true", early["ok"].toString(), early.toString())
        assertEquals("false", early["shown"].toString())
        assertEquals(1, early["kept"]!!.jsonArray.size)
        // The parts of the user's request are numbered, and the ones no call has built are open.
        val parts = early["parts"]!!.jsonArray.map { (it as JsonPrimitive).content }
        assertEquals("3: saved tutorials", parts[2])
        val open = early["open"]!!.jsonArray.map { (it as JsonPrimitive).content }
        assertTrue(open.none { it.startsWith("1:") } && open.first().startsWith("2:"), open.toString())
        assertTrue("Build open part 2 next" in early["next"].toString(), early["next"].toString())
        // Rebuilding the same type is reported as a replacement, so the model moves on.
        val again = json(
            tools.propose(
                """{"part":"1","ops":[{"op":"upsert_collection_type","collectionType":{"id":"rust-track","name":"Rust 2"}}]}"""
            ).content,
        )
        assertTrue("collection type rust-track" in again["replaced"].toString(), again.toString())

        val shown = tools.propose(
            """{"summary":"Add a Rust track; the rest is not possible here","requirements":[
                 {"id":"progress","text":"Learning progress","status":"done"},
                 {"id":"recent","text":"Recent Rust videos","status":"unsupported","reason":"Not built in this test."},
                 {"id":"saved","text":"Saved tutorials","status":"unsupported","reason":"Not built in this test."},
                 {"id":"topics","text":"Topics not yet covered","status":"unsupported","reason":"No source for it."},
                 {"id":"auto","text":"Progress updated","status":"unsupported","reason":"Not built in this test."}]}""",
        )
        val proposal = assertNotNull(shown.proposal, shown.content)
        assertEquals(2, proposal.patch.ops.size, "the early part is in the card once, plus its replacement")
    }

    @Test
    fun `an op written into actions, or an action into ops, goes where it belongs`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val shown = tools.propose(
            """{"actions":[{"type":"upsert_collection_type","collectionType":{"id":"rust-track","name":"Rust"}}],
               "ops":[{"op":"collection.create","id":"rust","name":"Rust","collectionType":"rust-track"}],
               "summary":"Add a Rust track"}""",
            "add a rust track",
        )
        assertEquals(1, assertNotNull(shown.proposal, shown.content).patch.ops.size)
        assertIs<Action.CollectionCreate>(assertNotNull(shown.actions).actions.single())

        // Fields wrapped in one object, or written in the workflow action style, are lifted.
        tools.beginRequest()
        val wrapped = tools.propose(
            """{"actions":[{"type":"collection.create","collection":{"id":"a","name":"A"}},
                           {"action":"collection.create","args":{"id":"b","name":"B"}}],"summary":"Create A and B"}""",
            "create two collections",
        )
        assertEquals(listOf("a", "b"), assertNotNull(wrapped.actions, wrapped.content).actions.map { (it as Action.CollectionCreate).id })
    }

    @Test
    fun `an array sent as a string with its last bracket missing is still read`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val inner = """[{"op":"upsert_collection_type","collectionType":{"id":"rust","name":"Rust"}}"""
        val shown = tools.execute(
            ToolCall(
                "c",
                "propose_changes",
                buildJsonObject {
                    put("ops", inner)
                    put("summary", "Add a Rust type")
                }
            ),
            "add a rust type",
        )
        assertNotNull(shown.proposal, shown.content)
        // A brace in the wrong place: the item object is closed before its array.
        val misplaced = """[{"type":"upsert_collection_type","collectionType":{"id":"t2","name":"T",""" +
            """"fields":[{"key":"s","type":"text"}]}]}"""
        tools.beginRequest()
        val repaired = tools.execute(
            ToolCall(
                "c",
                "propose_changes",
                buildJsonObject {
                    put("actions", misplaced)
                    put("summary", "Add a type")
                }
            ),
            "add a type",
        )
        assertNotNull(repaired.proposal, repaired.content)
        val bad = tools.execute(ToolCall("c", "propose_changes", buildJsonObject { put("actions", "not json") }))
        assertTrue("sent as a string" in bad.content, bad.content)
    }

    @Test
    fun `a new request starts an empty proposal`() = runTest {
        val tools = tools()
        tools.beginRequest()
        tools.propose("""{"ops":[{"op":"set_content_rules","rules":{"hideShorts":true}}]}""")
        tools.beginRequest()
        assertTrue("nothing_to_propose" in tools.propose("""{"summary":"Hide Shorts"}""").content)
    }

    @Test
    fun `add_tab and remove_tab keep the other tabs and a valid start screen`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val removed = tools.propose("""{"ops":[{"op":"remove_tab","id":"Home"}],"summary":"Remove the Home tab"}""", "remove the home tab")
        val navigation = assertNotNull(removed.proposal, removed.content).preview.navigation
        assertEquals(listOf("subscriptions", "library"), navigation.tabs.map { it.id })
        assertEquals("subscriptions", navigation.startScreen)
        // Icons of the kept tabs are not lost.
        assertEquals(TabIcon.Library, navigation.tabs.last().icon)

        tools.beginRequest()
        assertTrue("unknown_tab" in tools.propose("""{"ops":[{"op":"remove_tab","id":"music"}]}""").content)
        assertTrue("duplicate_tab" in tools.propose("""{"ops":[{"op":"add_tab","tab":{"screen":"library"}}]}""").content)
        val added = tools.propose(
            """{"ops":[{"op":"add_tab","tab":{"screen":"search","label":"Find","icon":"search"},"index":0}],"summary":"Add a Search tab"}""",
            "add a search tab",
        )
        assertEquals("search", assertNotNull(added.proposal, added.content).preview.navigation.tabs.first().id)
    }

    @Test
    fun `addFromQuery needs a collection and a query that finds videos`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val empty = tools.propose(
            """{"actions":[{"type":"collection.addFromQuery","collectionId":"c1","query":{"source":"feed"}}],"summary":"x"}""",
            "add videos",
        )
        assertTrue("empty_query" in empty.content, empty.content)
        val unknown = tools.propose(
            """{"actions":[{"type":"collection.addFromQuery","collectionId":"nope","query":{"source":"search","params":{"text":"rust"}},"count":2}],"summary":"x"}""",
            "add videos",
        )
        // The error points at the action as written, not at the expanded addItem.
        val error = json(unknown.content)["errors"]!!.jsonArray.first().jsonObject
        assertEquals("unknown_collection", (error["code"] as JsonPrimitive).content)
        assertEquals("actions[0]", (error["targetId"] as JsonPrimitive).content)

        val filled = tools.propose(
            """{"actions":[{"type":"collection.addFromQuery","collectionId":"c1","query":{"source":"search","params":{"text":"rust"}},"count":3}],
               "summary":"Add three Rust videos to Watch later"}""",
            "add three rust videos to watch later",
        )
        assertEquals(3, assertNotNull(filled.actions, filled.content).actions.size)
    }

    // The loop ------------------------------------------------------------------------------------

    private fun scripted(vararg replies: ChatReply): Pair<ChatModel, MutableList<ChatRequest>> {
        val requests = mutableListOf<ChatRequest>()
        var turn = 0
        return ChatModel { request ->
            requests += request
            replies.getOrElse(turn++) { ChatReply("stop") }
        } to requests
    }

    private fun reply(name: String, arguments: String, id: String = "c${arguments.hashCode()}") =
        ChatReply(null, listOf(ToolCall(id, name, Json.parseToJsonElement(arguments).jsonObject)))

    @Test
    fun `the loop keeps parts across turns and sends only the newest kept call`() = runTest {
        val (model, requests) = scripted(
            reply("propose_changes", """{"part":"a","ops":[{"op":"set_content_rules","rules":{"hideShorts":true}}]}""", "one"),
            reply("propose_changes", """{"part":"b","ops":[{"op":"set_theme","theme":{"mode":"dark"}}]}""", "two"),
            reply(
                "propose_changes",
                """{"summary":"Hide Shorts and use dark mode","requirements":[{"id":"a","text":"Hide Shorts","status":"done"},
                   {"id":"b","text":"Dark mode","status":"done"}]}""",
                "three",
            ),
        )
        val result = Agent(model, tools()).run("hide shorts and use dark mode")
        val outcome = assertIs<AgentOutcome.Proposed>(result.outcome)
        assertEquals(2, assertNotNull(outcome.proposal).patch.ops.size)

        // Older kept calls are left out; the newest one and its result list every kept part.
        val sent = requests.last().messages
        val calls = sent.filterIsInstance<ChatMessage.Assistant>().flatMap { it.toolCalls }
        assertEquals(1, calls.size, "only the newest kept call is sent: $calls")
        assertTrue("set_theme" in calls.single().arguments.toString())
        val results = sent.filterIsInstance<ChatMessage.Tool>()
        assertEquals(1, results.size)
        assertTrue("#1 part a" in results.single().content && "#2 part b" in results.single().content, results.single().content)
        // The UI still has every call in full.
        assertTrue(
            result.conversation.filterIsInstance<ChatMessage.Assistant>().first().toolCalls.single().arguments.toString().contains(
                "hideShorts"
            )
        )
    }

    @Test
    fun `a loop that ends with kept parts says nothing was shown`() = runTest {
        val model = ChatModel { reply("propose_changes", """{"ops":[{"op":"set_theme","theme":{"mode":"dark"}}]}""") }
        val result = Agent(model, tools(), maxIterations = 3).run("dark mode")
        val failed = assertIs<AgentOutcome.Failed>(result.outcome)
        assertTrue("nothing was shown or changed" in failed.reason, failed.reason)
    }

    @Test
    fun `a cut-off reply asks for the next single step instead of failing`() = runTest {
        var turn = 0
        val model = ChatModel {
            turn++
            if (turn == 1) ChatReply(null, truncated = true) else ChatReply("Which part first?")
        }
        val result = Agent(model, tools()).run("build a rust space")
        assertEquals("Which part first?", assertIs<AgentOutcome.Reply>(result.outcome).text)
        assertTrue(result.conversation.filterIsInstance<ChatMessage.User>().any { "cut off" in it.text })
    }

    @Test
    fun `a request refused twice as too large steps down twice`() = runTest {
        val sizes = mutableListOf<Int>()
        val model = ChatModel { request ->
            sizes += request.messages.sumOf { (it as? ChatMessage.Tool)?.content?.length ?: 0 }
            if (sizes.size <= 2) throw ModelException(413, "Request too large for model") else ChatReply("ok")
        }
        val history = (1..4).map { ChatMessage.Tool("r$it", "get_capabilities", "x".repeat(4_000)) }
        val result = Agent(model, tools()).run("go on", history)
        assertEquals("ok", assertIs<AgentOutcome.Reply>(result.outcome).text)
        assertTrue(sizes[2] < sizes[1] && sizes[1] < sizes[0], "each retry is smaller: $sizes")
    }

    @Test
    fun `the same failing call twice gets a firmer note`() = runTest {
        val model = ChatModel {
            reply("propose_changes", """{"actions":[{"type":"collection.create","id":"p","name":"P","collectionType":"Progress"}]}""", "x")
        }
        val result = Agent(model, tools(), maxIterations = 5).run("make a progress list")
        // The third identical refusal ends the request instead of using every step.
        assertTrue("same change" in assertIs<AgentOutcome.Failed>(result.outcome).reason)
        val results = result.conversation.filterIsInstance<ChatMessage.Tool>()
        assertEquals(3, results.size)
        assertTrue("upsert_collection_type" in results.first().content, "the hint says how to add the type")
        assertTrue("repeated" !in results.first().content)
        assertTrue(results.last().content.startsWith("{\"ok\":false,\"repeated\""), results.last().content)
        Json.parseToJsonElement(results.last().content)
    }

    @Test
    fun `reads past the limit are refused with a hint`() = runTest {
        val model = ChatModel { reply("get_capabilities", """{"scope":"patch"}""") }
        val result = Agent(model, tools(), maxIterations = 4, maxReads = 2).run("look")
        val tools = result.conversation.filterIsInstance<ChatMessage.Tool>()
        assertEquals(4, tools.size)
        assertTrue(tools.drop(2).all { "read_limit" in it.content })
    }

    @Test
    fun `a rate limit is waited out instead of ending the request`() = runTest {
        var calls = 0
        val model = ChatModel {
            calls++
            if (calls <= 2) throw ModelException(429, "Rate limit reached", retryAfterMs = 2_000)
            ChatReply("ok")
        }
        val result = Agent(model, tools()).run("hello")
        assertEquals("ok", assertIs<AgentOutcome.Reply>(result.outcome).text)
        assertEquals(3, calls)
    }

    @Test
    fun `the prompt and tools fit a small model's budget`() {
        val tools = tools()
        val fixed = Agent.SYSTEM_PROMPT.length + tools.specs.sumOf {
            it.name.length + it.description.length + it.parameters.toString().length + 40
        }
        // About 1.7k tokens: room for a workspace's reads and parts under an 8k-token request.
        assertTrue(fixed < 7_000, "system prompt and tool specs are $fixed chars")
        assertEquals(
            listOf("get_definition", "get_capabilities", "list_user_data", "preview_query", "propose_changes"),
            tools.specs.map { it.name },
        )
    }

    @Test
    fun `the patch reference names every op the engine knows`() {
        val known = com.morphix.runtime.definition.JsonSchemaGenerator.patchSchema(com.morphix.core.api.CapabilityCatalog.Default)
            .getValue("\$defs").jsonObject.getValue("PatchOp").jsonObject.getValue("oneOf").jsonArray
            .map { ((it as JsonObject)["properties"] as JsonObject)["op"] as JsonObject }
            .map { (it["const"] as JsonElement).let { c -> (c as JsonPrimitive).content } }
        val missing = known.filter { it !in AgentReference.PATCH && it != "set_screen_params" }
        assertTrue(missing.isEmpty(), "ops missing from the reference: $missing")
    }

    private companion object {
        const val RUST = "a Rust learning workspace: learning progress, recently watched Rust videos, saved tutorials, " +
            "topics not yet covered, and progress updated automatically after a tutorial"
    }
}
