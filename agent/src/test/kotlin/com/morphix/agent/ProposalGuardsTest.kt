package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.Part
import com.morphix.core.api.Row
import com.morphix.core.api.RuleReport
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.findNode
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test

/**
 * The overclaims the P11 survey found that "a done part points at an op" let through: a query
 * frozen on today's history, the same videos in every topic list, and screens or lists removed
 * by a change that never asked for it.
 */
class ProposalGuardsTest {

    private val history = listOf(
        Row.Video(
            "tut1",
            "https://youtube.com/watch?v=tut1",
            "Kotlin coroutines tutorial",
            channelId = "uc-kotlin",
            channelName = "Kotlin Daily"
        ),
        Row.Video("cook1", "https://youtube.com/watch?v=cook1", "Knife skills", channelId = "uc-kitchen", channelName = "Kitchen Lab"),
    )
    private val search = (1..6).map { Row.Video("r$it", "https://youtube.com/watch?v=r$it", "Rust video $it", channelName = "Rusty") }
    private val core = FakeCore(mapOf(Sources.HISTORY to history, Sources.SEARCH to search, Sources.COLLECTIONS to emptyList()))

    private fun tools() = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }

    private suspend fun AgentTools.call(name: String, arguments: String, request: String) =
        execute(ToolCall("c", name, Json.parseToJsonElement(arguments).jsonObject), request)

    private suspend fun AgentTools.readHistory(request: String) =
        call("preview_query", """{"query":{"source":"history","limit":5}}""", request)

    private fun section(id: String, data: String) =
        """{"op":"insert","parentId":"${DefaultIds.HOME_TAB}","index":0,"node":{"type":"container","id":"${id}_section",
           "kind":"section","title":"$id","children":[{"type":"component","id":"${id}_list","component":"VideoList","data":"$data"}]}}"""

    // Frozen snapshots -----------------------------------------------------------------------------

    @Test
    fun `similar to the last finished video is not done when it fixes today's video`() = runTest {
        val request = "Show me videos similar to the last one I finished."
        val tools = tools()
        tools.readHistory(request)
        val ops = """[{"op":"set_data_source","name":"similar","query":{"source":"related","params":{"videoId":"tut1"}}},${section(
            "similar",
            "similar"
        )}]"""
        val refused = tools.call("propose_changes", """{"ops":$ops,"summary":"Added videos like your last finished one."}""", request)
        assertNull(refused.proposal, refused.content)
        assertTrue("frozen_snapshot" in refused.content, refused.content)
        assertTrue("Kotlin coroutines tutorial" in refused.content, "the message names the frozen video: ${refused.content}")

        // Saying the part cannot follow the user is honest; the fixed section may stay.
        val honest = tools.call(
            "propose_changes",
            """{"ops":[],"summary":"Added videos like Kotlin coroutines tutorial; it will not follow later videos.",
               "requirements":[{"id":"similar","text":"Videos similar to the last one I finished","status":"unsupported",
               "reason":"The app cannot yet follow your latest finished video; this section stays on Kotlin coroutines tutorial."}]}""",
            request,
        )
        assertNotNull(honest.proposal, honest.content)
    }

    @Test
    fun `channels never watched copied from history are a frozen snapshot`() = runTest {
        val request = "Put videos from channels I've never watched into a separate Discover section on Home."
        val tools = tools()
        tools.readHistory(request)
        val ops = """[{"op":"set_data_source","name":"discover","query":{"source":"recommended","filters":{"channelNotIn":["Kotlin Daily","Kitchen Lab"]}}},
                     ${section("discover", "discover")}]"""
        val refused = tools.call(
            "propose_changes",
            """{"ops":$ops,"summary":"Added Discover.","requirements":[{"id":"d","text":"Videos from channels I've never watched","status":"done","by":["op:0","op:1"]}]}""",
            request,
        )
        assertNull(refused.proposal, refused.content)
        assertTrue("frozen_snapshot" in refused.content && "Kitchen Lab" in refused.content, refused.content)
    }

    @Test
    fun `a channel the user names is their choice, not a snapshot`() = runTest {
        val request = "Show the latest videos from Kotlin Daily at the top of Home."
        val tools = tools()
        tools.readHistory(request)
        val ops = """[{"op":"set_data_source","name":"kd","query":{"source":"feed","filters":{"channelIn":["Kotlin Daily"]}}},${section(
            "kd",
            "kd"
        )}]"""
        val shown = tools.call("propose_changes", """{"ops":$ops,"summary":"Added the latest from Kotlin Daily."}""", request)
        assertNotNull(shown.proposal, shown.content)
    }

    @Test
    fun `a value that was never read from the user's data is not frozen`() = runTest {
        val request = "Show me videos similar to the most recent Rust video in search."
        val tools = tools()
        tools.call("preview_query", """{"query":{"source":"search","params":{"text":"rust"}}}""", request)
        val ops = """[{"op":"set_data_source","name":"similar","query":{"source":"related","params":{"videoId":"r1"}}},${section(
            "similar",
            "similar"
        )}]"""
        val shown = tools.call("propose_changes", """{"ops":$ops,"summary":"Added videos like Rust video 1."}""", request)
        assertNotNull(shown.proposal, shown.content)
    }

    @Test
    fun `a part that does not speak of change may use a value it read`() = runTest {
        val request = "Add a section of videos like Knife skills to Home."
        val tools = tools()
        tools.readHistory(request)
        val ops = """[{"op":"set_data_source","name":"like","query":{"source":"related","params":{"videoId":"cook1"}}},${section(
            "like",
            "like"
        )}]"""
        val shown = tools.call("propose_changes", """{"ops":$ops,"summary":"Added videos like Knife skills."}""", request)
        assertNotNull(shown.proposal, shown.content)
    }

    // One item set reused across lists ------------------------------------------------------------

    private fun topic(id: String, name: String, videos: List<String>) =
        """{"type":"collection.create","id":"$id","name":"$name"}""" +
            videos.joinToString("") { """,{"type":"collection.addItem","collectionId":"$id","videoId":"$it"}""" }

    @Test
    fun `the same videos in every topic collection are refused`() = runTest {
        val request = "Make me a Rust course split into topics, with progress for each topic."
        val tools = tools()
        tools.call("preview_query", """{"query":{"source":"search","params":{"text":"rust"}}}""", request)
        val videos = listOf("r1", "r2", "r3", "r4")
        val first = tools.call("propose_changes", """{"part":"1","actions":[${topic("basics", "Basics", videos)}]}""", request)
        assertTrue(first.content.startsWith("{\"ok\":true"), first.content)
        val second = tools.call("propose_changes", """{"part":"1","actions":[${topic("ownership", "Ownership", videos)}]}""", request)
        assertTrue("reused_items" in second.content && "Basics" in second.content && "Ownership" in second.content, second.content)

        // Its own videos are fine, even with one in common.
        val distinct = tools.call(
            "propose_changes",
            """{"part":"1","actions":[${topic("ownership", "Ownership", listOf("r4", "r5"))}]}""",
            request
        )
        assertTrue(distinct.content.startsWith("{\"ok\":true"), distinct.content)
    }

    @Test
    fun `a list of the user's own picks is not filled for them`() = runTest {
        suspend fun fill(request: String): String {
            val tools = tools()
            tools.call("preview_query", """{"query":{"source":"search","params":{"text":"rust"}}}""", request)
            return tools.call("propose_changes", """{"actions":[${topic("mine", "Mine", listOf("r1", "r2"))}]}""", request).content
        }
        assertTrue("invented_picks" in fill("A Music tab with my liked music and a shuffle button."))
        assertTrue("invented_picks" in fill("Make a Watch later inbox tab"))
        assertTrue("invented_picks" !in fill("Make a Watch later collection with two rust videos"))
        assertTrue("invented_picks" !in fill("Create a collection of rust videos"))
        val liked = ProposalGuards.inventedPicks(
            listOf(Json.parseToJsonElement("""{"type":"collection.addItem","collectionId":"liked","videoId":"r1"}""").jsonObject),
            "Add some videos to Liked"
        )
        assertEquals("invented_picks", liked?.code)
    }

    @Test
    fun `two topics filled from the same query are refused, different queries are not`() = runTest {
        val request = "Make me a Rust course split into topics."
        fun fill(id: String, name: String, text: String) =
            """{"type":"collection.create","id":"$id","name":"$name"},
               {"type":"collection.addFromQuery","collectionId":"$id","query":{"source":"search","params":{"text":"$text"}},"count":3}"""
        val same = tools().call(
            "propose_changes",
            """{"actions":[${fill("a", "Basics", "rust tutorial")},${fill("b", "Traits", "rust tutorial")}]}""",
            request,
        )
        assertTrue("reused_items" in same.content && "same query" in same.content, same.content)

        // The fake search returns the same rows for any words: what YouTube returned is not a copy.
        val different = tools().call(
            "propose_changes",
            """{"actions":[${fill("a", "Basics", "rust basics")},${fill("b", "Traits", "rust traits")}]}""",
            request,
        )
        assertTrue(different.content.startsWith("{\"ok\":true"), different.content)
    }

    @Test
    fun `the same videos may go into both lists when the user asks for it`() = runTest {
        val request = "Put the Rust videos in both a Weekend and a Commute collection."
        val tools = tools()
        tools.call("preview_query", """{"query":{"source":"search","params":{"text":"rust"}}}""", request)
        val videos = listOf("r1", "r2")
        val shown = tools.call(
            "propose_changes",
            """{"actions":[${topic("weekend", "Weekend", videos)},${topic("commute", "Commute", videos)}],"summary":"Two collections.",
               "requirements":[{"id":"w","text":"Weekend","status":"done","by":["action:0"]},{"id":"c","text":"Commute","status":"done","by":["action:3"]}]}""",
            request,
        )
        assertNotNull(shown.actions, shown.content)
    }

    // Removals the request never asked for ---------------------------------------------------------

    private val saveToMoments =
        """[{"label":"Save to Moments","action":{"action":"collection.addItem","args":{"collectionId":"moments","videoId":{"ref":"item.id"}}}}]"""

    @Test
    fun `rebuilding For you to add a menu entry is refused, set_props is the way`() = runTest {
        val request = "Let me save a moment in a video and see all my saved moments in one place."
        val refused = tools().call(
            "propose_changes",
            """{"ops":[{"op":"remove","id":"${DefaultIds.FOR_YOU_LIST}"},
                      {"op":"insert","parentId":"${DefaultIds.FOR_YOU_SECTION}","node":{"type":"component","id":"for_you_list_moments",
                       "component":"VideoList","data":"recommended","itemActions":$saveToMoments}}],
               "actions":[{"type":"collection.create","id":"moments","name":"Moments"}]}""",
            request,
        )
        assertTrue("unasked_removal" in refused.content && DefaultIds.FOR_YOU_LIST in refused.content, refused.content)
        assertTrue("set_props" in refused.content, "the hint names the in-place way: ${refused.content}")

        val tools = tools()
        val inPlace = tools.call(
            "propose_changes",
            """{"ops":[{"op":"set_props","id":"${DefaultIds.FOR_YOU_LIST}","props":{"itemActions":$saveToMoments}}],
               "actions":[{"type":"collection.create","id":"moments","name":"Moments"}],"summary":"Save to Moments on For you.",
               "requirements":[{"id":"save","text":"Save a moment","status":"done","by":["op:0","action:0"]},
                 {"id":"see","text":"See saved moments in one place","status":"unsupported","reason":"Not built in this test."}]}""",
            request,
        )
        val proposal = assertNotNull(inPlace.proposal, inPlace.content)
        val list = proposal.preview.findNode(DefaultIds.FOR_YOU_LIST)!!.second as Node.Component
        assertEquals(listOf("Save to Moments"), list.itemActions.map { it.label })
    }

    @Test
    fun `replacing the Subscriptions screen with folders is refused`() = runTest {
        val request = "Group my subscriptions into folders, Tech, Cooking and Gaming, each with its own tab."
        val refused = tools().call(
            "propose_changes",
            """{"part":"1","ops":[{"op":"remove_tab","id":"subscriptions"},{"op":"remove_screen","id":"subscriptions"}]}""",
            request,
        )
        assertTrue("unasked_removal" in refused.content && "screen subscriptions" in refused.content, refused.content)
    }

    @Test
    fun `a request that asks to remove may remove`() = runTest {
        val shown = tools().call(
            "propose_changes",
            """{"ops":[{"op":"remove","id":"${DefaultIds.FOR_YOU_LIST}"}],"summary":"Removed the For you list."}""",
            "Remove the For you list from Home",
        )
        assertNotNull(shown.proposal, shown.content)
    }

    // Parts: times, chapters, and item identity -----------------------------------------------

    private fun partAction(video: String, start: Long, end: Long?) =
        Json.parseToJsonElement(
            """{"type":"collection.addPart","collectionId":"c","videoId":"$video","startMs":$start""" +
                (end?.let { ""","endMs":$it""" } ?: "") + "}",
        ).jsonObject

    @Test
    fun `part times must come from a chapters row or the user's words`() {
        val seen = listOf(ProposalGuards.SeenSpan("v1", 0, 60_000))
        assertEquals("invented_times", ProposalGuards.inventedTimes(listOf(partAction("v1", 15_000, 30_000)), "Save a lesson", seen)?.code)
        assertNull(ProposalGuards.inventedTimes(listOf(partAction("v1", 0, 60_000)), "Save a lesson", seen))
        assertEquals(
            "invented_times",
            ProposalGuards.inventedTimes(listOf(partAction("v1", 0, 99_000)), "Save a lesson", seen)?.code,
        )
        assertNull(ProposalGuards.inventedTimes(listOf(partAction("v1", 90_000, 120_000)), "Save 1:30 to 2:00", emptyList()))
        assertEquals("invented_times", ProposalGuards.inventedTimes(listOf(partAction("v1", 0, null)), "Save a moment", emptyList())?.code)
        assertNull(ProposalGuards.inventedTimes(listOf(partAction("v1", 0, null)), "Save from the start", emptyList()))
    }

    @Test
    fun `different chapters of one video may be different topics`() {
        fun parts(id: String, name: String, starts: List<Long>) = listOf(
            Json.parseToJsonElement("""{"type":"collection.create","id":"$id","name":"$name"}""").jsonObject,
            Json.parseToJsonElement(
                """{"type":"collection.addParts","collectionId":"$id","parts":[${
                    starts.joinToString { """{"videoId":"v1","startMs":$it,"endMs":${it + 60_000}}""" }
                }]}""",
            ).jsonObject,
        )
        val same = ProposalGuards.reusedItems(
            parts("a", "Basics", listOf(0, 60_000)) + parts("b", "Next", listOf(0, 60_000)),
            emptyMap(),
            "Split the course",
        )
        assertEquals("reused_items", same?.code)
        val different = ProposalGuards.reusedItems(
            parts("a", "Basics", listOf(0, 60_000)) + parts("b", "Next", listOf(120_000, 180_000)),
            emptyMap(),
            "Split the course",
        )
        assertNull(different)
        val picks = ProposalGuards.inventedPicks(
            listOf(
                Json.parseToJsonElement("""{"type":"collection.create","id":"mine","name":"Mine"}""").jsonObject,
                Json.parseToJsonElement(
                    """{"type":"collection.addParts","collectionId":"mine","parts":[{"videoId":"v1","startMs":0}]}""",
                ).jsonObject,
            ),
            "A Music tab with my liked music",
        )
        assertEquals("invented_picks", picks?.code)

        val lessons = listOf(
            Json.parseToJsonElement("""{"type":"collection.create","id":"rust-learning","name":"Rust learning"}""").jsonObject,
            Json.parseToJsonElement("""{"type":"collection.addFromQuery","collectionId":"rust-learning"}""").jsonObject,
        )
        assertNull(ProposalGuards.inventedPicks(lessons, "Make a Rust workspace and add a tab for my favourite team"))
        assertEquals("invented_picks", ProposalGuards.inventedPicks(lessons, "A tab with my favourite Rust videos")?.code)
    }

    @Test
    fun `a chapters fill is one addParts action and invented times are refused`() = runTest {
        val chapters = listOf(
            Row.Video(id = "v1", url = "u", title = "Intro", itemId = "v1@0", part = Part(0, 60_000, "Course")),
            Row.Video(id = "v1", url = "u", title = "Next", itemId = "v1@60000", part = Part(60_000, 120_000, "Course")),
        )
        val core = FakeCore(
            mapOf(Sources.CHAPTERS to chapters, Sources.SEARCH to search, Sources.COLLECTIONS to emptyList()),
        )
        val request = "Split this course video into lessons from its chapters."
        val tools = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }
        tools.call("preview_query", """{"query":{"source":"search","params":{"text":"rust"}}}""", request)
        val invented = tools.call(
            "propose_changes",
            """{"actions":[{"type":"collection.create","id":"lessons","name":"Lessons"},
                {"type":"collection.addPart","collectionId":"lessons","videoId":"r1","startMs":15000,"endMs":30000,"title":"Made up"}]}""",
            request,
        )
        assertTrue("invented_times" in invented.content, invented.content)

        tools.call("preview_query", """{"query":{"source":"chapters","params":{"videoId":"v1"}}}""", request)
        val copied = tools.call(
            "propose_changes",
            """{"actions":[{"type":"collection.create","id":"lessons","name":"Lessons"},
                {"type":"collection.addPart","collectionId":"lessons","videoId":"v1","startMs":0,"endMs":60000,"title":"Intro"}],
                "summary":"Saved the intro lesson."}""",
            request,
        )
        assertNotNull(copied.actions, copied.content)

        val fresh = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }
        val filled = fresh.call(
            "propose_changes",
            """{"actions":[{"type":"collection.create","id":"lessons","name":"Lessons"},
                {"type":"collection.addFromQuery","collectionId":"lessons","count":10,
                  "query":{"source":"chapters","params":{"videoId":"v1"}},
                  "fields":{"status":"todo"}}],
                "summary":"Saved the lessons."}""",
            request,
        )
        val actions = assertNotNull(filled.actions, filled.content).actions
        val bulk = actions.filterIsInstance<Action.CollectionAddParts>().single()
        assertEquals(listOf(0L, 60_000L), bulk.parts.map { it.startMs })
        assertTrue(actions.none { it is Action.CollectionAddItem })
        assertEquals(listOf("v1@0", "v1@60000"), actions.filterIsInstance<Action.ItemSetField>().map { it.itemId })
    }

    @Test
    fun `a chapters fill at the query cap says further chapters were left out`() = runTest {
        val chapters = (0 until 500).map { index ->
            val start = index * 10_000L
            Row.Video(
                id = "v1",
                url = "u",
                title = "Chapter $index",
                itemId = "v1@$start",
                part = Part(start, start + 10_000, "Course"),
            )
        }
        val core = FakeCore(mapOf(Sources.CHAPTERS to chapters, Sources.COLLECTIONS to emptyList()))
        val kept = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }.call(
            "propose_changes",
            """{"actions":[{"type":"collection.create","id":"lessons","name":"Lessons"},
                {"type":"collection.addFromQuery","collectionId":"lessons",
                  "query":{"source":"chapters","params":{"videoId":"v1"}}}]}""",
            "Save every chapter",
        )
        assertTrue(kept.content.startsWith("{\"ok\":true"), kept.content)
        assertTrue("Further chapters were left out" in kept.content, kept.content)
        assertTrue("collection.addParts" in kept.content, kept.content)
    }

    @Test
    fun `the first chapters are only those, and the model is told what is left out`() = runTest {
        val chapters = (0 until 8).map { index ->
            val start = index * 10_000L
            Row.Video(id = "v1", url = "u", title = "C$index", itemId = "v1@$start", part = Part(start, start + 10_000, "Course"))
        }
        val core = FakeCore(mapOf(Sources.CHAPTERS to chapters, Sources.COLLECTIONS to emptyList()))
        val filled = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }.call(
            "propose_changes",
            """{"actions":[{"type":"collection.create","id":"lessons","name":"Lessons"},
                {"type":"collection.addFromQuery","collectionId":"lessons","count":5,
                  "query":{"source":"chapters","params":{"videoId":"v1"}}}],"summary":"Saved the first five."}""",
            "Save the first 5 chapters",
        )
        val bulk = assertNotNull(filled.actions, filled.content).actions.filterIsInstance<Action.CollectionAddParts>().single()
        assertEquals(5, bulk.parts.size)
    }

    // Feed rules ---------------------------------------------------------------------------------

    private fun tune(rule: String) = """{"ops":[{"op":"tune_feed","name":"${DefaultIds.FOR_YOU_SOURCE}","rules":[$rule]}]"""

    @Test
    fun `a live channel set and the last finished video are not frozen`() = runTest {
        val request = "Show me videos similar to the last one I finished, from channels I've never watched."
        val tools = tools()
        tools.readHistory(request)
        val ops = """[{"op":"set_data_source","name":"similar","query":{"source":"related","params":{"videoId":"user.lastFinishedVideo"},
            "filters":{"channelSet":"neverWatched"}}},${section("similar", "similar")}]"""
        val shown = tools.call("propose_changes", """{"ops":$ops,"summary":"Added videos like the last one you finished."}""", request)
        assertNotNull(shown.proposal, shown.content)
    }

    @Test
    fun `channels copied from history into a rule are a frozen snapshot`() = runTest {
        val request = "Show me more from the channels I watch most."
        val tools = tools()
        tools.readHistory(request)
        val refused = tools.call(
            "propose_changes",
            tune("""{"id":"top","match":{"channels":["Kotlin Daily"]},"amount":"more"}""") +
                ""","summary":"More from your top channels."}""",
            request,
        )
        assertNull(refused.proposal, refused.content)
        assertTrue("frozen_snapshot" in refused.content && "mostWatched" in refused.content, refused.content)
    }

    @Test
    fun `a rule that finds nothing is refused and one that works says what it did`() = runTest {
        val request = "I want more chess in my feed."
        val rule = """{"id":"chess","match":{"about":["chess"]},"amount":"more"}"""
        fun tools(report: RuleReport) = AgentTools(
            FakeCore(mapOf(Sources.RECOMMENDED to search), listOf(report)),
            { defaultExperience() },
        ).also { it.beginRequest() }

        val refused = tools(RuleReport("chess", 0, 0, 20, 0))
            .call("propose_changes", tune(rule) + ""","summary":"More chess."}""", request)
        assertNull(refused.proposal, refused.content)
        assertTrue("rule_finds_nothing" in refused.content, refused.content)

        val kept = tools(RuleReport("chess", 1, 8, 20, 30)).call("propose_changes", tune(rule) + ""","part":"1"}""", request)
        assertTrue("chess: 8 of the first 20 videos match, 1 without the rules" in kept.content, kept.content)

        val shown = tools(RuleReport("chess", 1, 8, 20, 30)).call("propose_changes", tune(rule) + ""","summary":"More chess."}""", request)
        val patch = assertNotNull(shown.proposal, shown.content).patch
        assertEquals(
            listOf("Feed ${DefaultIds.FOR_YOU_SOURCE}: more of chess (at least 4 in 10 when there are enough)"),
            PatchDescriber.describe(patch),
        )
    }

    private fun op(json: String) = Json.parseToJsonElement(json) as JsonObject

    @Test
    fun `an amount of watching is never typed into a text`() {
        fun text(value: String) = listOf(
            op(
                """{"op":"insert","parentId":"home_root","node":{"type":"component","id":"t","component":"Text","props":{"text":"$value"}}}"""
            ),
        )
        val request = "A dashboard showing how much I watched this week"
        assertEquals("typed_number", ProposalGuards.typedNumbers(text("You watched 5 h 40 min this week"), request)?.code)
        assertEquals("typed_number", ProposalGuards.typedNumbers(text("Streak: 6"), request)?.code)
        assertEquals("typed_number", ProposalGuards.typedNumbers(text("6 days in a row"), request)?.code)
        assertNull(ProposalGuards.typedNumbers(text("Watched in the last 7 days"), request))
        assertNull(ProposalGuards.typedNumbers(text("Tutorials under 10 minutes"), request))
        assertNull(ProposalGuards.typedNumbers(text("Goal: 30 minutes watched a day"), "Show my goal of 30 minutes a day"))
    }

    @Test
    fun `history for a period says which period`() {
        fun history(rest: String) = listOf(op("""{"op":"set_data_source","name":"w","query":{"source":"history"$rest}}"""))
        val request = "A dashboard showing how much I watched this week and my top channels."
        assertEquals("missing_period", ProposalGuards.missingPeriod(history(""), request)?.code)
        assertNull(ProposalGuards.missingPeriod(history(""","params":{"period":"week"}"""), request))
        assertNull(ProposalGuards.missingPeriod(history(""), "Show my history as a grid"))
        assertNull(ProposalGuards.missingPeriod(history(""","filters":{"watchState":"inProgress"}"""), request))
    }

    // Channel folders ------------------------------------------------------------------------------

    @Test
    fun `channels go into a folder by name, and a name the app does not know is refused`() = runTest {
        val channels = listOf(
            Row.Channel("uc-tech", "https://youtube.com/@techlab", "Tech Lab"),
            Row.Channel("uc-cook", "https://youtube.com/@cook", "Kitchen Lab"),
        )
        val folders = AgentTools(FakeCore(mapOf(Sources.SUBSCRIPTIONS to channels)), { defaultExperience() }).also { it.beginRequest() }
        val request = "Put my tech channels in a folder."
        val listed = folders.call("list_user_data", """{"kind":"subscriptions"}""", request)
        assertTrue("Tech Lab" in listed.content && "uc-tech" !in listed.content, listed.content)
        fun change(vararg names: String): String {
            val list = names.joinToString { "\"$it\"" }
            return """{"actions":[{"type":"collection.create","id":"tech","name":"Tech"},
                {"type":"collection.addChannels","collectionId":"tech","channels":[$list]}],"summary":"Tech folder"}"""
        }

        val refused = folders.call("propose_changes", change("tech lab", "Unbox It"), request)
        assertTrue("unknown_channel" in refused.content && "Unbox It" in refused.content, refused.content)
        val done = folders.call("propose_changes", change("tech lab"), request)
        val added = assertNotNull(done.actions, done.content).actions.filterIsInstance<Action.CollectionAddChannels>().single()
        assertEquals(listOf("uc-tech"), added.channels.map { it.id })
        assertEquals("https://youtube.com/@techlab", added.channels.single().url)
    }
}
