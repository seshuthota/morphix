package com.morphix.runtime.ui

import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.engine.SourceState
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class DateGroupsTest {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 11, 18) // a Wednesday
    private val noon = DateGroups.startOfDay(today, zone) + 12 * HOUR
    private lateinit var locale: Locale

    @Before
    fun english() {
        locale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun restore() {
        Locale.setDefault(locale)
        ScreenLayout.clock = System::currentTimeMillis
    }

    private fun at(daysAgo: Long, hour: Long = 9) = DateGroups.startOfDay(today.minusDays(daysAgo), zone) + hour * HOUR

    @Test
    fun `labels follow YouTube's history`() {
        assertEquals("Today", DateGroups.label(at(0, 1), noon, zone))
        assertEquals("Yesterday", DateGroups.label(at(1, 23), noon, zone))
        assertEquals("Monday", DateGroups.label(at(2), noon, zone))
        assertEquals("Thursday", DateGroups.label(at(6), noon, zone))
        assertEquals("Nov 11", DateGroups.label(at(7), noon, zone))
        assertEquals("Dec 31, 2025", DateGroups.label(DateGroups.startOfDay(LocalDate.of(2025, 12, 31), zone), noon, zone))
    }

    @Test
    fun `a grouped list puts one heading before each day`() {
        ScreenLayout.clock = { noon }
        val rows = listOf(
            video("a").copy(watchedAt = at(0)),
            video("b").copy(watchedAt = at(0, 2)),
            video("c").copy(watchedAt = at(1)),
            video("d").copy(watchedAt = at(9)),
        )
        val screen = Screen("s", "S", container("root", ContainerKind.Column, list("history", "groupByDate" to true)))
        val body = ScreenLayout.body(screen, mapOf("history" to SourceState(rows = rows, hasLoaded = true))) as ScreenBody.Grid
        assertEquals(
            listOf("d:history/Today", "history/v:a", "history/v:b", "d:history/Yesterday", "history/v:c", "d:history/Nov 9", "history/v:d"),
            body.items.map { it.key },
        )
    }

    @Test
    fun `no headings when the list does not ask or rows carry no watch time`() {
        ScreenLayout.clock = { noon }
        val dated = listOf(video("a").copy(watchedAt = at(0)))
        val plain = Screen("s", "S", container("root", ContainerKind.Column, list("history")))
        val body = ScreenLayout.body(plain, mapOf("history" to SourceState(rows = dated, hasLoaded = true))) as ScreenBody.Grid
        assertEquals(listOf("history/v:a"), body.items.map { it.key })

        val grouped = Screen("s", "S", container("root", ContainerKind.Column, list("feed", "groupByDate" to true)))
        val feed = ScreenLayout.body(grouped, mapOf("feed" to data("x", "y"))) as ScreenBody.Grid
        assertEquals(listOf("feed/v:x", "feed/v:y"), feed.items.map { it.key })
    }

    @Test
    fun `a list grouped by a field numbers its topics, and a later lesson joins its topic`() {
        val rows = listOf(
            video("a").copy(fields = mapOf("topic" to "GPUs", "why" to "Everything builds on it."), watchState = WatchState.Completed),
            video("b").copy(fields = mapOf("topic" to "KV cache")),
            video("c"),
            video("d").copy(fields = mapOf("topic" to "GPUs")),
        )
        val node = list("path", "groupByField" to "topic", "numberGroups" to true)
        val screen = Screen("s", "S", container("root", ContainerKind.Column, node))
        val body = ScreenLayout.body(screen, mapOf("path" to SourceState(rows = rows, hasLoaded = true))) as ScreenBody.Grid
        assertEquals(
            listOf("g:path/1. GPUs", "path/v:a", "path/v:d", "g:path/2. KV cache", "path/v:b", "g:path/Other", "path/v:c"),
            body.items.map { it.key },
        )
        assertEquals(GridItem.GroupHeader("path", "1. GPUs", "Everything builds on it.", done = 1, total = 2), body.items.first())
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
