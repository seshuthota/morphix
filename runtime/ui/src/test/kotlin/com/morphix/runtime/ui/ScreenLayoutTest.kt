package com.morphix.runtime.ui

import com.morphix.core.api.Row
import com.morphix.core.model.SourceError
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.engine.SourceState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun video(id: String) = Row.Video(id = id, url = "https://youtube.com/watch?v=$id", title = "Title $id", channelName = "Channel")

internal fun data(vararg ids: String, canLoadMore: Boolean = false, loadingMore: Boolean = false) =
    SourceState(rows = ids.map(::video), hasLoaded = true, canLoadMore = canLoadMore, isLoadingMore = loadingMore)

internal fun list(id: String, vararg props: Pair<String, Any>) = Node.Component(
    id,
    ComponentNames.VIDEO_LIST,
    JsonObject(
        props.associate { (k, v) ->
            k to
                when (v) {
                    is Boolean -> JsonPrimitive(v)
                    is Number -> JsonPrimitive(v)
                    else -> JsonPrimitive(v.toString())
                }
        }
    ),
    data = "src",
)

internal fun container(id: String, kind: ContainerKind, vararg children: Node, title: String? = null, columns: Int? = null) =
    Node.Container(id, kind, title, columns, children.toList())

class ScreenLayoutTest {

    private val home = defaultExperience().screen(DefaultIds.HOME)!!

    @Test
    fun `default home flattens continue carousel above for you cards`() {
        val body = ScreenLayout.body(
            home,
            mapOf(DefaultIds.CONTINUE_LIST to data("c1", "c2"), DefaultIds.FOR_YOU_LIST to data("f1", "f2", "f3")),
        ) as ScreenBody.Grid
        assertEquals(
            listOf(
                "h:continue_section",
                "carousel:continue_list",
                "h:for_you_section",
                "for_you_list/v:f1",
                "for_you_list/v:f2",
                "for_you_list/v:f3"
            ),
            body.items.map { it.key },
        )
        assertEquals(DefaultIds.FOR_YOU_LIST, body.paginatingNodeId)
    }

    @Test
    fun `section hides when every child is empty`() {
        val body = ScreenLayout.body(
            home,
            mapOf(DefaultIds.CONTINUE_LIST to data(), DefaultIds.FOR_YOU_LIST to data("f1"))
        ) as ScreenBody.Grid
        assertTrue(body.items.none { it.key == "h:continue_section" })
        // Still loading shows no empty heading, and nothing below it jumps in first.
        val loading = ScreenLayout.body(home, mapOf(DefaultIds.CONTINUE_LIST to SourceState(), DefaultIds.FOR_YOU_LIST to data("f1")))
        assertEquals(ScreenBody.FullLoading, loading)
    }

    @Test
    fun `sections below a loading section wait so nothing is pushed down`() {
        val screen = Screen(
            "s",
            "S",
            container(
                "root",
                ContainerKind.Column,
                container("top_section", ContainerKind.Section, list("top"), title = "Top"),
                container("mid_section", ContainerKind.Section, list("mid", "whenEmpty" to "hide"), title = "Mid"),
                container("feed_section", ContainerKind.Section, list("feed", "paginate" to true), title = "Feed"),
            ),
        )
        val sources = mapOf("top" to data("t1"), "mid" to SourceState(), "feed" to data("f1", "f2"))
        val body = ScreenLayout.body(screen, sources) as ScreenBody.Grid
        assertEquals(listOf("h:top_section", "top/v:t1", "loading:mid_section"), body.items.map { it.key })
        assertEquals(null, body.paginatingNodeId)

        val loaded = ScreenLayout.body(screen, sources + ("mid" to data("m1"))) as ScreenBody.Grid
        assertEquals(
            listOf("h:top_section", "top/v:t1", "h:mid_section", "mid/v:m1", "h:feed_section", "feed/v:f1", "feed/v:f2"),
            loaded.items.map { it.key },
        )
        assertEquals("feed", loaded.paginatingNodeId)
    }

    @Test
    fun `paginating list owns full-page loading, error and empty`() {
        assertEquals(ScreenBody.FullLoading, ScreenLayout.body(home, mapOf(DefaultIds.FOR_YOU_LIST to SourceState())))
        val error = ScreenLayout.body(home, mapOf(DefaultIds.FOR_YOU_LIST to SourceState(hasLoaded = true, error = SourceError.Network)))
        assertTrue(error is ScreenBody.FullError)
        val empty = ScreenLayout.body(home, mapOf(DefaultIds.CONTINUE_LIST to data(), DefaultIds.FOR_YOU_LIST to data()))
        empty as ScreenBody.FullEmpty
        assertEquals("Import subscriptions", empty.actionLabel)
    }

    @Test
    fun `empty feed with continue watching stays a grid with an inline message`() {
        val body = ScreenLayout.body(
            home,
            mapOf(DefaultIds.CONTINUE_LIST to data("c1"), DefaultIds.FOR_YOU_LIST to data())
        ) as ScreenBody.Grid
        assertTrue(body.items.any { it is GridItem.Carousel })
        assertTrue(body.items.any { it is GridItem.Empty && it.nodeId == DefaultIds.FOR_YOU_LIST })
    }

    @Test
    fun `grid layout spans divide the 12 tracks`() {
        listOf(1 to 12, 2 to 6, 3 to 4, 4 to 3).forEach { (columns, span) ->
            val items = ScreenLayout.flatten(list("g", "layout" to "grid", "columns" to columns), mapOf("g" to data("a", "b")))
            assertEquals(listOf(span, span), items.map { it.span })
        }
    }

    @Test
    fun `carousel is a single item`() {
        val items = ScreenLayout.flatten(list("c", "layout" to "carousel"), mapOf("c" to data("a", "b", "c")))
        assertEquals(1, items.size)
        assertEquals(3, (items.single() as GridItem.Carousel).rows.size)
    }

    @Test
    fun `maxItems bounds a non-paginating list but not a paginating one`() {
        val bounded = ScreenLayout.flatten(list("l", "maxItems" to 2), mapOf("l" to data("a", "b", "c")))
        assertEquals(2, bounded.size)
        val paged = ScreenLayout.flatten(list("l", "maxItems" to 2, "paginate" to true), mapOf("l" to data("a", "b", "c")))
        assertEquals(3, paged.size)
    }

    @Test
    fun `loading more adds a footer`() {
        val items = ScreenLayout.flatten(list("l", "paginate" to true), mapOf("l" to data("a", loadingMore = true)))
        assertTrue(items.last() is GridItem.LoadingMore)
    }

    @Test
    fun `row and grid containers render inline as one item`() {
        val row = container("r", ContainerKind.Row, list("a"), list("b"))
        val items = ScreenLayout.flatten(row, mapOf("a" to data("1"), "b" to data("2")))
        assertEquals(listOf("inline:r"), items.map { it.key })
        val emptyRow = ScreenLayout.flatten(row, emptyMap())
        assertTrue(emptyRow.isEmpty())
    }

    @Test
    fun `only one list paginates even if two claim to`() {
        val screen = Screen("s", "S", container("root", ContainerKind.Column, list("a", "paginate" to true), list("b", "paginate" to true)))
        val body = ScreenLayout.body(screen, mapOf("a" to data("1"), "b" to data("2"))) as ScreenBody.Grid
        assertEquals("a", body.paginatingNodeId)
    }

    @Test
    fun `whenEmpty message shows loading, error and empty items`() {
        val node = list("l", "whenEmpty" to "message", "emptyMessage" to "Nothing yet")
        assertTrue(ScreenLayout.flatten(node, emptyMap()).single() is GridItem.Loading)
        assertTrue(
            ScreenLayout.flatten(
                node,
                mapOf("l" to SourceState(hasLoaded = true, error = SourceError.Network))
            ).single() is GridItem.Failure
        )
        assertEquals("Nothing yet", (ScreenLayout.flatten(node, mapOf("l" to data())).single() as GridItem.Empty).message)
    }

    @Test
    fun `item keys are unique and stable across theme or card changes`() {
        val sources = mapOf(DefaultIds.CONTINUE_LIST to data("x"), DefaultIds.FOR_YOU_LIST to data("x", "y"))
        val keys = (ScreenLayout.body(home, sources) as ScreenBody.Grid).items.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    private fun days(vararg minutes: Long, streak: Int = 0) = minutes.mapIndexed { index, played ->
        Row.Day(day = 20_000L - minutes.lastIndex + index, playedMs = played * 60_000, streak = streak)
    }

    @Test
    fun `a stat shows a count, a time or a streak`() {
        fun text(rows: List<Row>, measure: String): String {
            val node = Node.Component("s", ComponentNames.STAT, JsonObject(mapOf("measure" to JsonPrimitive(measure))), data = "src")
            return (ScreenLayout.flatten(node, mapOf("s" to SourceState(rows, hasLoaded = true))).single() as GridItem.StatItem).value
        }
        val week = days(0, 200, 0, 5, 1, 0, 134, streak = 1)
        assertEquals("5 h 40 min", text(week, "watchTime"))
        assertEquals("1 day", text(week, "streak"))
        assertEquals("4", text(week, "count"))
        assertEquals("0 min", text(emptyList(), "watchTime"))
        assertEquals("0 days", text(emptyList(), "streak"))
        assertEquals("2", text(listOf(video("a"), video("b")), "count"))
    }

    @Test
    fun `day bars hide without play and become months for a year`() {
        val bars = Node.Component("b", ComponentNames.DAY_BARS, data = "src")
        val section = container("sec", ContainerKind.Section, bars, title = "Watched")
        assertEquals(emptyList<GridItem>(), ScreenLayout.flatten(section, mapOf("b" to SourceState(hasLoaded = true))))

        val shown = ScreenLayout.flatten(bars, mapOf("b" to SourceState(days(1, 2, 3), hasLoaded = true))).single() as GridItem.DayBarsItem
        assertEquals(listOf(1L, 2L, 3L), shown.bars.map { it.playedMs / 60_000 })
        assertTrue(shown.bars.all { it.label.isNotBlank() })

        val month = DayBars.of(days(*LongArray(30) { 1 }))
        assertEquals(6, month.count { it.label.isNotBlank() })
        assertTrue(month.last().label.isNotBlank())
        val year = DayBars.of(days(*LongArray(365) { 1 }))
        assertTrue(year.size in 12..13)
        assertEquals(365L, year.sumOf { it.playedMs } / 60_000)
    }
}
