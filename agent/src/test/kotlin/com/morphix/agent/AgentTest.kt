package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.CardStyleSpec
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.ExperienceValidator
import com.morphix.runtime.definition.PatchCodec
import com.morphix.runtime.definition.RustWorkspace
import com.morphix.runtime.definition.TabIcon
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class AgentTest {

    private val start = defaultExperience()
    private val core = FakeCore(
        mapOf(
            Sources.COLLECTIONS to listOf(Row.Collection("c1", "Rust", type = "course", itemCount = 4, completedCount = 1)),
            Sources.FEED to (1..8).map { Row.Video("v$it", "https://youtube.com/watch?v=v$it", "Video $it") },
        ),
    )

    private fun tools(experience: Experience? = start) = AgentTools(core, { experience })

    private fun call(name: String, vararg args: Pair<String, Any>) = ToolCall(
        "c",
        name,
        buildJsonObject {
            args.forEach { (key, value) ->
                when (value) {
                    is String -> put(key, value)
                    is kotlinx.serialization.json.JsonElement -> put(key, value)
                    else -> error("unsupported")
                }
            }
        },
    )

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun latestStyle(e: Experience) = VideoListSpec.of(
        e.screen(DefaultIds.HOME)!!.root.components().first {
            it.id ==
                DefaultIds.FOR_YOU_LIST
        }
    ).cardStyle

    // Tools ---------------------------------------------------------------------------------------

    @Test
    fun `get_definition returns the outline, a scope and a screen`() = runTest {
        // The outline is an indented text tree: one node per line, the data source after an arrow.
        val outline = tools().execute(call("get_definition", "scope" to "outline")).content
        assertTrue(outline.lines().any { it == "home \"Morphix\"" }, outline)
        assertTrue(outline.contains("VideoList ${DefaultIds.FOR_YOU_LIST} ← recommended"), outline)
        assertTrue(outline.length < 3_500, "outline is ${outline.length} chars")

        val workflows = Json.parseToJsonElement(tools().execute(call("get_definition", "scope" to "workflows")).content)
        assertEquals(2, (workflows as JsonArray).size)

        val screen = json(tools().execute(call("get_definition", "scope" to "screen:home")).content)
        assertEquals("home", (screen["id"] as JsonPrimitive).content)

        val screens = Json.parseToJsonElement(tools().execute(call("get_definition", "scope" to "screens")).content)
        assertTrue((screens as JsonArray).any { (it as JsonObject)["id"]!!.let { id -> (id as JsonPrimitive).content } == "library" })

        val unknown = json(tools().execute(call("get_definition", "scope" to "screen:nope")).content)
        assertEquals(false, (unknown["ok"] as JsonPrimitive).content.toBoolean())
    }

    @Test
    fun `names are grouped without losing one`() {
        assertEquals(
            "back, queue.{add,skip}, item.setField",
            AgentReference.grouped(listOf("back", "queue.add", "queue.skip", "item.setField"))
        )
        assertTrue("playNextInCollection" in Agent.SYSTEM_PROMPT)
    }

    @Test
    fun `every action is named once, in the prompt or in propose_changes`() {
        val catalog = CapabilityCatalog.Default
        val names = catalog.actions.map { it.name }
        val propose = AgentTools(FakeCore(), { start }).specs.single { it.name == AgentTools.PROPOSE_CHANGES }.description
        val line = AgentReference.names(catalog).lines().single { it.startsWith("Workflow and button actions") }
        val others = names.filter { it !in AgentTools.PROPOSED_ACTIONS }
        assertTrue(AgentReference.grouped(others) in line, line)
        val runs = AgentTools.DATA_ACTIONS + AgentTools.PLAYER_ACTIONS + "collection.addFromQuery"
        assertEquals(runs.toSet(), AgentTools.PROPOSED_ACTIONS.keys)
        AgentTools.PROPOSED_ACTIONS.keys.forEach { assertTrue(it in propose && it !in line, it) }
    }

    @Test
    fun `the history count comes with the watch time`() = runTest {
        val days = (1..30).map { Row.Day(day = it.toLong(), playedMs = 120_000, streak = it) }
        val tools = AgentTools(FakeCore(mapOf(Sources.WATCH_DAYS to days)), { start })
        val told = json(tools.execute(call("list_user_data", "kind" to "history")).content)
        assertEquals(
            listOf("2", "14", "60", "30"),
            listOf("minutesToday", "minutesLast7Days", "minutesLast30Days", "daysInARow").map {
                (told[it] as JsonPrimitive).content
            }
        )
    }

    @Test
    fun `get_capabilities lists sources, actions and the patch schema`() = runTest {
        assertTrue(tools().execute(call("get_capabilities", "scope" to "sources")).content.contains("- feed ("))
        assertTrue(tools().execute(call("get_capabilities", "scope" to "actions")).content.contains("playRelated"))
        val patch = tools().execute(call("get_capabilities", "scope" to "patch")).content
        assertTrue(patch.contains("set_props") && patch.contains("add_tab") && patch.contains("upsert_workflow"))
        // The add_space section (about 0.8k) replaces the reads and calls of a hand-built workspace.
        assertTrue(patch.length < 5_200, "patch scope is ${patch.length} chars")
        com.morphix.runtime.definition.VideoSection.entries.forEach { section ->
            assertTrue("\"${section.name.lowercase()}\"" in patch, "the patch scope does not name the ${section.name} section")
        }
        val feed = tools().execute(call("get_capabilities", "scope" to "feed")).content
        assertTrue("tune_feed" in feed && "user.lastFinishedVideo" in feed && feed.length < 3_200, "feed scope is ${feed.length} chars")
        val modes = tools().execute(call("get_capabilities", "scope" to "modes")).content
        assertTrue(
            "get_capabilities(modes)" in patch && "set_mode" in modes && modes.length < 2_000,
            "modes scope is ${modes.length} chars"
        )
        val components = tools().execute(call("get_capabilities", "scope" to "components")).content
        assertTrue(components.contains("- Stat") && components.contains("cardStyle standard|compact|large|tile|feed"), components)
        // A component name alone is accepted as its schema.
        assertTrue(tools().execute(call("get_capabilities", "scope" to "schema:VideoList")).content.contains("cardStyle"))
        assertTrue(tools().execute(call("get_capabilities", "scope" to "schema:Workflow")).content.contains("trigger"))
        assertTrue(tools().execute(call("get_capabilities", "scope" to "schema:Nope")).content.contains("unknown_scope"))
        // The obvious wrong names get a hint that points at the right one.
        assertTrue(tools().execute(call("get_capabilities", "scope" to "schema:DataSource")).content.contains("\"source\""))
        assertTrue(
            tools().execute(call("get_capabilities", "scope" to "schema:set_data_source")).content.contains("get_capabilities(patch)")
        )
        assertTrue(tools().execute(call("get_capabilities", "scope" to "navigation")).content.contains("get_definition(navigation)"))
    }

    @Test
    fun `list_user_data gives summaries only`() = runTest {
        val collections = json(tools().execute(call("list_user_data", "kind" to "collections")).content)
        assertEquals("1", (collections["count"] as JsonPrimitive).content)
        assertTrue(collections.toString().contains("Rust"))
        val history = json(tools().execute(call("list_user_data", "kind" to "history")).content)
        assertEquals(setOf("count", "minutesToday", "minutesLast7Days", "minutesLast30Days", "daysInARow"), history.keys)
    }

    private fun actions(vararg list: JsonObject) = buildJsonArray { list.forEach { add(it) } }

    private fun action(type: String, vararg fields: Pair<String, Any>) = buildJsonObject {
        put("type", type)
        fields.forEach { (key, value) ->
            when (value) {
                is Int -> put(key, value)
                is Boolean -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    @Test
    fun `perform_actions checks ids, describes the actions and performs nothing`() = runTest {
        val tools = tools()
        // Video ids are unknown until a query has shown them.
        val early = tools.execute(
            call(
                "perform_actions",
                "summary" to "Add",
                "actions" to actions(action("collection.addItem", "collectionId" to "c1", "videoId" to "v1")),
            ),
        )
        assertTrue("unknown_video" in early.content)
        assertNull(early.actions)

        tools.execute(call("preview_query", "query" to buildJsonObject { put("source", "feed") }, "sample" to JsonPrimitive(8)))
        val outcome = tools.execute(
            call(
                "perform_actions",
                "summary" to "Start a Kotlin list",
                "actions" to actions(
                    action("collection.create", "id" to "kotlin", "name" to "Kotlin"),
                    action("collection.addItem", "collectionId" to "kotlin", "videoId" to "v1"),
                    action("collection.addItem", "collectionId" to "c1", "videoId" to "v8"),
                    action("collection.rename", "collectionId" to "c1", "name" to "Rust 2"),
                ),
            ),
        )
        val proposal = outcome.actions!!
        assertEquals(4, proposal.actions.size)
        assertEquals(
            listOf(
                "Create the collection \"Kotlin\"",
                "Add \"Video 1\" to \"Kotlin\"",
                "Add \"Video 8\" to \"Rust\"",
                "Rename \"Rust\" to \"Rust 2\"",
            ),
            proposal.lines,
        )
        assertTrue(core.performed.isEmpty())
    }

    @Test
    fun `perform_actions rejects other actions, unknown collections and types, and warns on delete`() = runTest {
        val tools = tools()
        fun run(vararg list: JsonObject) = kotlinx.coroutines.runBlocking {
            tools.execute(call("perform_actions", "summary" to "x", "actions" to actions(*list)))
        }
        assertTrue("unknown_channel" in run(action("unsubscribe", "channelId" to "UC1")).content)
        assertTrue("action_not_allowed" in run(action("history.remove", "videoId" to "v1")).content)
        assertTrue("unknown_collection" in run(action("collection.rename", "collectionId" to "nope", "name" to "x")).content)
        assertTrue("duplicate_collection" in run(action("collection.create", "id" to "c1", "name" to "Again")).content)
        assertTrue("unknown_collection_type" in run(action("collection.create", "name" to "Typed", "collectionType" to "course")).content)
        assertTrue("nothing_to_propose" in tools.execute(call("perform_actions", "summary" to "x", "actions" to actions())).content)

        val created = run(action("collection.create", "name" to "Rainy day!")).actions!!
        assertEquals("rainy-day", (created.actions.single() as com.morphix.core.api.Action.CollectionCreate).id)

        val delete = run(action("collection.delete", "collectionId" to "c1")).actions!!
        assertTrue("4 item(s)" in delete.warnings.single())
        assertTrue(core.performed.isEmpty())
    }

    @Test
    fun `perform_actions can propose player controls, downloads and settings`() = runTest {
        val tools = tools()
        val outcome = tools.execute(
            call(
                "perform_actions",
                "summary" to "Set the player up for bed",
                "actions" to actions(
                    action("player.sleep", "minutes" to 30, "mode" to "closeApp"),
                    action("player.audioOnly", "enabled" to true),
                    action("download.save"),
                    action("settings.set", "key" to "sponsorBlock", "enabled" to true),
                ),
            ),
        )
        val proposal = assertNotNull(outcome.actions)
        assertEquals(4, proposal.actions.size)
        assertEquals("Close the app after 30 minutes", proposal.lines[0])
        assertEquals("Play audio only", proposal.lines[1])
        assertEquals("Save the video playing now for offline playback", proposal.lines[2])
        assertEquals("Turn on Skip sponsors", proposal.lines[3])

        val badMinutes = tools.execute(
            call("perform_actions", "summary" to "x", "actions" to actions(action("player.sleep", "minutes" to 0))),
        )
        assertTrue("invalid_action" in badMinutes.content)

        val badSetting = tools.execute(
            call("perform_actions", "summary" to "x", "actions" to actions(action("settings.set", "key" to "theme", "enabled" to true))),
        )
        assertTrue("invalid_action" in badSetting.content)
        assertTrue(core.performed.isEmpty())
    }

    @Test
    fun `a combined proposal checks actions against the patch it previews`() = runTest {
        val tools = tools()
        tools.execute(call("preview_query", "query" to buildJsonObject { put("source", "feed") }, "sample" to JsonPrimitive(8)))
        val ops = Json.parseToJsonElement(
            """[{"op":"upsert_collection_type","collectionType":{"id":"rust-track","name":"Rust track",
                "fields":[{"key":"topic","type":"text"},{"key":"status","type":"text"}]}}]"""
        )
        val combined = tools.execute(
            call(
                "propose_changes",
                "summary" to "A Rust track with a collection",
                "ops" to ops,
                "actions" to actions(
                    action("collection.create", "id" to "rust", "name" to "Rust", "collectionType" to "rust-track"),
                    action("collection.addItem", "collectionId" to "rust", "videoId" to "v1"),
                ),
            ),
        )
        val proposal = assertNotNull(combined.proposal)
        assertEquals("rust-track", proposal.preview.collectionTypes.single().id)
        val actions = assertNotNull(combined.actions)
        assertEquals(2, actions.actions.size)
        assertTrue(core.performed.isEmpty())

        // Against the current definition the type does not exist yet, so an action-only call rejects it.
        val alone = tools.execute(
            call(
                "perform_actions",
                "summary" to "x",
                "actions" to actions(action("collection.create", "name" to "Rust", "collectionType" to "rust-track")),
            ),
        )
        assertTrue("unknown_collection_type" in alone.content)

        // A bad action fails the whole combined call, with its index.
        val bad = tools.execute(
            call(
                "propose_changes",
                "summary" to "x",
                "ops" to ops,
                "actions" to actions(action("collection.addItem", "collectionId" to "nope", "videoId" to "v1")),
            ),
        )
        assertNull(bad.proposal)
        assertTrue("unknown_collection" in bad.content)
    }

    @Test
    fun `a multi-part request needs a requirements checklist checked in code`() = runTest {
        val tools = tools()
        val ops = Json.parseToJsonElement(
            """[{"op":"set_content_rules","rules":{"hideShorts":true}},
                {"op":"set_theme","theme":{"mode":"dark"}}]"""
        )
        val request = "Hide Shorts and change the theme"
        val missing = tools.execute(call("propose_changes", "summary" to "Hide Shorts", "ops" to ops), request)
        assertTrue("missing_requirements" in missing.content)

        val requirements = Json.parseToJsonElement(
            """[{"id":"shorts","text":"Hide Shorts","status":"done","by":["op:0"]},
                {"id":"theme","text":"Change the theme","status":"unsupported","reason":"You did not say which theme."}]"""
        )
        val ok = tools.execute(
            call("propose_changes", "summary" to "Hide Shorts; the theme needs a value", "ops" to ops, "requirements" to requirements),
            request,
        )
        val proposal = assertNotNull(ok.proposal)
        assertEquals(2, proposal.requirements.size)
        assertTrue(core.performed.isEmpty())

        val overclaim = tools.execute(
            call("propose_changes", "summary" to "Done, all done", "ops" to ops, "requirements" to requirements),
            request,
        )
        assertNull(overclaim.proposal)
        assertTrue("summary_overclaims" in overclaim.content)
    }

    @Test
    fun `nothing runs after a call has shown the card`() = runTest {
        var turn = 0
        val model = ChatModel {
            turn++
            if (turn > 1) return@ChatModel ChatReply("done")
            ChatReply(
                null,
                listOf(
                    ToolCall(
                        "a",
                        AgentTools.PERFORM_ACTIONS,
                        buildJsonObject {
                            put("summary", "Create a Chess collection")
                            put(
                                "actions",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "collection.create")
                                            put("name", "Chess")
                                        }
                                    )
                                },
                            )
                            put(
                                "requirements",
                                Json.parseToJsonElement(
                                    """[{"id":"c","text":"Chess collection","status":"done","by":["action:0"]}]"""
                                ),
                            )
                        },
                    ),
                    ToolCall(
                        "b",
                        AgentTools.PROPOSE_CHANGES,
                        buildJsonObject {
                            put("summary", "Hide Shorts")
                            put(
                                "ops",
                                Json.parseToJsonElement("""[{"op":"set_content_rules","rules":{"hideShorts":true}}]"""),
                            )
                        },
                    ),
                ),
            )
        }
        val result = Agent(model, tools()).run("create a Chess collection")
        val outcome = assertIs<AgentOutcome.Proposed>(result.outcome)
        assertNotNull(outcome.actions)
        assertNull(outcome.proposal)
        assertTrue(
            result.conversation.filterIsInstance<ChatMessage.Tool>().any { "not_run" in it.content },
        )
    }

    @Test
    fun `a no-op op next to actions is refused rather than dropped from the card`() = runTest {
        val outcome = tools().execute(
            call(
                "propose_changes",
                "summary" to "Create a list",
                "ops" to Json.parseToJsonElement("""[{"op":"set_content_rules","rules":{"hideShorts":false}}]"""),
                "actions" to actions(action("collection.create", "id" to "c9", "name" to "Nine")),
            ),
        )
        assertNull(outcome.proposal)
        assertNull(outcome.actions)
        assertTrue("op_changes_nothing" in outcome.content, outcome.content)
    }

    @Test
    fun `a short follow-up inherits the earlier multi-part request for the nudge`() = runTest {
        var turn = 0
        val model = ChatModel {
            turn++
            if (turn > 1) return@ChatModel ChatReply("done")
            ChatReply(
                null,
                listOf(
                    ToolCall(
                        "c",
                        AgentTools.PROPOSE_CHANGES,
                        buildJsonObject {
                            put("summary", "Hide Shorts and make it dark")
                            put(
                                "ops",
                                Json.parseToJsonElement(
                                    """[{"op":"set_content_rules","rules":{"hideShorts":true}},
                                        {"op":"set_theme","theme":{"mode":"dark"}}]"""
                                ),
                            )
                        },
                    ),
                ),
            )
        }
        val history = listOf(ChatMessage.User("Hide Shorts and change the theme"))
        val result = Agent(model, tools()).run("yes, do it", history)
        assertIs<AgentOutcome.Reply>(result.outcome)
        assertTrue(
            result.conversation.filterIsInstance<ChatMessage.Tool>().any { "missing_requirements" in it.content },
        )
    }

    @Test
    fun `a perform_actions checklist points at actions`() = runTest {
        val tools = tools()
        val requirements = Json.parseToJsonElement(
            """[{"id":"one","text":"Create a list","status":"done","by":["action:0"]},
                {"id":"two","text":"Add a video","status":"needs_user","by":["action:1"]}]"""
        )
        val outcome = tools.execute(
            call(
                "perform_actions",
                "summary" to "Create Kotlin and ask about a video",
                "actions" to actions(
                    action("collection.create", "id" to "kotlin", "name" to "Kotlin"),
                    action("player.sleepEndOfItem"),
                ),
                "requirements" to requirements,
            ),
            "create a list and ask about a video",
        )
        val proposal = assertNotNull(outcome.actions)
        assertEquals(listOf("Create a list", "Add a video"), proposal.requirements.map { it.text })
        assertEquals(RequirementStatus.NeedsUser, proposal.requirements[1].status)
    }

    @Test
    fun `the Rust workspace is one proposal with five checked parts`() = runTest {
        val rustRows = (1..8).map {
            Row.Video("rust$it", "https://youtube.com/watch?v=rust$it", "Rust tutorial $it", channelId = "uc-rust", channelName = "Rusty")
        }
        val core = FakeCore(mapOf(Sources.SEARCH to rustRows, Sources.HISTORY to rustRows))
        val tools = AgentTools(core, { start })
        val preview = tools.execute(
            call(
                "preview_query",
                "query" to buildJsonObject {
                    put("source", "search")
                    put("params", buildJsonObject { put("text", "rust tutorial") })
                },
                "sample" to JsonPrimitive(8),
            ),
        )
        val ids = json(preview.content)["sample"]!!.jsonArray.map { (it.jsonObject["id"] as JsonPrimitive).content }
        val actions = RustWorkspace.actions(ids.take(6), ids.takeLast(2))
        val actionsJson = MorphixJson.encodeToJsonElement(
            kotlinx.serialization.builtins.ListSerializer(Action.serializer()),
            actions,
        ) as kotlinx.serialization.json.JsonArray
        val ops = Json.parseToJsonElement(PatchCodec.encode(RustWorkspace.patch)).jsonObject.getValue("ops").jsonArray
        val requirements = Json.parseToJsonElement(
            """[
                {"id":"progress","text":"Learning progress","status":"done","by":["op:1","op:4"]},
                {"id":"recent","text":"Recently watched Rust videos","status":"done","by":["op:2","op:4"]},
                {"id":"saved","text":"Saved tutorials","status":"done","by":["op:3","op:4"]},
                {"id":"topics","text":"Topics not yet covered","status":"unsupported",
                 "reason":"${RustWorkspace.UNSUPPORTED_REASON}"},
                {"id":"auto","text":"Progress updated after a tutorial","status":"done","by":["op:5"]}
            ]"""
        )
        val outcome = tools.execute(
            call(
                "propose_changes",
                "summary" to "Build the Rust workspace; topics not covered are not possible yet",
                "ops" to ops,
                "actions" to actionsJson,
                "requirements" to requirements,
            ),
            "a Rust learning workspace: learning progress, recently watched Rust videos, saved " +
                "tutorials, topics not yet covered, and progress updated automatically after a tutorial",
        )
        val proposal = assertNotNull(outcome.proposal)
        val checked = assertNotNull(outcome.actions)
        assertEquals(5, proposal.requirements.size)
        assertEquals(RequirementStatus.Unsupported, proposal.requirements.single { it.id == "topics" }.status)
        assertTrue(proposal.preview.collectionTypes.any { it.id == RustWorkspace.TYPE })
        assertTrue(proposal.preview.screens.any { it.id == RustWorkspace.SCREEN })
        assertTrue(proposal.preview.dataSources.keys.containsAll(listOf("rustItems", "rustRecent", "rustSaved", "rustDone")))
        assertTrue(proposal.preview.workflows.any { it.id == "rust-track-status" })
        assertEquals(22, checked.actions.size)
        assertEquals(RustWorkspace.TYPE, (checked.actions.first() as Action.CollectionCreate).type)
        assertTrue(ExperienceValidator.validate(proposal.preview).isEmpty())
        assertTrue(core.performed.isEmpty())
    }

    @Test
    fun `a combined proposal ends the turn with one card`() = runTest {
        val result = Agent(ScriptedChatModel(), AgentTools(FakeCore(EvalCases.rows), { start }))
            .run("Make a chess screen and a collection of chess videos")
        val outcome = assertIs<AgentOutcome.Proposed>(result.outcome)
        assertNotNull(outcome.proposal)
        assertNotNull(outcome.actions)
        assertTrue(outcome.proposal.preview.screens.any { it.id == "chess_library" })
        assertTrue(outcome.actions.actions.any { it is com.morphix.core.api.Action.CollectionCreate })
        assertEquals(listOf("preview_query", "propose_changes", "propose_changes", "propose_changes"), result.steps.map { it.tool })
    }

    @Test
    fun `an action-only proposal ends the turn with the actions waiting`() = runTest {
        val result = Agent(ScriptedChatModel(), AgentTools(FakeCore(EvalCases.rows), { start })).run("make a collection of chess videos")
        val outcome = assertIs<AgentOutcome.Proposed>(result.outcome)
        assertEquals(null, outcome.proposal)
        assertEquals(6, outcome.actions!!.actions.size)
        assertEquals(listOf("preview_query", "propose_changes"), result.steps.map { it.tool })
    }

    @Test
    fun `preview_query validates, then returns a count and at most five samples`() = runTest {
        val ok = json(tools().execute(call("preview_query", "query" to buildJsonObject { put("source", "feed") })).content)
        assertEquals("8", (ok["count"] as JsonPrimitive).content)
        assertEquals(5, ok["sample"]!!.jsonArray.size)
        assertEquals("v1", (ok["sample"]!!.jsonArray.first().jsonObject["id"] as JsonPrimitive).content)

        val bad = json(tools().execute(call("preview_query", "query" to buildJsonObject { put("source", "nope") })).content)
        assertEquals("false", (bad["ok"] as JsonPrimitive).content)
        assertTrue(core.observed.none { it.source == "nope" })
    }

    @Test
    fun `propose_changes validates and never commits or performs anything`() = runTest {
        val ops = Json.parseToJsonElement("""[{"op":"set_content_rules","rules":{"hideShorts":true}}]""")
        val outcome = tools().execute(call("propose_changes", "ops" to ops, "summary" to "Hide Shorts"))
        val proposal = outcome.proposal!!
        assertTrue(proposal.preview.contentRules.hideShorts)
        assertTrue(ExperienceValidator.validate(proposal.preview).isEmpty())
        assertEquals(false, start.contentRules.hideShorts)
        assertTrue(core.performed.isEmpty())

        // The array as a JSON string is accepted too.
        val asString = tools().execute(call("propose_changes", "ops" to ops.toString(), "summary" to "Hide Shorts"))
        assertTrue(asString.proposal != null)
    }

    @Test
    fun `propose_changes returns structured errors, no_change and missing summary`() = runTest {
        val badEnum = Json.parseToJsonElement("""[{"op":"set_props","id":"for_you_list","props":{"cardStyle":"tiny"}}]""")
        val rejected = tools().execute(call("propose_changes", "ops" to badEnum, "summary" to "x"))
        assertNull(rejected.proposal)
        val error = json(rejected.content)["errors"]!!.jsonArray.first().jsonObject
        assertEquals("invalid_enum", (error["code"] as JsonPrimitive).content)
        assertTrue((error["hint"] as JsonPrimitive).content.isNotBlank())

        val same = Json.parseToJsonElement("""[{"op":"set_content_rules","rules":{"hideShorts":false}}]""")
        assertTrue(tools().execute(call("propose_changes", "ops" to same, "summary" to "x")).content.contains("no_change"))

        // Without a summary a call is kept as one part of the proposal, and nothing is shown yet.
        val hide = Json.parseToJsonElement("""[{"op":"set_content_rules","rules":{"hideShorts":true}}]""")
        val kept = tools().execute(call("propose_changes", "ops" to hide))
        assertTrue(kept.content.contains("\"kept\"") && kept.proposal == null, kept.content)
        assertTrue(tools().execute(call("propose_changes")).content.contains("empty_call"))
        assertTrue(tools().execute(call("propose_changes", "summary" to "x")).content.contains("nothing_to_propose"))
        assertTrue(tools().execute(call("propose_changes", "ops" to "not json", "summary" to "x")).content.contains("invalid_ops"))
        assertTrue(tools().execute(call("nope")).content.contains("unknown_tool"))
    }

    // Loop ----------------------------------------------------------------------------------------

    @Test
    fun `a request ends in a proposal after reading the definition`() = runTest {
        val result = Agent(ScriptedChatModel(), tools()).run("please hide shorts")
        val proposed = assertIs<AgentOutcome.Proposed>(result.outcome)
        assertTrue(proposed.proposal!!.preview.contentRules.hideShorts)
        assertEquals(listOf("get_definition", "propose_changes"), result.steps.map { it.tool })
        assertTrue(result.conversation.none { it is ChatMessage.System })
    }

    @Test
    fun `a validation error is fed back and the model corrects itself`() = runTest {
        val result = Agent(ScriptedChatModel(), tools()).run("make the list compact")
        val proposed = assertIs<AgentOutcome.Proposed>(result.outcome)
        assertEquals(CardStyleSpec.Compact, latestStyle(proposed.proposal!!.preview))
        assertEquals(listOf(true, false, true), result.steps.map { it.ok })
    }

    @Test
    fun `the loop stops at the iteration cap`() = runTest {
        var calls = 0
        val spinning = ChatModel {
            calls++
            ChatReply(null, listOf(ToolCall("c$calls", "get_definition", buildJsonObject { put("scope", "theme") })))
        }
        val result = Agent(spinning, tools(), maxIterations = 4).run("anything")
        assertIs<AgentOutcome.Failed>(result.outcome)
        assertEquals(4, calls)
    }

    @Test
    fun `a tool call the provider rejects is explained to the model, which then recovers`() = runTest {
        var calls = 0
        val scripted = ScriptedChatModel()
        val flaky = ChatModel { request ->
            if (calls++ == 0) throw InvalidToolCallException("attempted to call tool 'proposeChanges'")
            assertTrue(
                request.messages.any {
                    it is ChatMessage.User && it.text.contains("propose_changes") && it.text.contains("rejected")
                },
            )
            // The scripted model answers the real request, which is still the first user message.
            scripted.complete(
                request.copy(
                    messages = request.messages.filterNot {
                        it is ChatMessage.User &&
                            it.text.startsWith("(Automatic")
                    },
                ),
            )
        }
        val result = Agent(flaky, tools()).run("hide shorts")
        assertIs<AgentOutcome.Proposed>(result.outcome)
        assertEquals("invalid_tool_call", result.steps.first().tool)
    }

    @Test
    fun `a model failure and an empty reply are reported, not thrown`() = runTest {
        val broken = Agent(ChatModel { error("timeout") }, tools()).run("x")
        assertTrue(assertIs<AgentOutcome.Failed>(broken.outcome).reason.contains("timeout"))
        val silent = Agent(ChatModel { ChatReply("  ") }, tools()).run("x")
        assertIs<AgentOutcome.Failed>(silent.outcome)
    }

    @Test
    fun `history is passed to the model so a follow-up can answer a question`() = runTest {
        val agent = Agent(ScriptedChatModel(), tools())
        val first = agent.run("what about shorts?")
        assertTrue(assertIs<AgentOutcome.Reply>(first.outcome).text.contains("hidden"))
        val second = agent.run("hide the shorts", first.conversation)
        assertIs<AgentOutcome.Proposed>(second.outcome)
        assertTrue(second.conversation.size > first.conversation.size)
    }

    private class Shelf(private val inUse: String? = null) : LayoutShelf {
        val saved = mutableListOf("Evening")
        override fun names() = saved.toList()
        override fun save(name: String) = if (name in saved) "There is already a layout called that." else null.also { saved += name }
        override fun find(name: String) = saved.firstOrNull { it.equals(name, ignoreCase = true) }?.let { LayoutOffer(it, it, it == inUse) }
    }

    @Test
    fun `a request to watch something is answered with videos to tap`() = runTest {
        val day = 86_400_000L
        val video = Row.Video(
            "k1",
            "https://youtube.com/watch?v=k1",
            "Why bread rises",
            channelId = "kz",
            channelName = "Kurzgesagt",
            channelUrl = "https://youtube.com/channel/kz",
            durationSec = 610,
            uploadedAt = 98 * day,
        )
        val core = FakeCore(mapOf(Sources.SEARCH to listOf(video)))
        val query = json("""{"query":{"source":"search","params":{"text":"bread"}}}""")
        val replies = ArrayDeque(
            listOf(
                ToolCall("a", AgentTools.PREVIEW_QUERY, query),
                ToolCall("b", AgentTools.SHOW_VIDEOS, json("""{"text":"The latest one on bread.","videoIds":["k1"]}""")),
            ),
        )
        val seen = mutableListOf<ChatRequest>()
        val tools = AgentTools(core, { start }, now = { 100 * day })
        // One read is allowed: showing what was found is an answer, not another read.
        val result = Agent({
            seen += it
            ChatReply(null, listOf(replies.removeFirst()))
        }, tools, maxReads = 1).run("play the one about bread")
        val reply = assertIs<AgentOutcome.Reply>(result.outcome)
        assertEquals("The latest one on bread.", reply.text)
        assertEquals(listOf(video), reply.videos)
        assertTrue(core.performed.isEmpty(), "nothing plays until the user taps")
        val rows = (seen.last().messages.last() as ChatMessage.Tool).content
        assertTrue("\"lengthMin\":10" in rows && "\"uploadedDaysAgo\":2" in rows, rows)

        // A channel seen through its video can be followed, on a card.
        val card = tools.execute(
            ToolCall(
                "c",
                AgentTools.PROPOSE_CHANGES,
                json("""{"actions":[{"type":"subscribe","channels":["kurzgesagt"]}],"summary":"Follow Kurzgesagt"}""")
            ),
            "follow them",
        )
        val action = assertNotNull(card.actions, card.content).actions.single()
        assertEquals("kz", assertIs<Action.Subscribe>(action).channelId)
        assertEquals(listOf("Follow Kurzgesagt"), card.actions!!.lines)
    }

    @Test
    fun `videos the model was not shown cannot be answered with`() = runTest {
        val made = tools().execute(ToolCall("a", AgentTools.SHOW_VIDEOS, json("""{"text":"Here","videoIds":["invented"]}""")))
        assertNull(made.reply)
        assertTrue("unknown_video" in made.content, made.content)
    }

    @Test
    fun `following a followed channel or leaving an unknown one is refused, and the queue can be emptied`() = runTest {
        val core = FakeCore(mapOf(Sources.SUBSCRIPTIONS to listOf(Row.Channel("tl", "https://youtube.com/channel/tl", "Tech Lab"))))
        val tools = AgentTools(core, { start })
        suspend fun act(action: String) = tools.execute(
            ToolCall("a", AgentTools.PROPOSE_CHANGES, json("""{"actions":[$action],"summary":"Do it"}""")),
            "do it",
        )
        assertTrue("no_change" in act("""{"type":"subscribe","channels":["Tech Lab"]}""").content)
        assertTrue("unknown_channel" in act("""{"type":"unsubscribe","channels":["Nobody"]}""").content)
        assertEquals(listOf("Stop following Tech Lab"), act("""{"type":"unsubscribe","channels":["Tech Lab"]}""").actions?.lines)
        assertEquals(listOf<Action>(Action.QueueClear), act("""{"type":"queue.clear"}""").actions?.actions)
    }

    @Test
    fun `a saved layout is offered, not switched to, and ends the turn`() = runTest {
        var asked: ChatRequest? = null
        val model = ChatModel { request ->
            check(asked == null) { "the model was called again after the offer" }
            asked = request
            ChatReply("Switched!", listOf(ToolCall("a", AgentTools.SHOW_LAYOUT, buildJsonObject { put("name", "evening") })))
        }
        val result = Agent(model, AgentTools(FakeCore(), { start }, layouts = Shelf())).run("switch to my evening layout")
        val reply = assertIs<AgentOutcome.Reply>(result.outcome)
        assertEquals(LayoutOffer("Evening", "Evening"), reply.layout)
        assertTrue("Switched" !in reply.text, reply.text)
        assertTrue("Layouts the user saved: \"Evening\"" in (asked!!.messages.first() as ChatMessage.System).text)
    }

    @Test
    fun `saving never replaces a layout, and an unknown or current one is not offered`() = runTest {
        val shelf = Shelf(inUse = "Evening")
        val tools = AgentTools(FakeCore(), { start }, layouts = shelf)
        suspend fun use(tool: String, name: String) = tools.execute(call(tool, "name" to name))
        tools.beginRequest()
        val before = assertNotNull(tools.savedLayoutsPrompt())
        assertTrue("\"ok\":true" in use(AgentTools.SAVE_LAYOUT, "Focus").content)
        // The prompt keeps the list from before, or the model takes the new layout for an old one it replaced.
        assertEquals(before, tools.savedLayoutsPrompt())
        assertTrue("not_saved" in use(AgentTools.SAVE_LAYOUT, "Focus").content)
        assertEquals(listOf("Evening", "Focus"), shelf.saved)
        assertTrue("unknown_layout" in use(AgentTools.SHOW_LAYOUT, "Work").content)
        val current = use(AgentTools.SHOW_LAYOUT, "Evening")
        assertNull(current.reply)
        assertTrue("no_change" in current.content)
        assertTrue(AgentTools(FakeCore(), { start }).specs.none { it.name == AgentTools.SAVE_LAYOUT })
    }

    @Test
    fun `remember keeps a note the next request sees, and forget removes it`() = runTest {
        val memory = InMemoryNotes { 1L }
        val tools = AgentTools(FakeCore(), { defaultExperience() }, memory = memory)
        val requests = mutableListOf<ChatRequest>()
        val model = ChatModel { request ->
            requests += request
            when (requests.size) {
                1 -> ChatReply(null, listOf(ToolCall("a", AgentTools.REMEMBER, buildJsonObject { put("text", "Learning Rust") })))
                2 -> ChatReply("I'll keep that in mind.")
                3 -> ChatReply(null, listOf(ToolCall("b", AgentTools.FORGET, buildJsonObject { put("id", "m0") })))
                else -> ChatReply("Forgotten.")
            }
        }
        val agent = Agent(model, tools)
        val first = agent.run("remember that I'm learning Rust")
        assertEquals("I'll keep that in mind.", assertIs<AgentOutcome.Reply>(first.outcome).text)
        assertEquals(listOf("Learning Rust"), memory.all().map { it.text })
        val system = (requests[1].messages.first() as ChatMessage.System).text
        assertTrue(system.contains("- [m0] Learning Rust"), system)
        assertTrue(requests[0].tools.any { it.name == AgentTools.REMEMBER })

        agent.run("forget that", first.conversation)
        assertTrue(memory.all().isEmpty())
        assertTrue((requests.last().messages.first() as ChatMessage.System).text.contains("Notes the user").not())
    }

    @Test
    fun `memory refuses blanks, duplicates, long notes and a full store, and no memory means no tools`() = runTest {
        val memory = InMemoryNotes()
        val tools = AgentTools(FakeCore(), { defaultExperience() }, memory = memory)
        suspend fun remember(
            text: String
        ) = tools.execute(ToolCall("x", AgentTools.REMEMBER, buildJsonObject { put("text", text) })).content
        assertTrue(remember("Likes chess").contains("\"ok\":true"))
        assertTrue(remember("likes chess").contains("already remembered"))
        assertTrue(remember(" ").contains("empty"))
        assertTrue(remember("x".repeat(MemoryNotes.MAX_LENGTH + 1)).contains("under"))
        repeat(MemoryNotes.MAX_NOTES) { memory.add("note $it") }
        assertTrue(remember("one more").contains("full"))
        assertTrue(tools.execute(ToolCall("y", AgentTools.FORGET, buildJsonObject { put("id", "nope") })).content.contains("unknown_note"))

        val plain = AgentTools(FakeCore(), { defaultExperience() })
        assertTrue(plain.specs.none { it.name == AgentTools.REMEMBER || it.name == AgentTools.FORGET })
        assertEquals(null, plain.memoryPrompt())
    }

    /** Rejects the first request as too large, as Groq's free tier does, then answers normally. */
    private fun tooLargeOnce(model: ChatModel): ChatModel {
        var rejected = false
        return ChatModel { request ->
            if (!rejected) {
                rejected = true
                throw ModelException(413, "Request too large for model: Limit 8000, Requested 9100")
            }
            model.complete(request)
        }
    }

    @Test
    fun `reads stay in full while the provider accepts the request size`() = runTest {
        val requests = mutableListOf<ChatRequest>()
        val model = ChatModel { request ->
            requests += request
            when (requests.size) {
                1 -> ChatReply(null, listOf(ToolCall("a", "get_definition", buildJsonObject { put("scope", "outline") })))
                2 -> ChatReply(null, listOf(ToolCall("b", "get_definition", buildJsonObject { put("scope", "theme") })))
                3 -> ChatReply(null, listOf(ToolCall("c", "get_definition", buildJsonObject { put("scope", "navigation") })))
                else -> ChatReply("done")
            }
        }
        assertIs<AgentOutcome.Reply>(Agent(model, tools()).run("look around").outcome)
        val sent = requests.last().messages.filterIsInstance<ChatMessage.Tool>()
        assertEquals(3, sent.size)
        assertTrue(sent.none { it.content.contains("omitted") }, sent.joinToString { it.content.take(60) })
    }

    @Test
    fun `a too-large rejection retries the step with the tight budget`() = runTest {
        var calls = 0
        val model = ChatModel {
            calls++
            ChatReply("done")
        }
        val result = Agent(tooLargeOnce(model), tools()).run("hello")
        assertEquals("done", assertIs<AgentOutcome.Reply>(result.outcome).text)
        assertEquals(1, calls)
    }

    @Test
    fun `older read results are trimmed from what is sent, but kept in the conversation`() = runTest {
        val requests = mutableListOf<ChatRequest>()
        val model = ChatModel { request ->
            requests += request
            when (requests.size) {
                1 -> ChatReply(null, listOf(ToolCall("a", "get_definition", buildJsonObject { put("scope", "outline") })))
                2 -> ChatReply(null, listOf(ToolCall("b", "get_definition", buildJsonObject { put("scope", "theme") })))
                3 -> ChatReply(null, listOf(ToolCall("c", "get_definition", buildJsonObject { put("scope", "navigation") })))
                4 -> ChatReply("done")
                else -> error("too many")
            }
        }
        val result = Agent(tooLargeOnce(model), tools()).run("look around")
        assertIs<AgentOutcome.Reply>(result.outcome)
        val sent = requests[3].messages.filterIsInstance<ChatMessage.Tool>()
        assertTrue(sent.first().content.contains("omitted"), sent.first().content)
        assertTrue(sent.last().content.length > 50)
        // The result the UI keeps still has the real content.
        assertTrue(result.conversation.filterIsInstance<ChatMessage.Tool>().first().content.length > 50)
    }

    @Test
    fun `a request over the character budget drops the older kept read`() = runTest {
        val requests = mutableListOf<ChatRequest>()
        val model = ChatModel { request ->
            requests += request
            when (requests.size) {
                1 -> ChatReply(null, listOf(ToolCall("a", "get_definition", buildJsonObject { put("scope", "all") })))
                2 -> ChatReply(null, listOf(ToolCall("b", "get_definition", buildJsonObject { put("scope", "all") })))
                3 -> ChatReply(null, listOf(ToolCall("c", "get_definition", buildJsonObject { put("scope", "all") })))
                else -> ChatReply("done")
            }
        }
        val result = Agent(tooLargeOnce(model), tools()).run("read it all")
        assertIs<AgentOutcome.Reply>(result.outcome)

        val sent = requests.last().messages.filterIsInstance<ChatMessage.Tool>()
        assertEquals(3, sent.size)
        assertTrue(sent.first().content.contains("omitted"), "the older full read should be omitted")
        assertTrue(sent.last().content.contains("\"navigation\""), "the newest read stays in full")
        // The UI keeps every full result regardless of what the model was sent.
        assertEquals(3, result.conversation.filterIsInstance<ChatMessage.Tool>().count { it.content.length > 1_000 })
    }

    @Test
    fun `a combined proposal is counted against the tight budget, so the older read goes first`() = runTest {
        val requests = mutableListOf<ChatRequest>()
        var rejected = false
        val model = ChatModel { request ->
            requests += request
            if (!rejected) {
                rejected = true
                throw ModelException(413, "Request too large for model: Limit 8000")
            }
            ChatReply("done")
        }
        // Two large reads and a large proposal already in the conversation: the older read must go,
        // and the newest read plus the proposal stay in full.
        val history = listOf(
            ChatMessage.Tool("a", "get_definition", "x".repeat(5_000)),
            ChatMessage.Tool("b", "get_definition", "y".repeat(5_000)),
            ChatMessage.Assistant(
                null,
                listOf(
                    ToolCall(
                        "c",
                        "propose_changes",
                        buildJsonObject {
                            put(
                                "ops",
                                buildJsonArray {
                                    repeat(30) { index ->
                                        add(
                                            buildJsonObject {
                                                put("op", "set_theme")
                                                put(
                                                    "theme",
                                                    buildJsonObject {
                                                        put("seedColor", "#12345$index")
                                                        put("pad", "z".repeat(700))
                                                    }
                                                )
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    ),
                ),
            ),
        )
        val result = Agent(model, tools()).run("continue", history)
        assertIs<AgentOutcome.Reply>(result.outcome)
        assertEquals(2, requests.size)
        val sent = requests.last().messages.filterIsInstance<ChatMessage.Tool>()
        assertTrue(sent.first().content.contains("omitted"), "the older read should be omitted")
        assertTrue(sent.last().content.length > 3_000, "the newest read stays in full")
        val call = requests.last().messages.filterIsInstance<ChatMessage.Assistant>().single().toolCalls.single()
        assertEquals("propose_changes", call.name)
        assertTrue(call.arguments.toString().contains("omitted"), "the proposal's arguments go before the newest read")
        // The conversation view sent is now inside the tight budget.
        val chars = requests.last().messages.filterNot { it is ChatMessage.System }.sumOf { message ->
            when (message) {
                is ChatMessage.System -> 0

                is ChatMessage.User -> message.text.length

                is ChatMessage.Assistant ->
                    (message.text?.length ?: 0) + message.toolCalls.sumOf { it.name.length + it.arguments.toString().length + 20 }

                is ChatMessage.Tool -> message.content.length + 20
            }
        }
        val fixed = Agent.SYSTEM_PROMPT.length + tools().specs.sumOf {
            it.name.length + it.description.length + it.parameters.toString().length + 40
        }
        assertTrue(chars + fixed <= ContextBudget.TIGHT.maxChars, "sent ${chars + fixed} chars")
    }

    @Test
    fun `set_navigation keeps existing tab icons when the model omits them`() = runTest {
        val model = ChatModel {
            ChatReply(
                null,
                listOf(
                    ToolCall(
                        "c",
                        "propose_changes",
                        buildJsonObject {
                            put("summary", "Keep the tabs")
                            put(
                                "ops",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("op", "set_navigation")
                                            put(
                                                "navigation",
                                                buildJsonObject {
                                                    put(
                                                        "tabs",
                                                        buildJsonArray {
                                                            listOf("home", "search", "library").forEach { id ->
                                                                add(
                                                                    buildJsonObject {
                                                                        put("id", id)
                                                                        put("screen", if (id == "search") "native.search" else id)
                                                                        put("label", id)
                                                                    },
                                                                )
                                                            }
                                                        },
                                                    )
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    ),
                ),
            )
        }
        val result = Agent(model, tools()).run("swap the Subscriptions tab for Search")
        val proposal = assertIs<AgentOutcome.Proposed>(result.outcome).proposal!!
        assertEquals(TabIcon.Library, proposal.preview.navigation.tabs.single { it.id == "library" }.icon)
    }

    @Test
    fun `the change card describes a patch in plain words`() = runTest {
        val result = Agent(ScriptedChatModel(), tools()).run("dark teal theme with rounded corners")
        val proposal = assertIs<AgentOutcome.Proposed>(result.outcome).proposal!!
        assertEquals(ThemeMode.Dark, proposal.preview.theme.mode)
        val lines = PatchDescriber.describe(proposal.patch)
        assertEquals(1, lines.size)
        assertTrue(lines.single().startsWith("Theme: mode: dark"), lines.single())

        val workflow = PatchDescriber.describe(com.morphix.runtime.definition.DemoPatches.continueLearningTrack)
        assertTrue(workflow.last().contains("when a video plays to its end, if the video is in a course collection"), workflow.last())
    }

    @Test
    fun `an automation for videos the user never watched is said to fit nothing, once`() = runTest {
        val history = listOf(Row.Video(id = "h1", url = "u", title = "Rust in an hour", channelName = "Rust"))
        val tools = AgentTools(FakeCore(mapOf(Sources.HISTORY to history)), { start })
        suspend fun propose(word: String) = tools.execute(
            ToolCall(
                "1",
                "propose_changes",
                Json.parseToJsonElement(
                    """{"summary":"Plays them faster.","ops":[{"op":"upsert_workflow","workflow":{"id":"fast","name":"Fast",
                "trigger":{"event":"playback.started"},"conditions":[{"condition":"videoMatches","match":{"about":["$word"]}}],
                "actions":[{"action":"player.speed","args":{"speed":1.5}}]}}]}"""
                ).jsonObject,
            ),
            "Play $word videos at 1.5x"
        )
        tools.beginRequest()
        assertTrue("matches_nothing_watched" in propose("podcast").content)
        val card = PatchDescriber.describe(propose("podcast").proposal!!.patch).single()
        assertTrue(card.endsWith("if the video fits: podcast, set the speed of this video (speed: 1.5)"), card)
        tools.beginRequest()
        assertTrue(propose("rust").proposal != null)
    }

    @Test
    fun `the card says when a mode next starts and what skipping depends on`() {
        val noon = java.time.LocalDateTime.of(2026, 1, 5, 12, 0)
        val night = com.morphix.runtime.definition.PatchOp.SetMode(
            com.morphix.runtime.definition.Mode(
                "night",
                "Night",
                moment = com.morphix.runtime.definition.Moment(from = "23:00", to = "06:00"),
                settings = com.morphix.runtime.definition.ModeSettings(autoplayNext = false),
            ),
        )
        assertEquals("Mode \"Night\", 23:00 to 06:00 (next from Mon 23:00): autoplay off", PatchDescriber.describe(night, noon))
        val twice = com.morphix.runtime.definition.Patch(listOf(night, night))
        assertEquals(1, PatchDescriber.describe(twice, noon).size)
    }

    @Test
    fun `a comma before and does not make another part`() {
        assertEquals(2, Requirements.partCount("On weekday mornings show me only short videos, and long ones in the evening."))
        assertEquals(3, Requirements.partCount("Dark mode, big text, and no Shorts"))
    }
}
