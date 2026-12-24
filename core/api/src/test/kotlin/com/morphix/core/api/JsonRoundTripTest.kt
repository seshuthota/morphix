package com.morphix.core.api

import com.morphix.core.model.SourceError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class JsonRoundTripTest {

    @Test
    fun `a query with filters and a sort round-trips byte for byte`() {
        val query = Query(
            source = Sources.COLLECTION,
            params = mapOf("collectionId" to "learning"),
            filters = VideoFilters(
                durationMinSec = 300,
                isShort = false,
                titleContainsAny = listOf("kotlin", "compose"),
                watchState = WatchState.InProgress,
                fieldEquals = mapOf("finished" to "false"),
            ),
            sort = SortSpec("position", descending = false),
            limit = 30,
        )
        assertStable(query)

        val json = MorphixJson.encodeToString(query)
        assertTrue(json.contains("\"source\":\"collection\""))
        assertTrue(json.contains("\"watchState\":\"inProgress\""))
    }

    @Test
    fun `a search query keeps its kind parameter`() {
        val query = Query(
            source = Sources.SEARCH,
            params = mapOf("text" to "kotlin coroutines", "kind" to "videos"),
            limit = 25,
        )
        assertStable(query)
    }

    @Test
    fun `each row type uses the type discriminator`() {
        val video = Row.Video(
            id = "v1",
            url = "https://youtube.com/watch?v=v1",
            title = "Title",
            watchState = WatchState.Completed,
            fields = mapOf("finished" to "true"),
        )
        val channel = Row.Channel(id = "c1", url = "https://youtube.com/@c", name = "Channel", subscribedAt = 1L)
        val collection = Row.Collection(
            id = "col1",
            name = "Learning",
            type = "track",
            itemCount = 4,
            completedCount = 1,
        )

        val playlist = Row.Playlist("PL1", "https://youtube.com/playlist?list=PL1", "Course", videoCount = 12)

        listOf<Row>(video, channel, playlist, collection).forEach { row ->
            val json = MorphixJson.encodeToString(row)
            assertEquals(row, MorphixJson.decodeFromString<Row>(json))
            assertEquals(json, MorphixJson.encodeToString(MorphixJson.decodeFromString<Row>(json)))
        }
        val rowSerializer = Row.serializer()
        assertEquals("video", MorphixJson.encodeToJsonElement(rowSerializer, video).jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("channel", MorphixJson.encodeToJsonElement(rowSerializer, channel).jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("collection", MorphixJson.encodeToJsonElement(rowSerializer, collection).jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `every action round-trips through its serial name`() {
        val actions = listOf<Action>(
            Action.Navigate("home", mapOf("tab" to "latest")),
            Action.OpenVideo("v1", 42L),
            Action.OpenChannel("https://youtube.com/@c"),
            Action.OpenPlaylist("PL1"),
            Action.Back,
            Action.Play("v1"),
            Action.PlayNextInCollection("col1"),
            Action.PlayRelated("v1"),
            Action.Subscribe("c1", "https://youtube.com/@c", "Channel", "https://img", 10L),
            Action.Unsubscribe("c1"),
            Action.CollectionCreate(id = "col1", name = "Learning", type = "track"),
            Action.CollectionRename("col1", "Renamed"),
            Action.CollectionDelete("col1"),
            Action.CollectionAddItem("col1", "v1", position = 0),
            Action.CollectionRemoveItem("col1", "v1"),
            Action.CollectionMoveItem("col1", "v1", 2),
            Action.CollectionArrange("col1", listOf(ArrangedItem("v1", mapOf("topic" to "Basics")))),
            Action.ItemSetField("col1", "v1", "finished", "true"),
            Action.HistoryMarkCompleted("v1"),
            Action.HistoryRemove("v1"),
            Action.RecommendationsNotInterested("v1", "UC1", "Title"),
            Action.RecommendationsHideChannel("UC1", "Channel"),
            Action.RecommendationsUndoNotInterested("v1"),
            Action.RecommendationsShowChannel("UC1"),
            Action.QueuePlayNext("v1"),
            Action.PlayerAudioOnly(true, scope = "video"),
            Action.PlayerSpeed(1.5f),
            Action.PlayerSkipSegments("intro"),
            Action.CollectionShuffle("col1"),
            Action.QueueAdd("v1"),
            Action.QueueRemove("v1"),
            Action.QueueClear,
            Action.QueueSkip,
            Action.FeedRefresh,
            Action.ShowMessage("hello"),
        )
        actions.forEach { action ->
            assertStable(action)
            assertTrue(MorphixJson.encodeToString(action).contains("\"type\":"))
        }
    }

    @Test
    fun `every event round-trips`() {
        val events = listOf<AppEvent>(
            AppEvent.PlaybackStarted("v1", "Title", at = 1),
            AppEvent.PlaybackPaused("v1", at = 2),
            AppEvent.PlaybackProgress("v1", 50, at = 3),
            AppEvent.PlaybackCompleted("v1", at = 4),
            AppEvent.CollectionChanged("col1", CollectionChange.ItemAdded, at = 5),
            AppEvent.ItemFieldChanged("col1", "v1", "finished", "true", at = 6),
            AppEvent.SubscriptionChanged("c1", true, at = 7),
            AppEvent.FeedRefreshed(12, at = 8),
            AppEvent.ScreenOpened("home", at = 9),
            AppEvent.ScreenOff("v1", at = 10),
            AppEvent.ScreenOn("v1", at = 11),
            AppEvent.VideoFinished("v1", "c1", at = 12),
            AppEvent.VideoLiked("v1", at = 13),
            AppEvent.VideoUnliked("v1", at = 14),
            AppEvent.CollectionChanged("c1", CollectionChange.ItemAdded, "v1", at = 15),
        )
        events.forEach { event ->
            val json = MorphixJson.encodeToString(event)
            assertEquals(event, MorphixJson.decodeFromString<AppEvent>(json))
        }
    }

    @Test
    fun `query states and results round-trip`() {
        val states = listOf<QueryState>(
            QueryState.Loading,
            QueryState.Data(listOf(Row.Video("v1", "u", "t")), cursor = "abc"),
            QueryState.Failed(SourceError.Network),
            QueryState.Failed(SourceError.ParsingFailed("boom")),
        )
        states.forEach { assertStable(it) }

        assertStable(PageResult.Page(listOf(Row.Channel("c", "u", "n")), cursor = null))
        assertStable(PageResult.Failed(PageFailureCodes.EXPIRED, "gone"))
        assertStable<ActionResult>(ActionResult.Ok())
        assertStable<ActionResult>(ActionResult.Ok(createdId = "col1"))
        assertStable(ActionResult.Rejected(RejectCodes.NOT_FOUND, "missing"))
    }

    @Test
    fun `unknown filter keys fail decoding instead of being ignored`() {
        val json = """{"source":"feed","params":{},"filters":{"nope":true},"limit":20}"""
        val failure = runCatching { MorphixJson.decodeFromString<Query>(json) }
        assertTrue(failure.isFailure)
    }

    @Test
    fun `the decoder accepts a minimal hand-written query`() {
        val json = """{"source":"feed"}"""
        val query = MorphixJson.decodeFromString<Query>(json)
        assertEquals(Sources.FEED, query.source)
        assertEquals(20, query.limit)
        assertTrue(query.filters.isEmpty)
    }

    @Test
    fun `json defaults are explicit in canonical output`() {
        val canonical = MorphixJson.encodeToString(Query(source = Sources.FEED))
        val parsed = Json.parseToJsonElement(canonical).jsonObject
        assertTrue(parsed.containsKey("params"))
        assertTrue(parsed.containsKey("filters"))
        assertTrue(parsed.containsKey("limit"))
    }

    private inline fun <reified T> assertStable(value: T) {
        val first = MorphixJson.encodeToString(value)
        val decoded = MorphixJson.decodeFromString<T>(first)
        val second = MorphixJson.encodeToString(decoded)
        assertEquals(first, second)
        assertEquals(value, decoded)
    }
}
