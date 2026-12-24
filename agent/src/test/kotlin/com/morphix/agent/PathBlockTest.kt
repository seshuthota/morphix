package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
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
    fun `a summary that is too long ends after a word`() = runTest {
        find("gpu", "cache")
        val long = "word ".repeat(60)
        val op = path("GPUs" to listOf("gpu1"), "KV cache" to listOf("cache1"))
        val summary = call(AgentTools.PROPOSE_CHANGES, """{"ops":[$op],"summary":"$long"}""").proposal!!.summary
        assertTrue(summary.endsWith("word…") && summary.length <= AgentTools.MAX_SUMMARY + 1, summary)
    }
}
