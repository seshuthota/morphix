package com.morphix.runtime.ui

import com.morphix.core.api.Row
import com.morphix.core.model.SourceError
import com.morphix.runtime.definition.SearchAndChannel as S
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.engine.SourceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAndChannelLayoutTest {
    private val experience = defaultExperience()
    private val search = experience.screen(S.SEARCH)!!
    private val channel = experience.screen(S.CHANNEL)!!

    private fun searchSources(state: SourceState) = listOf(S.SEARCH_CHANNELS, S.SEARCH_VIDEOS, S.SEARCH_EMPTY).associateWith { state }

    private fun grid(body: ScreenBody): List<GridItem> = (body as ScreenBody.Grid).items

    private fun video(id: String) = Row.Video(id, "https://youtu.be/$id", "Video $id")

    @Test
    fun `before any search only the field and the chips show`() {
        val items = grid(ScreenLayout.body(search, searchSources(SourceState(hasLoaded = true, idle = true))))
        assertEquals(listOf("leaf:${S.SEARCH_BAR}", "leaf:${S.SEARCH_KIND}"), items.map { it.key })
    }

    @Test
    fun `a running search keeps the field on screen with a spinner under it`() {
        val loading = grid(ScreenLayout.body(search, searchSources(SourceState())))
        assertEquals("leaf:${S.SEARCH_BAR}", loading.first().key)
        assertEquals(1, loading.count { it is GridItem.Loading })

        val failed = grid(ScreenLayout.body(search, searchSources(SourceState(hasLoaded = true, error = SourceError.Network))))
        assertEquals("leaf:${S.SEARCH_BAR}", failed.first().key)
        assertTrue(failed.any { it is GridItem.Failure })
    }

    @Test
    fun `results show channels then videos, and nothing found shows the hint`() {
        val rows = listOf(Row.Channel("UC1", "u", "Chan"), video("a"), video("b"))
        val items = grid(ScreenLayout.body(search, searchSources(SourceState(rows = rows, hasLoaded = true))))
        val keys = items.map { it.key }
        assertTrue(keys.indexOf("h:${S.SEARCH_CHANNELS_SECTION}") < keys.indexOf("h:${S.SEARCH_VIDEOS_SECTION}"))
        assertEquals(1, items.count { it is GridItem.Channel })
        assertEquals(2, items.count { it is GridItem.Video })
        assertTrue(items.none { it is GridItem.Hint })

        val none = grid(ScreenLayout.body(search, searchSources(SourceState(hasLoaded = true))))
        assertTrue(none.any { it is GridItem.Hint && it.title == "No results" })
    }

    @Test
    fun `the channel page shows its header above the uploads`() {
        val header = Row.Channel("UC1", "u", "Chan", bannerUrl = "b")
        val body = ScreenLayout.body(
            channel,
            mapOf(
                S.CHANNEL_HEADER to SourceState(rows = listOf(header), hasLoaded = true),
                S.CHANNEL_VIDEOS to SourceState(rows = listOf(video("a")), hasLoaded = true)
            )
        )
        val items = grid(body)
        assertEquals(GridItem.ChannelHeaderItem::class, items.first()::class)
        assertEquals(header, (items.first() as GridItem.ChannelHeaderItem).row)
        // The Videos, Shorts and Live chips come between them.
        assertEquals(listOf("a"), items.drop(2).map { (it as GridItem.Video).row.id })
    }
}
