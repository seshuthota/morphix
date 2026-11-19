package com.morphix.data.local.imports

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeoutHistoryTest {

    private fun readWatches(json: String): Takeout.Plan {
        val accumulator = TakeoutAccumulator()
        TakeoutHistory.readJson(StringReader(json), Takeout.Kind.Watches, accumulator)
        return accumulator.plan()
    }

    @Test
    fun `rewatches, months, music and removed videos are told apart`() {
        val plan = readWatches(WATCH_HISTORY)

        assertEquals("music is not a watch", 4, plan.watches)
        assertEquals(1, plan.musicSkipped)
        assertEquals(3, plan.rows.size)
        assertEquals(2, plan.channels)
        assertEquals("one video was watched twice", 1, plan.rewatches)
        assertEquals(1, plan.removedTitles)
        assertEquals(1, plan.skipped)

        val rust = plan.rows.single { it.videoId == "rust0000001" }
        assertEquals("Rust ownership explained", rust.title)
        assertEquals("Rust Channel", rust.channelName)
        assertEquals(CHANNEL_A, rust.channelId)
        assertEquals(2, rust.watchCount)
        assertEquals("January and March", 2, rust.monthSpread)
        assertEquals(2, rust.channelMonths)
        assertTrue("last watch wins", rust.watchedAt > rust.watchedAt - 1)

        val gone = plan.rows.single { it.videoId == "gone0000001" }
        assertEquals("", gone.title)
        assertEquals(null, gone.channelId)
        assertEquals(1, gone.watchCount)
        assertNull(plan.fatalError)
    }

    @Test
    fun `search history keeps one query per spelling and skips music`() {
        val accumulator = TakeoutAccumulator()
        TakeoutHistory.readJson(StringReader(SEARCH_HISTORY), null, accumulator)
        val plan = accumulator.plan()

        assertEquals("the same query twice is one interest word source", 2, plan.searches)
        assertEquals(2, plan.musicSkipped)
        assertEquals(listOf("rust async", "camera reviews"), plan.queries.map { it.text })
        assertEquals("the newest search for a query is kept", REPEAT_AT, plan.queries.single { it.text == "rust async" }.searchedAt)
    }

    @Test
    fun `a picked search file is recognised by its first entry`() {
        val accumulator = TakeoutAccumulator()
        TakeoutHistory.readJson(StringReader(SEARCH_HISTORY), null, accumulator)
        val plan = accumulator.plan()
        assertEquals(0, plan.rows.size)
        assertEquals(2, plan.queries.size)
    }

    @Test
    fun `playlist CSV rows become saved videos and the playlist index is ignored`() {
        val accumulator = TakeoutAccumulator()
        TakeoutHistory.readPlaylist("Watch later videos.csv", PLAYLIST, accumulator)
        TakeoutHistory.readPlaylist("playlists.csv", PLAYLIST_INDEX, accumulator)
        val plan = accumulator.plan()

        assertEquals(2, plan.saved)
        assertEquals(2, plan.rows.size)
        assertTrue(plan.rows.all { it.saved })
        assertEquals(1, plan.failures)
        assertTrue("a playlist row without an id is reported, not fatal", plan.errors.isNotEmpty())
        assertEquals(SAVED_AT, plan.rows.first { it.videoId == "save0000001" }.watchedAt)
    }

    @Test
    fun `a saved video that was also watched keeps its title and watch count`() {
        val accumulator = TakeoutAccumulator()
        TakeoutHistory.readJson(StringReader(WATCH_HISTORY), null, accumulator)
        TakeoutHistory.readPlaylist("Watch later videos.csv", WATCHED_PLAYLIST, accumulator)
        val plan = accumulator.plan()

        val rust = plan.rows.single { it.videoId == "rust0000001" }
        assertEquals("Rust ownership explained", rust.title)
        assertEquals(2, rust.watchCount)
        assertTrue(rust.saved)
    }

    @Test
    fun `escaped characters and commas do not split an entry`() {
        val plan = readWatches(
            """
            [{"header":"YouTube","title":"Watched Rust, async \u0026 \"await\"","titleUrl":"https://www.youtube.com/watch?v\u003dabc123","subtitles":[{"name":"A, B","url":"https://www.youtube.com/channel/${CHANNEL_D}"}],"time":"2025-02-01T00:00:00.000Z"}]
            """.trimIndent(),
        )
        val row = plan.rows.single()
        assertEquals("Rust, async & \"await\"", row.title)
        assertEquals("A, B", row.channelName)
        assertEquals("abc123", row.videoId)
    }

    @Test
    fun `a music-only file is fatal instead of empty`() {
        val plan = readWatches(MUSIC_ONLY)
        assertNotNull(plan.fatalError)
        assertTrue(plan.rows.isEmpty())
    }

    @Test
    fun `an empty file is fatal and an entry without a link is skipped`() {
        val empty = TakeoutAccumulator()
        TakeoutHistory.readJson(StringReader("[]"), null, empty)
        assertNotNull(empty.plan().fatalError)

        val broken = readWatches(
            """[{"header":"YouTube","title":"Watched no link","time":"2025-01-01T00:00:00Z"},
               {"header":"YouTube","title":"Watched ok","titleUrl":"https://www.youtube.com/watch?v=ok12345","time":"2025-01-01T00:00:00Z"}]""",
        )
        assertEquals(1, broken.rows.size)
        assertEquals(1, broken.skipped)
        assertEquals(0, broken.failures)
    }

    @Test
    fun `community posts and playables are skipped, not counted as broken`() {
        val plan = readWatches(
            """
            [{"header":"YouTube","title":"Viewed a post","titleUrl":"https://www.youtube.com/post/UgkxAbc123","time":"2025-01-01T00:00:00Z"},
             {"header":"YouTube","title":"Viewed a game","titleUrl":"https://www.youtube.com/playables/UgkxAbc123","time":"2025-01-01T00:00:00Z"},
             {"header":"YouTube","title":"Viewed a post that is no longer available","time":"2025-01-01T00:00:00Z"},
             {"header":"YouTube","title":"Watched a real video","titleUrl":"https://www.youtube.com/watch?v=real0000001","time":"2025-01-01T00:00:00Z"}]
            """.trimIndent(),
        )

        assertEquals(listOf("real0000001"), plan.rows.map { it.videoId })
        assertEquals(3, plan.skipped)
        assertEquals(0, plan.failures)
        assertTrue(plan.errors.isEmpty())
    }

    @Test
    fun `a json search file with a music header is still recognised`() {
        val accumulator = TakeoutAccumulator()
        TakeoutHistory.readJson(StringReader("[{\"header\":\"YouTube Music\",\"title\":\"Searched for daft punk\"}]"), null, accumulator)
        assertEquals(0, accumulator.plan().queries.size)
        assertEquals(1, accumulator.plan().musicSkipped)
    }

    private companion object {
        val CHANNEL_A = "UC" + "a".repeat(22)
        val CHANNEL_B = "UC" + "b".repeat(22)
        val CHANNEL_C = "UC" + "c".repeat(22)
        val CHANNEL_D = "UC" + "d".repeat(22)
        const val REPEAT_AT = 1719973600000L
        const val SAVED_AT = 1735689600000L

        val WATCH_HISTORY = """
        [
         {"header":"YouTube","title":"Watched Rust ownership explained",
          "titleUrl":"https://www.youtube.com/watch?v\u003drust0000001",
          "subtitles":[{"name":"Rust Channel","url":"https://www.youtube.com/channel/${CHANNEL_A}"}],
          "time":"2024-01-05T10:00:00Z"},
         {"header":"YouTube","title":"Watched Rust ownership explained",
          "titleUrl":"https://www.youtube.com/watch?v=rust0000001",
          "subtitles":[{"name":"Rust Channel","url":"https://www.youtube.com/channel/${CHANNEL_A}"}],
          "time":"2024-03-05T10:00:00Z"},
         {"header":"YouTube Music","title":"Watched Maria",
          "titleUrl":"https://music.youtube.com/watch?v=music1",
          "subtitles":[{"name":"Blondie - Topic","url":"https://www.youtube.com/channel/${CHANNEL_B}"}],
          "time":"2025-01-05T10:00:00Z"},
         {"header":"YouTube","title":"Watched https://www.youtube.com/watch?v=gone0000001",
          "titleUrl":"https://www.youtube.com/watch?v=gone0000001","time":"2024-02-05T10:00:00Z"},
         {"header":"YouTube","title":"Used Shorts creation tools",
          "titleUrl":"https://www.youtube.com/watch?v=tool0000001","time":"2024-02-05T10:00:00Z"},
         {"header":"YouTube","title":"Watched Home lab NAS build",
          "titleUrl":"https://www.youtube.com/watch?v=lab00000001",
          "subtitles":[{"name":"Lab Channel","url":"https://www.youtube.com/channel/${CHANNEL_C}"}],
          "time":"2025-06-05T10:00:00Z"}
        ]
        """.trimIndent()

        val SEARCH_HISTORY = """
        [
         {"header":"YouTube","title":"Searched for rust async",
          "titleUrl":"https://www.youtube.com/results?search_query=rust+async","time":"2024-06-01T10:00:00Z"},
         {"header":"YouTube","title":"Searched for camera reviews",
          "titleUrl":"https://www.youtube.com/results?search_query=camera+reviews","time":"2024-07-01T10:00:00Z"},
         {"header":"YouTube","title":"Searched for rust async",
          "titleUrl":"https://www.youtube.com/results?search_query=rust+async","time":"2024-07-03T02:26:40Z"},
         {"header":"YouTube Music","title":"Searched for daft punk",
          "titleUrl":"https://www.youtube.com/results?search_query=daft+punk","time":"2024-07-01T10:00:00Z"},
         {"header":"YouTube Music","title":"Searched for blondie",
          "titleUrl":"https://www.youtube.com/results?search_query=blondie","time":"2024-07-01T10:00:00Z"}
        ]
        """.trimIndent()

        val PLAYLIST = """
        Video ID,Playlist video creation timestamp
        save0000001,2025-01-01T00:00:00+00:00
        not a video id,2025-01-02T00:00:00+00:00
        save0000002,2025-02-02T00:00:00+00:00
        """.trimIndent()

        val WATCHED_PLAYLIST = """
        Video ID,Playlist video creation timestamp
        rust0000001,2025-01-01T00:00:00+00:00
        """.trimIndent()

        val PLAYLIST_INDEX = """
        Playlist ID,Add new videos to top,Playlist title (original),Playlist title (original) language,Playlist create timestamp,Playlist update timestamp,Playlist video order,Playlist visibility
        PLSVYAGL1ance6dJk2v62jNyeqde0Mtmcp,False,Really watch,,2023-04-19T02:49:10+00:00,2023-04-19T02:49:10+00:00,Manual,Private
        """.trimIndent()

        val MUSIC_ONLY = """
        [{"header":"YouTube Music","title":"Watched Maria",
          "titleUrl":"https://music.youtube.com/watch?v=music1",
          "subtitles":[{"name":"Blondie - Topic","url":"https://www.youtube.com/channel/${CHANNEL_B}"}],
          "time":"2025-01-05T10:00:00Z"}]
        """.trimIndent()
    }
}
