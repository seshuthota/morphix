package com.morphix.core.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogTest {
    private val catalog = CapabilityCatalog.Default

    @Test
    fun `every planned source is present with a description and row type`() {
        assertEquals(Sources.all.toSet(), catalog.sources.map { it.name }.toSet())
        catalog.sources.forEach { source ->
            assertTrue(source.description.isNotBlank(), "no description for ${source.name}")
            assertTrue(source.rowTypes.isNotEmpty(), "no row type for ${source.name}")
            source.filters.forEach { assertTrue(it.description.isNotBlank(), it.name) }
        }
    }

    @Test
    fun `remote sources cannot be sorted and have the expected params`() {
        val search = catalog.source(Sources.SEARCH)!!
        assertEquals(SourceKind.Remote, search.kind)
        assertEquals(50, search.maxLimit)
        assertEquals(listOf("text"), search.requiredParams)
        assertEquals(listOf("kind", "uploaded", "length", "order"), search.optionalParams)
        assertTrue(search.filters.none { it.name == "uploadedWithinDays" })

        assertEquals(listOf("collectionId"), catalog.source(Sources.COLLECTION)!!.requiredParams)
        assertEquals(listOf("channel"), catalog.source(Sources.CHANNEL_VIDEOS)!!.requiredParams)
        assertEquals(listOf("videoId"), catalog.source(Sources.RELATED)!!.requiredParams)
        assertEquals(listOf("type", "parentId"), catalog.source(Sources.COLLECTIONS)!!.optionalParams)
    }

    @Test
    fun `every action and event has a unique name and a description`() {
        val actions = catalog.actions.map { it.name }
        assertEquals(actions.toSet().size, actions.size)
        assertTrue(actions.containsAll(listOf("navigate", "play", "feed.refresh", "showMessage")))
        catalog.actions.forEach { assertTrue(it.description.isNotBlank(), it.name) }

        val events = catalog.events.map { it.name }
        assertEquals(events.toSet().size, events.size)
        assertTrue(events.containsAll(listOf("playback.started", "playback.completed", "item.fieldChanged")))
        catalog.events.forEach { assertTrue(it.description.isNotBlank(), it.name) }
    }

    @Test
    fun `local sources expose a five hundred row live window and remotes page at fifty`() {
        catalog.sources.forEach { source ->
            when (source.kind) {
                SourceKind.Local -> {
                    assertEquals(500, source.maxLimit, source.name)
                    assertTrue(source.description.contains("no cursor"), source.name)
                }

                SourceKind.Remote -> {
                    val expected = when (source.name) {
                        // The channel header is one row, not a list.
                        Sources.CHANNEL -> 1

                        // Every chapter comes with the video's details, so there are no pages.
                        Sources.CHAPTERS -> 500

                        else -> 50
                    }
                    assertEquals(expected, source.maxLimit, source.name)
                }
            }
        }
    }

    @Test
    fun `collection is the only source with field equality and declared field sorting`() {
        assertEquals(
            listOf(Sources.COLLECTION),
            catalog.sources.filter { it.allowsFilter("fieldEquals") }.map { it.name },
        )
        assertEquals(
            listOf(Sources.COLLECTION),
            catalog.sources.filter { it.allowsFieldSort }.map { it.name },
        )
    }
}
