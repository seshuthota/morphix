package com.morphix.agent

import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.query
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

class FeedBlockTest {

    private class TopicCore(private val rows: Int, private val base: FakeCore = FakeCore()) : MorphixCore by base {
        val asked = mutableListOf<Query>()
        override val catalog = CapabilityCatalog.Default
        override fun observe(query: Query): Flow<QueryState> {
            if (query.source != Sources.TOPIC) return base.observe(query)
            asked += query
            return flowOf(QueryState.Data((1..rows).map { Row.Video("v$it", "https://youtube.com/watch?v=v$it", "Video $it") }, null))
        }
    }

    private fun op(id: String = "ai", extra: String = "", title: String = "AI research") =
        """{"op":"add_feed","feed":{"id":"$id","title":"$title","searches":["new AI paper explained","LLM research paper"]$extra}}"""

    private suspend fun propose(op: String, on: Experience = defaultExperience(), rows: Int = 20): ToolOutcome {
        val tools = AgentTools(TopicCore(rows), { on }).also { it.beginRequest() }
        val call = """{"ops":[$op],"summary":"A feed of new AI research"}"""
        return tools.execute(
            ToolCall("c", AgentTools.PROPOSE_CHANGES, Json.parseToJsonElement(call).jsonObject),
            "A feed for the latest AI research"
        )
    }

    private fun Experience.lists() = screens.flatMap { it.root.components() }

    private fun Experience.feed(id: String = "ai") = assertNotNull(query("${id}_feed", emptyMap()))

    @Test
    fun `a feed is a topic source on a tab of its own`() = runTest {
        val outcome = propose(op(extra = ""","channels":["Yannic Kilcher"],"uploaded":"week","filters":{"uploadedWithinDays":7}"""))
        val after = assertNotNull(outcome.proposal, outcome.content).preview
        val query = after.feed()
        assertEquals(Sources.TOPIC, query.source)
        assertEquals("new AI paper explained|LLM research paper", query.params["searches"])
        assertEquals("Yannic Kilcher", query.params["channels"])
        assertEquals("week", query.params["uploaded"])
        assertEquals(7, query.filters.uploadedWithinDays)
        assertEquals(false, query.filters.isShort)
        assertEquals("ai_feed", after.navigation.tabs.last().screen)
        val list = after.lists().single { it.data == "ai_feed" }
        assertEquals(listOf("Not interested", "Don't recommend channel"), list.itemActions.map { it.label })
        assertEquals(defaultExperience().contentRules, after.contentRules, "leaving Shorts out of a feed does not hide them everywhere")
    }

    @Test
    fun `the same id changes what a feed finds and nothing else`() = runTest {
        val first = assertNotNull(propose(op()).proposal).preview
        val after = assertNotNull(propose(op().replace("LLM research paper", "robotics paper"), first).proposal).preview
        assertEquals("new AI paper explained|robotics paper", after.feed().params["searches"])
        assertEquals(first.screens, after.screens)
        assertEquals(first.navigation, after.navigation)
        val bySource = assertNotNull(propose(op("ai_feed").replace("LLM research paper", "robotics paper"), first).proposal).preview
        assertEquals(after, bySource, "the data source's name means the same feed")
        assertTrue("feed_exists" in propose(op("research"), first).content)
    }

    @Test
    fun `with all tabs taken the feed goes on Home`() = runTest {
        val screens = (4..12).map { "feed$it" }.fold(defaultExperience()) { e, id ->
            assertNotNull(propose(op(id, title = id), e).proposal).preview
        }
        val full = propose(op(), screens)
        assertNull(full.proposal)
        assertTrue("tabs_full" in full.content, full.content)
        val after = assertNotNull(propose(op(extra = ""","place":"home""""), screens).proposal).preview
        assertEquals(screens.navigation, after.navigation)
        assertTrue(after.lists().any { it.id == "ai_feed_list" })
        assertTrue(after.screens.first { it.id == DefaultIds.HOME }.toString().contains("ai_feed_section"))
    }

    @Test
    fun `a feed that finds next to nothing is not offered`() = runTest {
        val outcome = propose(op(), rows = 2)
        assertNull(outcome.proposal)
        assertTrue("feed_nearly_empty" in outcome.content, outcome.content)
    }

    @Test
    fun `a feed needs something to search, and a preview takes lists as arrays`() = runTest {
        assertTrue("invalid_feed" in propose("""{"op":"add_feed","feed":{"title":"AI"}}""").content)
        val core = TopicCore(20)
        val tools = AgentTools(core, { defaultExperience() }).also { it.beginRequest() }
        val arguments = """{"query":{"source":"topic","params":{"searches":["a","b"]}}}"""
        val outcome = tools.execute(ToolCall("c", AgentTools.PREVIEW_QUERY, Json.parseToJsonElement(arguments).jsonObject), "")
        assertTrue("\"ok\":true" in outcome.content, outcome.content)
        assertEquals("a|b", core.asked.single().params["searches"])
    }
}
