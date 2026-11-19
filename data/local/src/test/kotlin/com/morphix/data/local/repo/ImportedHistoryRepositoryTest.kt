package com.morphix.data.local.repo

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.data.local.db.MorphixDatabase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportedHistoryRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: MorphixDatabase
    private lateinit var repository: ImportedHistoryRepositoryImpl

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, MorphixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ImportedHistoryRepositoryImpl(database, database.importedHistoryDao(), context)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `a Takeout zip is previewed, applied, forgotten and restored`() = runTest {
        val zip = zipFile(
            "Takeout/YouTube and YouTube Music/history/watch-history.json" to WATCH_HISTORY,
            "Takeout/YouTube and YouTube Music/history/search-history.json" to SEARCH_HISTORY,
            "Takeout/YouTube and YouTube Music/playlists/Watch later videos.csv" to PLAYLIST,
            "Takeout/YouTube and YouTube Music/playlists/playlists.csv" to PLAYLIST_INDEX,
            "Takeout/YouTube and YouTube Music/videos/Some video.mp4" to "not a document",
        )

        val preview = repository.preview(listOf(Uri.fromFile(zip)))
        val summary = preview.summary ?: error(preview.error ?: "no preview")
        assertEquals("music is skipped; its two YouTube watches count twice", 4, summary.watches)
        assertEquals(2, summary.channels)
        assertEquals(4, summary.videos)
        assertEquals(1, summary.rewatches)
        assertEquals(1, summary.saved)
        assertEquals(1, summary.searches)
        assertEquals(1, summary.musicSkipped)
        assertNull("nothing is written by a preview", repository.history())

        val batch = repository.apply(summary.id)
        assertNotNull(batch)
        val history = repository.history()!!
        assertEquals(4, history.watches.size)
        assertEquals(1, history.searches.size)
        assertEquals("rust0000001", history.watches.first { it.title.startsWith("Rust") }.videoId)
        assertEquals(2, history.watches.first { it.videoId == "rust0000001" }.watchCount)
        assertTrue(history.watchedIds.containsAll(listOf("rust0000001", "gone0000001", "save0000001")))
        assertEquals(1, repository.batches.first().size)
        assertEquals(1, repository.batches.first().single().saved)

        val forgotten = repository.forget()
        assertNotNull(forgotten)
        assertNull(repository.history())
        assertTrue(repository.batches.first().isEmpty())

        repository.restore(forgotten!!)
        val restored = repository.history()!!
        assertEquals(4, restored.watches.size)
        assertEquals(1, restored.searches.size)
    }

    @Test
    fun `a picked watch history file imports without a zip`() = runTest {
        val file = File(context.cacheDir, "watch-history.json").apply { writeText(WATCH_HISTORY) }

        val summary = repository.preview(listOf(Uri.fromFile(file))).summary!!
        repository.apply(summary.id)

        val history = repository.history()!!
        assertEquals(3, history.watches.size)
        assertEquals("a videos file is not a history", 0, history.searches.size)
    }

    @Test
    fun `a preview only applies once and a wrong id is refused`() = runTest {
        val file = File(context.cacheDir, "watch-history.json").apply { writeText(WATCH_HISTORY) }
        val first = repository.preview(listOf(Uri.fromFile(file))).summary!!
        val second = repository.preview(listOf(Uri.fromFile(file))).summary!!

        assertNull("the first preview was replaced", repository.apply(first.id))
        assertNotNull(repository.apply(second.id))
        assertNull("a preview is used once", repository.apply(second.id))
    }

    @Test
    fun `a file that is not a takeout document says so`() = runTest {
        val file = File(context.cacheDir, "notes.txt").apply { writeText("hello") }

        val preview = repository.preview(listOf(Uri.fromFile(file)))

        assertNull(preview.summary)
        assertTrue(preview.error.orEmpty().contains("not a watch history"))
    }

    @Test
    fun `a subscriptions csv is pointed at the subscriptions importer`() = runTest {
        val file = File(context.cacheDir, "subscriptions.csv").apply {
            writeText("Channel ID,Channel URL,Channel title\nUC1,https://youtube.com/channel/UC1,A channel\n")
        }

        val preview = repository.preview(listOf(Uri.fromFile(file)))

        assertNull(preview.summary)
        assertTrue(preview.error.orEmpty().contains("Import subscriptions"))
    }

    private fun zipFile(vararg entries: Pair<String, String>): File {
        val file = File(context.cacheDir, "takeout.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private companion object {
        val CHANNEL_A = "UC" + "a".repeat(22)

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
         {"header":"YouTube","title":"Watched https://www.youtube.com/watch?v=gone0000001",
          "titleUrl":"https://www.youtube.com/watch?v=gone0000001","time":"2024-02-05T10:00:00Z"},
         {"header":"YouTube Music","title":"Watched Maria",
          "titleUrl":"https://music.youtube.com/watch?v=music00001",
          "subtitles":[{"name":"Blondie - Topic","url":"https://www.youtube.com/channel/UCbbbbbbbbbbbbbbbbbbbbbb"}],
          "time":"2025-01-05T10:00:00Z"},
         {"header":"YouTube","title":"Watched Home lab NAS build",
          "titleUrl":"https://www.youtube.com/watch?v=lab00000001",
          "subtitles":[{"name":"Lab Channel","url":"https://www.youtube.com/channel/UCcccccccccccccccccccccc"}],
          "time":"2025-06-05T10:00:00Z"}
        ]
        """.trimIndent()

        val SEARCH_HISTORY = """
        [{"header":"YouTube","title":"Searched for rust async",
          "titleUrl":"https://www.youtube.com/results?search_query=rust+async","time":"2024-06-01T10:00:00Z"}]
        """.trimIndent()

        val PLAYLIST = """
        Video ID,Playlist video creation timestamp
        save0000001,2025-01-01T00:00:00+00:00
        """.trimIndent()

        val PLAYLIST_INDEX = """
        Playlist ID,Add new videos to top,Playlist title (original),Playlist title (original) language,Playlist create timestamp,Playlist update timestamp,Playlist video order,Playlist visibility
        PLSVYAGL1ance6dJk2v62jNyeqde0Mtmcp,False,Really watch,,2023-04-19T02:49:10+00:00,2023-04-19T02:49:10+00:00,Manual,Private
        """.trimIndent()
    }
}
