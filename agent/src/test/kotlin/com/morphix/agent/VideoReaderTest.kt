package com.morphix.agent

import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test

class VideoReaderTest {
    private fun said(minutes: Int, text: (Int) -> String = { "sentence number $it about nothing much at all here" }) =
        (0 until minutes * 15).map { SpokenVideo.Line(it * 4_000L, text(it)) }

    private val short = SpokenVideo("short", "Ownership", "Rusty", 600, "A talk", lines = said(10))
    private val silent = SpokenVideo("silent", "Rain sounds", description = "Eight hours of rain")

    private class Reader(private val videos: List<SpokenVideo>, private val playing: PlayingVideo?) : VideoReader {
        override fun playing() = playing
        override suspend fun read(videoId: String) = videos.firstOrNull { it.id == videoId }
    }

    private fun tools(playing: PlayingVideo? = PlayingVideo("short", 65_000), vararg more: SpokenVideo) =
        AgentTools(FakeCore(), { defaultExperience() }, videos = Reader(listOf(short, silent) + more, playing))

    private fun call(vararg args: Pair<String, String>) =
        ToolCall("c", AgentTools.READ_VIDEO, JsonObject(args.associate { (key, value) -> key to JsonPrimitive(value) }))

    @Test
    fun `the playing video is read whole, with times and where the user is`() = runTest {
        val content = tools().execute(call()).content
        assertTrue("\"Ownership\" by Rusty" in content && "The user is at 1:05" in content, content)
        assertTrue("[0:00] sentence number 0 " in content && "number 149 " in content, content)
        assertTrue(VideoWords.Shape.Whole == VideoWords.render(short.lines).shape)
    }

    @Test
    fun `the video in the player is named up front, and another one that is read is said to be another`() = runTest {
        val tools = tools(PlayingVideo("short", 65_000, "Ownership"))
        assertTrue("\"Ownership\"" in tools.playingPrompt()!!)
        assertNull(tools(playing = null).playingPrompt())
        assertTrue("not the video in the player, which is \"Ownership\"" in tools.execute(call("videoId" to "silent")).content)
        assertTrue("not the video in the player" !in tools.execute(call()).content)
    }

    @Test
    fun `one part is read by its times`() = runTest {
        val content = tools().execute(call("from" to "2:00", "to" to "3:00")).content
        assertTrue("number 30 " in content && "number 44 " in content, content)
        assertTrue("number 5 " !in content && "number 60 " !in content, content)
        assertTrue("invalid_time" in tools().execute(call("from" to "later")).content)
    }

    @Test
    fun `a video without captions, an unknown one and none playing are said to be so`() = runTest {
        assertTrue("no captions" in tools().execute(call("videoId" to "silent")).content)
        assertTrue("video_unavailable" in tools().execute(call("videoId" to "gone")).content)
        assertTrue("nothing_playing" in tools(playing = null).execute(call()).content)
    }

    @Test
    fun `a long video is thinned over its whole length, and find shows the place in full`() {
        val lines = said(300) {
            if (it ==
                3_000
            ) {
                "now the borrow checker says no"
            } else {
                "sentence number $it about nothing much at all here"
            }
        }
        val thinned = VideoWords.render(lines)
        assertEquals(VideoWords.Shape.Thinned, thinned.shape)
        assertTrue(thinned.text.length in VideoWords.MAX_CHARS / 2..VideoWords.MAX_CHARS * 11 / 10, "${thinned.text.length}")
        assertTrue("[4:5" in thinned.text && "[…]" in thinned.text, "the end is there too")

        val found = VideoWords.render(lines, find = "borrow checker")
        assertEquals(VideoWords.Shape.Found, found.shape)
        assertTrue("now the borrow checker says no" in found.text)
        assertTrue(found.text.length < 5_000, "${found.text.length}")
        assertEquals(VideoWords.Shape.Thinned, VideoWords.render(lines, find = "zebra").shape)
    }

    @Test
    fun `an answer leads to the one video read, and its words do not stay in the conversation`() = runTest {
        val replies = ArrayDeque(listOf(ChatReply(null, listOf(call())), ChatReply("It is about owners (1:02).")))
        val result = Agent({ replies.removeFirst() }, tools()).run("summarise this")
        assertEquals(TimedVideo("short", 600), assertIs<AgentOutcome.Reply>(result.outcome).about)
        assertTrue(result.conversation.none { it is ChatMessage.Tool && "sentence number" in it.content })
    }

    @Test
    fun `with two videos read a time leads nowhere`() = runTest {
        val tools = tools()
        tools.execute(call())
        tools.execute(call("videoId" to "silent"))
        assertNull(tools.videoRead())
        tools.beginRequest()
        assertNull(tools.videoRead())
    }
}
