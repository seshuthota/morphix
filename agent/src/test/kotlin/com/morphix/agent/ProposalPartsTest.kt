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
import kotlinx.serialization.json.jsonPrimitive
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
    fun `auto-remove cannot be claimed done by the op that added the tab`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val request = "A Rust space with saved videos and auto-remove when watched"
        val kept = tools.propose(
            """{"part":"1","ops":[{"op":"add_space","space":{"id":"rust","title":"Rust","topic":"rust","sections":["saved"]}}]}""",
            request,
        )
        assertTrue(json(kept.content)["ok"].toString() == "true", kept.content)
        val claim = """{"summary":"Adds a Rust tab with saved videos that go once watched","requirements":[
            {"id":"1","text":"A Rust space with saved videos","status":"done"},
            {"id":"2","text":"auto-remove when watched","status":"done","by":["op:0"]}]}"""
        val refused = tools.propose(claim, request)
        assertNull(refused.proposal)
        assertTrue("no_workflow" in refused.content, refused.content)

        // With the workflow built, the same claim is true and the card is shown.
        tools.propose(
            """{"part":"2","ops":[{"op":"upsert_workflow","workflow":{"id":"rust-out","name":"Remove watched",
               "trigger":{"event":"playback.completed"},"actions":[{"action":"collection.removeItem",
               "args":{"collectionId":"rust-saved","videoId":{"ref":"event.videoId"}}}]}}]}""",
            request,
        ).also { assertTrue(it.content.startsWith("{\"ok\":true"), it.content) }
        val shown = tools.propose(claim.replace(""","by":["op:0"]""", ""), request)
        assertNotNull(shown.proposal, shown.content)
    }

    @Test
    fun `the prompt and tools fit a small model's budget`() {
        val tools = tools()
        val fixed = Agent.SYSTEM_PROMPT.length + tools.specs.sumOf {
            it.name.length + it.description.length + it.parameters.toString().length + 40
        }
        // About 2.6k tokens: room for a workspace's reads and parts under an 8k-token request. About 3k
        // of it is the map of what the app can change, with the catalog's action, event and filter names;
        // without it the model called things impossible without reading (live runs 2026-11-25).
        assertTrue(fixed < 10_400, "system prompt and tool specs are $fixed chars")
        assertEquals(
            listOf(
                "get_definition",
                "get_capabilities",
                "list_user_data",
                "preview_query",
                "find_lessons",
                "show_videos",
                "propose_changes"
            ),
            tools.specs.map { it.name },
        )
    }

    @Test
    fun `the prompt's map of what can change names every component`() {
        val components = com.morphix.runtime.definition.JsonSchemaGenerator.patchSchema(com.morphix.core.api.CapabilityCatalog.Default)
            .getValue("\$defs").jsonObject.keys.filter { it.startsWith("Component_") }.map { it.removePrefix("Component_") }
        val missing = components.filter { it !in Agent.SYSTEM_PROMPT }
        assertTrue(components.isNotEmpty() && missing.isEmpty(), "components missing from the prompt: $missing")
        AgentTools.SETTING_LABELS.values.forEach { label ->
            assertTrue(label.lowercase().split(" ").first() in Agent.SYSTEM_PROMPT.lowercase(), "setting $label")
        }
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

    @Test
    fun `add_space builds the Rust workspace in one call and leaves only the impossible part open`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val built = json(
            tools.propose(
                """{"ops":[{"op":"add_space","space":{"id":"rust","title":"Rust learning","topic":"rust","icon":"school",
                   "sections":["progress","lessons","recent","saved","auto"]}}]}""",
            ).content,
        )
        assertEquals("true", built["ok"].toString(), built.toString())
        assertEquals(listOf("4: topics not yet covered"), built["open"]!!.jsonArray.map { (it as JsonPrimitive).content })

        val shown = tools.propose(
            """{"summary":"Added a Rust learning tab; a list of topics not yet covered is not possible",
               "requirements":[
                 {"id":"1","text":"learning progress","status":"done"},
                 {"id":"2","text":"recently watched Rust videos","status":"done"},
                 {"id":"3","text":"saved tutorials","status":"done"},
                 {"id":"4","text":"topics not yet covered","status":"unsupported","reason":"No source lists uncovered topics."},
                 {"id":"5","text":"progress updated automatically after a tutorial","status":"done"}]}""",
        )
        val proposal = assertNotNull(shown.proposal, shown.content)
        val e = proposal.preview
        val screen = assertNotNull(e.screens.firstOrNull { it.id == "rust_space" })
        assertEquals("rust_space", e.navigation.tabs.last().screen)
        assertEquals(TabIcon.School, e.navigation.tabs.last().icon)
        // "Done" is the watch history's completed state: no status field, no workflow to disagree with it.
        assertTrue(e.collectionTypes.none { it.id.startsWith("rust") })
        assertTrue(e.workflows.none { it.id.startsWith("rust") })
        assertTrue(e.dataSources.getValue("rust_recent").source == Sources.HISTORY)
        assertEquals(4, (screen.root as com.morphix.runtime.definition.Node.Container).children.size, "auto adds no section")

        val actions = assertNotNull(shown.actions).actions
        assertEquals(Action.CollectionCreate("rust-learning", "Rust learning"), actions.first())
        assertEquals(8, actions.count { it is Action.CollectionAddItem && it.collectionId == "rust-learning" })
        assertTrue(actions.any { it is Action.CollectionCreate && it.id == "rust-saved" })
        assertEquals(RequirementStatus.Unsupported, proposal.requirements.single { it.id == "4" }.status)
        assertTrue(proposal.requirements.filter { it.id != "4" }.all { it.by.isNotEmpty() }, "tagged parts link without by")
        assertTrue(core.performed.isEmpty())
    }

    @Test
    fun `a space's Finished list reads the watch history, like its progress bar`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val shown = tools.propose(
            """{"ops":[{"op":"add_space","space":{"topic":"go","icon":"school","sections":["progress","finished"]}}],"summary":"Added a Go tab"}""",
            "a Go space",
        )
        val finished = assertNotNull(shown.proposal, shown.content).preview.dataSources.getValue("go_finished")
        assertEquals(com.morphix.core.api.WatchState.Completed, finished.filters.watchState)
        assertTrue(finished.filters.fieldEquals.isEmpty())
    }

    @Test
    fun `a space's Explore searches what its lessons were found with, never the bare topic`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val plain = tools.propose(
            """{"ops":[{"op":"add_space","space":{"topic":"rust","icon":"school","sections":["lessons","explore"]}}],"summary":"Added a Rust tab"}""",
            "a Rust space",
        )
        val explore = assertNotNull(plain.proposal, plain.content).preview.dataSources.getValue("rust_explore")
        assertEquals<String?>("rust tutorial", explore.params["text"]?.jsonPrimitive?.content)

        tools.beginRequest()
        val named = tools.propose(
            """{"ops":[{"op":"add_space","space":{"id":"go","topic":"go","search":"golang programming","sections":["explore"]}}],
               "summary":"Added a Go tab"}""",
            "a Go space",
        )
        val goExplore = assertNotNull(named.proposal, named.content).preview.dataSources.getValue("go_explore")
        assertEquals<String?>("golang programming", goExplore.params["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun `add_space reuses an existing collection and refuses an unknown section`() = runTest {
        val withTrack = FakeCore(
            mapOf(Sources.SEARCH to rust, Sources.COLLECTIONS to listOf(Row.Collection("go-learning", "Go learning", itemCount = 3))),
        )
        val tools = AgentTools(withTrack, { defaultExperience() })
        tools.beginRequest()
        val bad = json(
            tools.execute(
                call("propose_changes", """{"ops":[{"op":"add_space","space":{"topic":"go","sections":["progress","quiz"]}}]}"""),
                "a Go space",
            ).content,
        )
        assertEquals("unknown_section", bad["errors"]!!.jsonArray.first().jsonObject["code"]!!.let { (it as JsonPrimitive).content })

        // Fields beside "op" work too, and the existing go-learning collection is neither created nor refilled.
        val shown = tools.execute(
            call(
                "propose_changes",
                """{"ops":[{"op":"add_space","topic":"go","sections":["progress","lessons"]}],"summary":"Added a Go tab"}""",
            ),
            "a Go space",
        )
        assertNotNull(shown.proposal, shown.content)
        assertNull(shown.actions, "nothing to create or fill")
    }

    @Test
    fun `a text reply over kept parts is sent back once, then the summary call shows the card`() = runTest {
        var turn = 0
        val model = ChatModel {
            turn++
            when (turn) {
                1 -> reply(
                    "propose_changes",
                    """{"ops":[{"op":"add_space","space":{"topic":"cooking","icon":"star","sections":["saved"]}}]}""",
                    "a"
                )

                2 -> ChatReply("{\"summary\":\"Created a Cooking space\"}")

                else -> reply("propose_changes", """{"summary":"Added a Cooking tab with a saved list"}""", "b")
            }
        }
        val result = Agent(model, tools()).run("a cooking space")
        assertNotNull(assertIs<AgentOutcome.Proposed>(result.outcome).proposal)
        assertTrue(result.conversation.filterIsInstance<ChatMessage.User>().any { "only kept" in it.text })
    }

    @Test
    fun `a text reply that still leaves kept parts unshown says nothing changed`() = runTest {
        var turn = 0
        val model = ChatModel {
            turn++
            if (turn == 1) {
                reply(
                    "propose_changes",
                    """{"ops":[{"op":"add_space","space":{"topic":"cooking","icon":"star","sections":["saved"]}}]}""",
                    "a"
                )
            } else {
                ChatReply("Created a Cooking workspace.")
            }
        }
        val text = assertIs<AgentOutcome.Reply>(Agent(model, tools()).run("a cooking space").outcome).text
        assertTrue(text.endsWith(Agent.NOTHING_CHANGED), text)
    }

    @Test
    fun `add_space reads sections written as objects and checks the icon`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val badIcon =
            json(
                tools.propose("""{"ops":[{"op":"add_space","space":{"topic":"cooking","icon":"restaurant"}}]}""", "a cooking space").content
            )
        val error = badIcon["errors"]!!.jsonArray.first().jsonObject
        assertEquals("ops[0]", (error["targetId"] as JsonPrimitive).content)
        assertTrue("school" in error.toString(), error.toString())
        val shown = tools.propose(
            """{"ops":[{"op":"add_space","space":{"topic":"cooking","icon":"star","sections":[{"type":"saved","title":"Recipes"}]}}],
               "summary":"Added a Cooking tab"}""",
            "a cooking space",
        )
        val screen = assertNotNull(shown.proposal, shown.content).preview.screens.single { it.id == "cooking_space" }
        assertEquals(1, (screen.root as com.morphix.runtime.definition.Node.Container).children.size, "only the saved section")
    }

    @Test
    fun `every request carries the layout, with each screen's inner tabs`() = runTest {
        val layout = assertNotNull(tools().layoutPrompt())
        assertTrue("Library → library" in layout, layout)
        assertTrue("inner tabs in library_root: History, Subscriptions, Collections" in layout, layout)
        var system = ""
        Agent(
            ChatModel { request ->
                system = (request.messages.first() as ChatMessage.System).text
                ChatReply("ok")
            },
            tools()
        ).run("hi")
        assertTrue(layout in system, "the layout is in the system prompt")
    }

    @Test
    fun `an op that changes nothing is refused, so no part rests on it`() = runTest {
        val tools = tools()
        tools.beginRequest()
        // The collection list is already compact: the card would drop the op yet claim the part.
        val request = "Rename my Watch later collection to Later and make the cards compact"
        val same = tools.propose(
            """{"part":"compact","ops":[{"op":"set_props","id":"collection_items","props":{"cardStyle":"compact"}}]}""",
            request,
        )
        assertTrue("op_changes_nothing" in same.content, same.content)
        val other = tools.propose(
            """{"part":"compact","ops":[{"op":"set_props","id":"for_you_list","props":{"cardStyle":"compact"}}]}""",
            request,
        )
        assertTrue(other.content.startsWith("{\"ok\":true"), other.content)
    }

    @Test
    fun `a workflow is not gated on a setting the request never mentions`() = runTest {
        val workflow = """{"op":"upsert_workflow","workflow":{"id":"%s","name":"Course","trigger":{"event":"playback.completed"},
            "conditions":[%s{"condition":"inCollection","collectionId":"c1"}],
            "actions":[{"action":"history.markCompleted","args":{"videoId":{"ref":"event.videoId"}}}]}}"""
        val gate = """{"condition":"settingEnabled","key":"autoplayNext"},"""
        val request = "When I finish a video in my Watch later collection, mark it completed"

        val tools = tools()
        tools.beginRequest()
        val gated = tools.propose("""{"ops":[${workflow.format("autoplayNext", gate)}]}""", request)
        assertTrue("unasked_setting_gate" in gated.content, gated.content)
        assertTrue("add a workflow with a new id" in gated.content, gated.content)
        val own = tools.propose("""{"ops":[${workflow.format("course_done", "")}]}""", request)
        assertTrue(own.content.startsWith("{\"ok\":true"), own.content)

        // Asked for in so many words, the gate is the user's choice.
        tools.beginRequest()
        val asked = tools.propose(
            """{"ops":[${workflow.format("course_done", gate)}]}""",
            "When autoplay is on and I finish a video in my Watch later collection, mark it completed",
        )
        assertTrue(asked.content.startsWith("{\"ok\":true"), asked.content)
    }

    @Test
    fun `adding to a collection that does not exist asks instead of creating it`() = runTest {
        val tools = tools()
        tools.preview("rust tutorial")
        tools.beginRequest()
        val guessed = tools.propose(
            """{"actions":[{"type":"collection.create","id":"holiday","name":"Holiday"},
               {"type":"collection.addFromQuery","collectionId":"holiday","query":{"source":"search","params":{"text":"rust tutorial"}}}]}""",
            "Add Rust videos to my Holiday collection",
        )
        assertTrue("collection_not_found" in guessed.content, guessed.content)
        assertTrue("Watch later" in guessed.content, guessed.content)

        // Nor is another collection quietly used in its place.
        val swapped = tools.propose(
            """{"actions":[{"type":"collection.addFromQuery","collectionId":"c1","query":{"source":"search","params":{"text":"rust tutorial"}}}]}""",
            "Add Rust videos to my Holiday collection",
        )
        assertTrue("collection_not_found" in swapped.content, swapped.content)

        // A collection the user asks to be new is not a guess.
        tools.beginRequest()
        val asked = tools.propose(
            """{"actions":[{"type":"collection.create","id":"holiday","name":"Holiday"}]}""",
            "Create a new collection called Holiday",
        )
        assertTrue(asked.content.startsWith("{\"ok\":true"), asked.content)
    }

    @Test
    fun `a list of a collection nobody creates is refused until a part creates it`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val request = "A cooking tab with a new recipes collection"
        val list = """{"op":"set_data_source","name":"recipeItems","query":{"source":"collection","params":{"collectionId":"recipes"}}}"""
        tools.propose("""{"part":"tab","ops":[$list]}""", request).also { assertTrue(it.content.startsWith("{\"ok\":true"), it.content) }
        val requirements = """[{"id":"tab","text":"A cooking tab","status":"done"},
            {"id":"collection","text":"A new recipes collection","status":"done"}]"""
        val missing = tools.propose(
            """{"ops":[],"summary":"Added a Cooking tab and a recipes collection","requirements":$requirements}""",
            request
        )
        assertNull(missing.proposal)
        assertTrue("unknown_collection" in missing.content && "'recipes'" in missing.content, missing.content)

        tools.propose("""{"part":"collection","actions":[{"type":"collection.create","id":"recipes","name":"Recipes"}]}""", request)
        val shown = tools.propose(
            """{"ops":[],"summary":"Added a Cooking tab and a recipes collection","requirements":$requirements}""",
            request
        )
        assertNotNull(shown.proposal, shown.content)
    }

    @Test
    fun `a preview says when only some rows match a word of the request`() = runTest {
        val mixed = listOf(
            Row.Video("a", "https://youtube.com/watch?v=a", "Kotlin coroutines tutorial"),
            Row.Video("b", "https://youtube.com/watch?v=b", "Cooking pasta at home"),
            Row.Video("c", "https://youtube.com/watch?v=c", "Rust ownership tutorial"),
        )
        val tools = AgentTools(FakeCore(mapOf(Sources.HISTORY to mixed)), { defaultExperience() })
        val request = "Make a dashboard of all my unfinished tutorials"
        val query = """{"query":{"source":"history"},"sample":3}"""
        val note = json(tools.execute(call("preview_query", query), request).content)["note"]
        assertTrue(note.toString().contains("Only 2 of 3 rows have \\\"tutorial\\\""), note.toString())

        val narrowed = """{"query":{"source":"history","filters":{"titleContainsAny":["tutorial"]}},"sample":3}"""
        assertNull(json(tools.execute(call("preview_query", narrowed), request).content)["note"])
    }

    @Test
    fun `renaming a collection to the name it already has is refused`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val request = "Rename my Watch later collection to Later"
        val same = tools.propose(
            """{"part":"rename","actions":[{"type":"collection.rename","collectionId":"c1","name":"Watch later"}]}""",
            request,
        )
        assertTrue("action_changes_nothing" in same.content, same.content)
    }

    @Test
    fun `an action an earlier part already has is refused`() = runTest {
        val tools = tools()
        tools.beginRequest()
        val request = "Stop playback after 30 minutes and make it true black"
        val sleep = """{"part":"sleep","actions":[{"type":"player.sleep","minutes":30}]}"""
        tools.propose(sleep, request).also { assertTrue(it.content.startsWith("{\"ok\":true"), it.content) }
        val again = tools.propose(sleep, request)
        assertTrue("duplicate_action" in again.content, again.content)
    }

    private suspend fun AgentTools.preview(text: String) =
        execute(call("preview_query", """{"query":{"source":"search","params":{"text":"$text"}},"sample":3}"""))

    private companion object {
        const val RUST = "a Rust learning workspace: learning progress, recently watched Rust videos, saved tutorials, " +
            "topics not yet covered, and progress updated automatically after a tutorial"
    }
}
