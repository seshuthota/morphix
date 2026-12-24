package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.SearchAndChannel
import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchAndChannelScreenTest {
    private val flow = MutableStateFlow<Experience?>(defaultExperience())

    @Test
    fun `search waits for text, then one query serves channels and videos, and the kind chip rebinds it`() = runTest {
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller = ScreenController(core, flow, SearchAndChannel.SEARCH, scope)

        // Nothing typed: the results are idle, and YouTube is not asked.
        assertTrue(core.observed.none { it.source == Sources.SEARCH })
        val idle = controller.snapshot.value.sources
        assertTrue(idle.getValue(SearchAndChannel.SEARCH_VIDEOS).idle)
        assertTrue(idle.getValue(SearchAndChannel.SEARCH_CHANNELS).idle)

        controller.setParam(SearchAndChannel.QUERY_PARAM, "kotlin")
        val searches = core.observed.filter { it.source == Sources.SEARCH }
        assertEquals(1, searches.size, "the channel and video lists share one handle")
        val unfiltered = mapOf("uploaded" to "any", "length" to "any", "order" to "relevance")
        assertEquals(mapOf("text" to "kotlin", "kind" to "all") + unfiltered, searches.single().params)
        assertEquals(
            mapOf(SearchAndChannel.QUERY_PARAM to "kotlin", SearchAndChannel.KIND_PARAM to "all") + unfiltered,
            controller.snapshot.value.params
        )

        controller.setParam(SearchAndChannel.KIND_PARAM, "videos")
        assertEquals("videos", core.observed.last { it.source == Sources.SEARCH }.params["kind"])

        controller.setParam("length", "long")
        assertEquals("long", core.observed.last { it.source == Sources.SEARCH }.params["length"])

        // Clearing the text goes back to idle.
        controller.setParam(SearchAndChannel.QUERY_PARAM, "")
        assertTrue(controller.snapshot.value.sources.getValue(SearchAndChannel.SEARCH_VIDEOS).idle)
        scope.cancel()
    }

    @Test
    fun `search opened with text binds at once`() = runTest {
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        ScreenController(core, flow, SearchAndChannel.SEARCH, scope, mapOf(SearchAndChannel.QUERY_PARAM to "chess"))
        assertEquals("chess", core.observed.single { it.source == Sources.SEARCH }.params["text"])
        scope.cancel()
    }

    @Test
    fun `the channel page binds header and uploads to its url, and the header button follows and unfollows`() = runTest {
        val core = FakeCore()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val url = "https://www.youtube.com/channel/UC1"
        val controller = ScreenController(core, flow, SearchAndChannel.CHANNEL, scope, mapOf(SearchAndChannel.CHANNEL_PARAM to url))
        assertEquals(
            setOf(Sources.CHANNEL to url, Sources.CHANNEL_VIDEOS to url),
            core.observed.map { it.source to it.params.getValue("channel") }.toSet()
        )

        val channel = Row.Channel("UC1", url, "One", avatarUrl = "a", subscriberCount = 5)
        controller.toggleSubscription(channel)
        assertEquals(Action.Subscribe("UC1", url, "One", "a", 5), core.performed.last())
        controller.toggleSubscription(channel.copy(subscribedAt = 1L))
        assertEquals(Action.Unsubscribe("UC1"), core.performed.last())
        scope.cancel()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ShowLatestTest {
    @Test
    fun `a tap on the tab shows the waiting list and scrolls up, and a second tap scrolls up again`() = runTest {
        val core = FakeCore()
        val results = kotlinx.coroutines.flow.MutableSharedFlow<com.morphix.core.api.QueryState>()
        core.remoteFlows[Sources.RECOMMENDED] = kotlinx.coroutines.flow.flow { results.collect { emit(it) } }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val controller =
            ScreenController(core, MutableStateFlow(defaultExperience()), com.morphix.runtime.definition.DefaultIds.HOME, scope)
        val video = { id: String -> Row.Video(id = id, url = "https://youtube.com/watch?v=$id", title = id) }
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("a"))))
        results.emit(com.morphix.core.api.QueryState.Data(listOf(video("b"), video("a")), held = true))
        val forYou = { controller.snapshot.value.sources.values.first { s -> s.rows.any { (it as? Row.Video)?.id == "a" } } }
        assertTrue(forYou().pending != null)

        controller.showLatest(alwaysScroll = false)
        assertEquals(null, forYou().pending)
        assertEquals("b", (forYou().rows.first() as Row.Video).id)
        assertEquals(1, controller.scrollToTop.value.count)

        controller.showLatest(alwaysScroll = false)
        assertEquals(1, controller.scrollToTop.value.count, "nothing new, switching to the tab keeps the place")
        controller.showLatest(alwaysScroll = true)
        assertEquals(2, controller.scrollToTop.value.count)
        scope.cancel()
    }
}
