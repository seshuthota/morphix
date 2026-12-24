package com.morphix.core.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QueryValidatorTest {
    @Test
    fun `a valid feed query passes`() {
        val errors = QueryValidator.validate(
            Query(source = Sources.FEED, limit = 50, sort = SortSpec("uploadedAt"))
        )
        assertTrue(errors.isEmpty(), errors.toString())
    }

    @Test
    fun `missing and unknown sources are reported`() {
        val missing = QueryValidator.validate(Query(source = " "))
        assertEquals(QueryErrorCodes.MISSING_SOURCE, missing.single().code)

        val unknown = QueryValidator.validate(Query(source = "nope"))
        assertEquals(QueryErrorCodes.UNKNOWN_SOURCE, unknown.single().code)
    }

    @Test
    fun `a required parameter is required`() {
        val errors = QueryValidator.validate(Query(source = Sources.SEARCH))
        assertEquals(QueryErrorCodes.MISSING_PARAM, errors.single().code)
        assertEquals("params.text", errors.single().field)
    }

    @Test
    fun `unknown parameters are errors`() {
        val errors = QueryValidator.validate(
            Query(source = Sources.FEED, params = mapOf("sort" to "newest"))
        )
        assertEquals(QueryErrorCodes.UNKNOWN_PARAM, errors.single().code)
    }

    @Test
    fun `limits are per source`() {
        // Remote sources page in 50-row chunks.
        val remoteTooBig = QueryValidator.validate(
            Query(source = Sources.SEARCH, params = mapOf("text" to "x"), limit = 51)
        )
        assertEquals(QueryErrorCodes.INVALID_LIMIT, remoteTooBig.single().code)
        assertTrue(
            QueryValidator.validate(
                Query(source = Sources.SEARCH, params = mapOf("text" to "x"), limit = 50)
            ).isEmpty()
        )

        // Local sources are live and expose a 500-row window.
        assertTrue(QueryValidator.validate(Query(source = Sources.FEED, limit = 500)).isEmpty())
        val localTooBig = QueryValidator.validate(Query(source = Sources.FEED, limit = 501))
        assertEquals(QueryErrorCodes.INVALID_LIMIT, localTooBig.single().code)

        val zero = QueryValidator.validate(Query(source = Sources.FEED, limit = 0))
        assertEquals(QueryErrorCodes.INVALID_LIMIT, zero.single().code)
    }

    @Test
    fun `sorting a remote source is a validation error`() {
        val errors = QueryValidator.validate(
            Query(
                source = Sources.SEARCH,
                params = mapOf("text" to "kotlin"),
                sort = SortSpec("uploadedAt")
            )
        )
        assertEquals(QueryErrorCodes.SORT_REMOTE, errors.single().code)
    }

    @Test
    fun `an unknown local sort is an error`() {
        val errors = QueryValidator.validate(
            Query(source = Sources.HISTORY, sort = SortSpec("durationMinSec"))
        )
        assertEquals(QueryErrorCodes.UNKNOWN_SORT, errors.single().code)
    }

    @Test
    fun `a declared collection field sort is allowed`() {
        val errors = QueryValidator.validate(
            Query(
                source = Sources.COLLECTION,
                params = mapOf("collectionId" to "c1"),
                sort = SortSpec("finished")
            )
        )
        assertTrue(errors.isEmpty(), errors.toString())
    }

    @Test
    fun `a filter the source forbids is filter_not_allowed`() {
        val errors = QueryValidator.validate(
            Query(
                source = Sources.SEARCH,
                params = mapOf("text" to "kotlin"),
                filters = VideoFilters(uploadedWithinDays = 7)
            )
        )
        assertEquals(QueryErrorCodes.FILTER_NOT_ALLOWED, errors.single().code)
        assertEquals("filters.uploadedWithinDays", errors.single().field)
    }

    @Test
    fun `a video filter on a non-video source is unknown`() {
        val errors = QueryValidator.validate(
            Query(source = Sources.SUBSCRIPTIONS, filters = VideoFilters(watchState = WatchState.InProgress))
        )
        assertEquals(QueryErrorCodes.UNKNOWN_FILTER, errors.single().code)
    }

    @Test
    fun `field equality is only allowed on the collection source`() {
        val errors = QueryValidator.validate(
            Query(source = Sources.FEED, filters = VideoFilters(fieldEquals = mapOf("finished" to "true")))
        )
        assertEquals(QueryErrorCodes.FILTER_NOT_ALLOWED, errors.single().code)
    }

    @Test
    fun `trending takes a known category only`() {
        assertEquals(
            emptyList(),
            QueryValidator.validate(Query(source = Sources.TRENDING, params = mapOf("category" to "music")))
        )
        assertEquals(emptyList(), QueryValidator.validate(Query(source = Sources.TRENDING)))
        val errors = QueryValidator.validate(
            Query(source = Sources.TRENDING, params = mapOf("category" to "news"))
        )
        assertEquals(QueryErrorCodes.INVALID_PARAM, errors.single().code)
    }

    @Test
    fun `a channel's videos take a known tab only`() {
        fun codes(tab: String) = QueryValidator
            .validate(Query(source = Sources.CHANNEL_VIDEOS, params = mapOf("channel" to "@a", "tab" to tab)))
            .map { it.code }
        assertEquals(emptyList(), codes("shorts") + codes("live") + codes("playlists") + codes("videos") + codes(""))
        assertEquals(listOf(QueryErrorCodes.INVALID_PARAM), codes("community"))
    }

    @Test
    fun `invalid search kinds are rejected`() {
        val errors = QueryValidator.validate(
            Query(source = Sources.SEARCH, params = mapOf("text" to "x", "kind" to "shorts"))
        )
        assertEquals(QueryErrorCodes.INVALID_PARAM, errors.single().code)
    }

    @Test
    fun `invalid filter values are rejected`() {
        val negative = QueryValidator.validate(
            Query(source = Sources.FEED, filters = VideoFilters(durationMinSec = -1))
        )
        assertEquals(QueryErrorCodes.INVALID_FILTER, negative.single().code)

        val inverted = QueryValidator.validate(
            Query(
                source = Sources.FEED,
                filters = VideoFilters(durationMinSec = 600, durationMaxSec = 60)
            )
        )
        assertEquals(QueryErrorCodes.INVALID_FILTER, inverted.single().code)

        val days = QueryValidator.validate(
            Query(source = Sources.FEED, filters = VideoFilters(uploadedWithinDays = 0))
        )
        assertEquals(QueryErrorCodes.INVALID_FILTER, days.single().code)
    }

    @Test
    fun `validation is catalog driven`() {
        val feed = CapabilityCatalog.Default.sources.single { it.name == Sources.FEED }
        val trimmed = CapabilityCatalog.Default.copy(
            sources = CapabilityCatalog.Default.sources.map {
                if (it.name == Sources.FEED) {
                    feed.copy(filters = feed.filters.filterNot { f -> f.name == "isShort" })
                } else {
                    it
                }
            }
        )

        val errors = QueryValidator.validate(
            Query(source = Sources.FEED, filters = VideoFilters(isShort = false)),
            trimmed
        )
        assertEquals(QueryErrorCodes.FILTER_NOT_ALLOWED, errors.single().code)
    }

    @Test
    fun `every error carries a hint`() {
        val errors = QueryValidator.validate(
            Query(
                source = Sources.SEARCH,
                limit = 100,
                params = mapOf("text" to "x", "kind" to "nope", "bogus" to "1"),
                sort = SortSpec("uploadedAt"),
                filters = VideoFilters(uploadedWithinDays = 3, durationMinSec = 10, durationMaxSec = 5)
            )
        )
        assertTrue(errors.size >= 6)
        errors.forEach {
            assertTrue(it.hint.isNotBlank(), it.toString())
            assertTrue(it.message.isNotBlank(), it.toString())
        }
    }

    @Test
    fun `watch time sources take a known period and video filters`() {
        fun codes(query: Query) = QueryValidator.validate(query).map { it.code }
        val filters = VideoFilters(inCollection = "workouts")
        assertEquals(emptyList(), codes(Query(Sources.WATCH_DAYS, mapOf("period" to "month"), filters)))
        assertEquals(emptyList(), codes(Query(Sources.WATCHED_CHANNELS, filters = filters)))
        assertEquals(listOf(QueryErrorCodes.INVALID_PARAM), codes(Query(Sources.WATCH_DAYS, mapOf("period" to "decade"))))
        val byTime = Query(Sources.HISTORY, sort = SortSpec("playedMs"))
        assertEquals(listOf(QueryErrorCodes.UNKNOWN_SORT), codes(byTime))
        assertEquals(emptyList(), codes(byTime.copy(params = mapOf("period" to "week"))))
    }

    @Test
    fun `history accepts a search string with a length cap`() {
        assertTrue(
            QueryValidator.validate(Query(source = Sources.HISTORY, params = mapOf("q" to "kotlin"))).isEmpty()
        )

        val tooLong = QueryValidator.validate(
            Query(source = Sources.HISTORY, params = mapOf("q" to "x".repeat(101)))
        )
        assertEquals(QueryErrorCodes.INVALID_PARAM, tooLong.single().code)

        val elsewhere = QueryValidator.validate(
            Query(source = Sources.COLLECTIONS, params = mapOf("q" to "kotlin"))
        )
        assertEquals(QueryErrorCodes.UNKNOWN_PARAM, elsewhere.single().code)
    }
}
