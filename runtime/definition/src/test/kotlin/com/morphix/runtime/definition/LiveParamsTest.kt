package com.morphix.runtime.definition

import com.morphix.core.api.ChannelSet
import com.morphix.core.api.LiveParams
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.Sources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveParamsTest {

    private fun spec(json: String) = DefinitionJson.decodeFromString(QuerySpec.serializer(), json)

    @Test
    fun `the last finished video is written plainly or as a ref and reaches the core as it is`() {
        listOf("\"user.lastFinishedVideo\"", "{\"ref\":\"user.lastFinishedVideo\"}").forEach { value ->
            val spec = spec("{\"source\":\"related\",\"params\":{\"videoId\":$value}}")
            assertEquals(emptyMap(), spec.refs())
            val query = spec.resolve { null }!!
            assertEquals(LiveParams.LAST_FINISHED_VIDEO, query.params["videoId"])
            assertEquals(emptyList(), QueryValidator.validate(query))
        }
    }

    @Test
    fun `a live value is refused where nothing fills it in`() {
        val wrong = listOf(
            "{\"source\":\"search\",\"params\":{\"text\":\"user.lastFinishedVideo\"}}",
            "{\"source\":\"related\",\"params\":{\"videoId\":\"user.favouriteVideo\"}}"
        )
        wrong.forEach { json ->
            val errors = QueryValidator.validate(spec(json).resolve { null }!!)
            assertTrue(errors.any { it.code == "invalid_param" }, json)
        }
    }

    @Test
    fun `the video playing now is a live video id on chapters`() {
        val query = spec("{\"source\":\"chapters\",\"params\":{\"videoId\":\"user.nowPlaying\"}}").resolve { null }!!
        assertEquals(LiveParams.NOW_PLAYING, query.params["videoId"])
        assertEquals(emptyList(), QueryValidator.validate(query))
    }

    @Test
    fun `a channel set is allowed on video sources only`() {
        val query = spec("{\"source\":\"recommended\",\"filters\":{\"channelSet\":\"neverWatched\"}}").resolve { null }!!
        assertEquals(ChannelSet.NeverWatched, query.filters.channelSet)
        assertEquals(emptyList(), QueryValidator.validate(query))
        assertTrue(QueryValidator.validate(query.copy(source = Sources.SUBSCRIPTIONS)).isNotEmpty())
    }
}
