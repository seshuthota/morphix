package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test

class PathBlockTest {

    /** Each search finds its own videos, and one that turns up for everything. */
    private class SearchCore(private val base: FakeCore = FakeCore()) : MorphixCore by base {
        val searches = mutableListOf<Query>()
        override val catalog = CapabilityCatalog.Default
        override fun observe(query: Query): Flow<QueryState> {
            if (query.source != Sources.SEARCH) return base.observe(query)
            searches += query
            val word = query.params.getValue("text").substringBefore(' ')
            val own = (1..8).map { Row.Video("$word$it", "https://youtube.com/watch?v=$word$it", "$word lesson $it", durationSec = 600) }
            return flowOf(QueryState.Data(listOf(Row.Video("all", "https://youtube.com/watch?v=all", "Everything")) + own, null))
        }
    }

    private val core = SearchCore()
    private val tools = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }

    private suspend fun call(name: String, arguments: String) =
        tools.execute(ToolCall("c", name, Json.parseToJsonElement(arguments).jsonObject), "I want to learn inference engineering")

    private suspend fun find(vararg topics: String) = call(
        AgentTools.FIND_LESSONS,
        """{"topics":[${topics.joinToString { """{"title":"$it topic","search":"$it explained"}""" }}]}""",
    ).content

    private fun path(vararg topics: Pair<String, List<String>>, id: String = "inference") =
        """{"op":"add_path","path":{"id":"$id","title":"Inference engineering","topics":[${
            topics.joinToString { (title, ids) ->
                """{"title":"$title","why":"You need it.","videoIds":[${ids.joinToString { "\"$it\"" }}]}"""
            }
        }]}}"""

    private suspend fun propose(op: String) =
        call(AgentTools.PROPOSE_CHANGES, """{"ops":[$op],"summary":"A path from GPUs to serving, from the beginning"}""")

    @Test
    fun `a path has its topics in order, its own videos for each, and one card`() = runTest {
        val found = find("gpu", "cache", "batching")
        assertEquals(listOf("gpu explained", "cache explained", "batching explained"), core.searches.map { it.params["text"] })
        assertTrue("gpu1 | gpu lesson 1 |  | 10 min" in found, found)
        assertTrue("gpu6" !in found, "a few candidates a topic, not every result: $found")

        val outcome = propose(path("GPUs" to listOf("gpu2", "gpu1"), "KV cache" to listOf("cache1"), "Batching" to listOf("batching3")))
        val proposal = assertNotNull(outcome.proposal, outcome.content)
        val actions = assertNotNull(outcome.actions)
        val create = actions.actions.first() as Action.CollectionCreate
        assertEquals(
            listOf("gpu2" to "GPUs", "gpu1" to "GPUs", "cache1" to "KV cache", "batching3" to "Batching"),
            actions.actions.drop(1).map { it as Action.CollectionAddItem }.map { it.videoId to it.fields["topic"] },
        )
        assertEquals(listOf("GPUs: \"gpu lesson 2\" (10 min)", "GPUs: \"gpu lesson 1\" (10 min)"), actions.lines.subList(1, 3))

        assertEquals(listOf("You need it.", null), actions.actions.subList(1, 3).map { (it as Action.CollectionAddItem).fields["why"] })

        // One list for the whole path, so its length costs no data sources.
        val screen = proposal.preview.screens.single { it.id == "inference_path" }
        val lessons = VideoListSpec.of(screen.root.components().single { it.id == "inference_path_lessons" })
        assertEquals("topic" to true, lessons.groupByField to lessons.numberGroups)
        assertEquals(2, proposal.preview.dataSources.size - defaultExperience().dataSources.size)
        assertTrue(proposal.preview.dataSources.getValue("inference_path_all").params["collectionId"].toString().contains(create.id!!))
        assertEquals("inference_path", proposal.preview.navigation.tabs.last().screen)
        assertEquals(
            listOf("Add the screen \"Inference engineering\""),
            PatchDescriber.describe(proposal.patch).filter { "screen" in it || "data source" in it },
        )
    }

    @Test
    fun `the largest path fits one proposal`() = runTest {
        val words = (1..PathBlock.MAX_TOPICS).map { "t${'a' + it}" }
        find(*words.toTypedArray())
        val topics = words.map { word -> word to (1..PathBlock.MAX_PER_TOPIC).map { "$word$it" } }.toTypedArray()
        val outcome = propose(path(*topics))
        assertNotNull(outcome.proposal, outcome.content)
        assertEquals(1 + PathBlock.MAX_TOPICS * PathBlock.MAX_PER_TOPIC, outcome.actions!!.actions.size)
    }

    @Test
    fun `a video in two topics, a made-up one, an empty topic and a single topic are refused`() = runTest {
        find("gpu", "cache")
        suspend fun refused(code: String, op: String) {
            val outcome = propose(op)
            assertNull(outcome.proposal)
            assertTrue(code in outcome.content, outcome.content)
        }
        refused("video_in_two_topics", path("GPUs" to listOf("all"), "KV cache" to listOf("all", "cache1")))
        refused("unknown_video", path("GPUs" to listOf("gpu1"), "KV cache" to listOf("invented")))
        refused("topic_without_video", path("GPUs" to listOf("gpu1"), "KV cache" to emptyList()))
        refused("invalid_topics", path("GPUs" to listOf("gpu1")))
        refused("invalid_topics", path("GPUs" to listOf("gpu1"), "gpus" to listOf("gpu2")))
    }

    /** A path of three topics as it is once applied, asked to change. */
    private inner class Applied {
        val base = SearchCore(
            FakeCore(
                mapOf(
                    Sources.COLLECTIONS to
                        listOf(Row.Collection("inference-path", "Inference engineering", itemCount = 4, completedCount = 1)),
                    Sources.COLLECTION to listOf(
                        lesson("g1", "GPUs", "Start here."),
                        lesson("g2", "GPUs"),
                        lesson("k1", "KV cache", "It decides cost."),
                        lesson("b1", "Batching"),
                    ),
                ),
            ),
        )
        private var layout = defaultExperience()

        private fun lesson(id: String, topic: String, why: String? = null) = Row.Video(
            id,
            "https://youtube.com/watch?v=$id",
            "Lesson $id",
            watchState = if (id == "g1") WatchState.Completed else WatchState.Unwatched,
            fields = listOfNotNull("topic" to topic, why?.let { "why" to it }).toMap(),
        )

        suspend fun start() = apply {
            find("gpu", "cache")
            layout = propose(path("GPUs" to listOf("gpu1"), "KV cache" to listOf("cache1"))).proposal!!.preview
        }

        suspend fun change(topics: String, read: Boolean = true, search: String? = null): ToolOutcome {
            val tools = tools()
            suspend fun call(name: String, arguments: String) =
                tools.execute(ToolCall("c", name, Json.parseToJsonElement(arguments).jsonObject), "Change my inference path")
            if (read) call(AgentTools.GET_CAPABILITIES, """{"scope":"paths"}""")
            search?.let { call(AgentTools.FIND_LESSONS, """{"topics":[{"title":"$it","search":"$it"}]}""") }
            val op = """{"op":"change_path","path":{"id":"inference","topics":[$topics]}}"""
            return call(AgentTools.PROPOSE_CHANGES, """{"ops":[$op],"summary":"Changed the path"}""")
        }

        fun tools() = AgentTools(base, { layout }).also { it.beginRequest() }

        suspend fun read(): String = AgentTools(base, { layout })
            .execute(ToolCall("c", AgentTools.GET_CAPABILITIES, Json.parseToJsonElement("""{"scope":"paths"}""").jsonObject)).content
    }

    private fun topics(vararg titles: String) = titles.joinToString { """{"title":"$it"}""" }

    @Test
    fun `one read shows how to change a path and every lesson in it`() = runTest {
        val applied = Applied().start()
        val read = applied.read()
        assertTrue("\"Inference engineering\"" in applied.tools().pathsPrompt().orEmpty())
        assertNull(tools.pathsPrompt(), "nothing is said of paths to someone without one")
        assertTrue("change_path" in read && "inference \"Inference engineering\", 1 of 4 watched" in read, read)
        assertTrue(" 2. KV cache (It decides cost.)" in read && "g1 | Lesson g1" in read, read)
        assertEquals(1, read.lines().count { it.endsWith("| watched") }, read)
        assertTrue(
            "There is no path yet." in
                tools.execute(
                    ToolCall("c", AgentTools.GET_CAPABILITIES, Json.parseToJsonElement("""{"scope":"paths"}""").jsonObject)
                ).content
        )
    }

    @Test
    fun `leaving topics out only removes their lessons`() = runTest {
        val outcome = Applied().start().change(topics("KV cache", "Batching"), read = false)
        val actions = assertNotNull(outcome.actions, outcome.content)
        assertNull(outcome.proposal, "the layout stays")
        assertEquals(listOf("g1", "g2"), actions.actions.map { (it as Action.CollectionRemoveItem).videoId })
        assertEquals("Remove \"Lesson g1\" from \"Inference engineering\"", actions.lines.first())
    }

    @Test
    fun `a swapped video, a new topic and a new order are one arrangement`() = runTest {
        val outcome = Applied().start().change(
            """{"title":"Batching"},{"title":"GPUs","videoIds":["g2","quant1"]},{"title":"KV cache"}""",
            search = "quant",
        )
        val actions = assertNotNull(outcome.actions, outcome.content).actions
        assertEquals("g1", (actions[0] as Action.CollectionRemoveItem).videoId)
        assertEquals("quant1" to mapOf("topic" to "GPUs"), (actions[1] as Action.CollectionAddItem).let { it.videoId to it.fields })
        val order = (actions[2] as Action.CollectionArrange).items
        assertEquals(listOf("b1", "g2", "quant1", "k1"), order.map { it.videoId })
        assertEquals(mapOf("topic" to "GPUs", "why" to "Start here."), order[1].fields, "the reason moves to the topic's new first lesson")
        assertEquals(3, actions.size)
        assertEquals("Order: 1. Batching, 2. GPUs, 3. KV cache", outcome.actions!!.lines.last())
    }

    @Test
    fun `a second change to a path in one request replaces the first`() = runTest {
        val applied = Applied().start()
        val tools = applied.tools()
        suspend fun part(topics: String, summary: String = "") = tools.execute(
            ToolCall(
                "c",
                AgentTools.PROPOSE_CHANGES,
                Json.parseToJsonElement(
                    """{"ops":[{"op":"change_path","path":{"id":"inference","topics":[$topics]}}]$summary}""",
                ).jsonObject,
            ),
            "Change my inference path",
        )
        val kept = part(topics("Batching", "KV cache")).content
        assertTrue("\"ok\":true" in kept && "only the summary" in kept, kept)
        assertTrue("already_built" in part(topics("Batching", "KV cache")).content, "the same again would go on for ever")
        assertTrue("topic_without_video" in part(topics("Batching", "Nothing")).content)
        val shown = part(topics("KV cache"), ""","summary":"Only the cache"""")
        val actions = assertNotNull(shown.actions, shown.content).actions
        assertEquals(listOf("g1", "g2", "b1"), actions.map { (it as Action.CollectionRemoveItem).videoId })
    }

    @Test
    fun `an easier lesson takes one model call and goes right after the lesson`() = runTest {
        val asked = mutableListOf<ChatRequest>()
        val applied = Applied().start()
        val model = ChatModel { request ->
            asked += request
            ChatReply(null, listOf(pick("GPUs1", "Slower and only 10 minutes.")))
        }
        val result = Agent(model, applied.tools()).easierLesson("Lesson g1", "Inference engineering")
        val actions = assertNotNull((result.outcome as AgentOutcome.Proposed).actions)
        assertEquals("GPUs1" to "GPUs", (actions.actions[0] as Action.CollectionAddItem).let { it.videoId to it.fields["topic"] })
        assertEquals(listOf("g1", "GPUs1", "g2", "k1", "b1"), (actions.actions[1] as Action.CollectionArrange).items.map { it.videoId })
        assertEquals("An easier video right after this lesson: Slower and only 10 minutes.", actions.summary)
        assertEquals(1, asked.size)
        val question = (asked.single().messages.last() as ChatMessage.User).text
        assertTrue("Not understood: g1 | Lesson g1" in question && "GPUs1 | GPUs lesson 1" in question, question)
        assertEquals(
            PathRequests.easierLesson("Lesson g1", "Inference engineering"),
            (result.conversation.first() as ChatMessage.User).text
        )
        assertEquals(3, result.conversation.size, "a later message sees what was asked and shown")
    }

    @Test
    fun `an easier lesson may search once more, and one that finds nothing goes the usual way`() = runTest {
        val applied = Applied().start()
        val replies = ArrayDeque(
            listOf(
                ChatReply(null, listOf(pick("made-up", ""))),
                ChatReply(null, listOf(ToolCall("s", "search_videos", Json.parseToJsonElement("""{"text":"tensor basics"}""").jsonObject))),
                ChatReply(null, listOf(pick("tensor2", ""))),
            ),
        )
        val found = Agent({ replies.removeFirst() }, applied.tools()).easierLesson("Lesson k1", "Inference engineering")
        assertEquals("tensor2", ((found.outcome as AgentOutcome.Proposed).actions!!.actions[0] as Action.CollectionAddItem).videoId)

        val words = Agent({ ChatReply("Which part was unclear?") }, applied.tools()).easierLesson("Lesson k1", "Inference engineering")
        assertEquals("Which part was unclear?", (words.outcome as AgentOutcome.Reply).text)
        val gone = Agent({ ChatReply("That lesson is gone.") }, applied.tools()).easierLesson("Another", "Inference engineering")
        assertEquals("That lesson is gone.", (gone.outcome as AgentOutcome.Reply).text)
    }

    @Test
    fun `a search for kind video is one for videos`() = runTest {
        val read = call(AgentTools.PREVIEW_QUERY, """{"query":{"source":"search","params":{"text":"bread basics","kind":"video"}}}""")
        assertTrue("\"ok\":false" !in read.content, read.content)
        assertEquals("videos", core.searches.single().params["kind"])
    }

    @Test
    fun `the ops reference comes with the first request, until a provider refuses that much`() = runTest {
        val sizes = mutableListOf<Boolean>()
        val model = ChatModel { request ->
            sizes += AgentReference.PATCH in (request.messages.first() as ChatMessage.System).text
            if (sizes.size == 1) throw ModelException(413, "too large") else ChatReply("Hello")
        }
        Agent(model, tools).run("hi")
        assertEquals(listOf(true, false), sizes)
    }

    private fun pick(id: String, why: String) =
        ToolCall("p", "pick_video", Json.parseToJsonElement("""{"videoId":"$id","why":"$why"}""").jsonObject)

    @Test
    fun `a change to no path, to nothing, or with a made-up video is refused`() = runTest {
        val applied = Applied().start()
        assertTrue("no_change" in applied.change(topics("GPUs", "KV cache", "Batching")).content)
        assertTrue("topic_without_video" in applied.change(topics("GPUs", "Quantization")).content)
        assertTrue("unknown_video" in applied.change("""{"title":"GPUs","videoIds":["nope"]}""").content)
        val none =
            call(AgentTools.PROPOSE_CHANGES, """{"ops":[{"op":"change_path","path":{"id":"x","topics":[{"title":"A"}]}}],"summary":"s"}""")
        assertTrue("unknown_path" in none.content, none.content)
    }

    @Test
    fun `videos hardly anyone watched are candidates only when there is little else`() = runTest {
        fun video(id: String, views: Long) = Row.Video(id, "https://youtube.com/watch?v=$id", id, durationSec = 600, viewCount = views)
        suspend fun found(
            vararg videos: Row.Video
        ) = AgentTools(FakeCore(mapOf(Sources.SEARCH to videos.toList())), { defaultExperience() })
            .execute(ToolCall("c", AgentTools.FIND_LESSONS, Json.parseToJsonElement("""{"topics":["x"]}""").jsonObject)).content

        val proven = found(video("fresh", 0), video("one", 5_000), video("two", 90_000), video("three", 2_000))
        assertTrue("fresh |" !in proven && "three |" in proven, proven)
        val narrow = found(video("fresh", 0), video("one", 5_000), video("few", 300), video("fewer", 16))
        assertTrue("few |" in narrow && "fewer |" in narrow && "fresh |" !in narrow, narrow)
    }

    @Test
    fun `a tab's name is whole words and does not end on a joining one`() {
        assertEquals("Chess openings", PathBlock.tabLabel("Chess openings for beginners"))
        assertEquals("Rust", PathBlock.tabLabel(" Rust "))
        assertEquals("Inference engineers", PathBlock.tabLabel("Inference engineers and more"))
        assertEquals("Donaudampfschifffahr", PathBlock.tabLabel("Donaudampfschifffahrtsgesellschaft"))
    }

    @Test
    fun `a summary that is too long ends after a word`() = runTest {
        find("gpu", "cache")
        val long = "word ".repeat(60)
        val op = path("GPUs" to listOf("gpu1"), "KV cache" to listOf("cache1"))
        val summary = call(AgentTools.PROPOSE_CHANGES, """{"ops":[$op],"summary":"$long"}""").proposal!!.summary
        assertTrue(summary.endsWith("word…") && summary.length <= AgentTools.MAX_SUMMARY + 1, summary)
    }
}
