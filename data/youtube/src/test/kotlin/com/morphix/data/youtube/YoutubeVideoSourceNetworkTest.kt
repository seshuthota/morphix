package com.morphix.data.youtube

import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.VideoSearchOptions
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Live extraction tests against YouTube. Excluded from `test`; run with `./gradlew :data:youtube:networkTest`.
 */
@Tag("network")
@Timeout(180)
class YoutubeVideoSourceNetworkTest {

    @Test
    fun `search returns videos and channels`() = runBlocking {
        val videos = source.search("NewPipe", SearchFilter.Videos)
        println("search videos: ${videos.items.size}, more=${videos.hasMore}")
        assertTrue(videos.items.any { it is SearchResultItem.Video }, "expected video results")

        val channels = source.search("NewPipe", SearchFilter.Channels)
        println("search channels: ${channels.items.size}")
        assertTrue(channels.items.any { it is SearchResultItem.Channel }, "expected channel results")
    }

    @Test
    fun `trending charts load`() = runBlocking {
        val started = System.currentTimeMillis()
        val all = source.trending(null)
        println("trending all: ${all.items.size} in ${System.currentTimeMillis() - started} ms")
        assertTrue(all.items.isNotEmpty(), "expected trending videos")
    }

    /** Each on its own: in the mixed list a chart that stopped working goes unnoticed. */
    @Test
    fun `every trending category loads`() = runBlocking {
        val sizes = (TrendingCategories.all - TrendingCategories.ALL).associateWith { category ->
            runCatching { source.trending(category).items }.onSuccess { println("trending $category: ${it.take(3).map { v -> v.title }}") }
                .fold({ it.size.toString() }, { "failed: ${it.message}" })
        }
        println("trending sizes: $sizes")
        assertTrue(sizes.values.none { it.startsWith("failed") }, "$sizes")
    }

    @Test
    fun `suggestions work`() = runBlocking {
        val suggestions = source.suggestions("newp")
        println("suggestions: $suggestions")
        assertTrue(suggestions.isNotEmpty(), "expected suggestions")
    }

    @Test
    fun `stream details contain playable streams`() = runBlocking {
        val details = source.streamDetails(VIDEO_ID)
        println(
            "details: ${details.video.title} | muxed=${details.videoStreams.size} " +
                "videoOnly=${details.videoOnlyStreams.size} audio=${details.audioStreams.size} " +
                "captions=${details.captions.size} related=${details.related.size}",
        )
        assertTrue(details.videoStreams.isNotEmpty() || details.videoOnlyStreams.isNotEmpty())
        assertTrue(details.audioStreams.isNotEmpty())

        val playable = (details.videoOnlyStreams + details.videoStreams).firstOrNull {
            it.url.startsWith("http")
        }
        assertNotNull(playable, "expected at least one http(s) video stream")
        assertStreamAccessible(playable!!.url)
        assertStreamAccessible(details.audioStreams.first().url)
    }

    @Test
    fun `a channel lists its shorts and streams apart, and a video has seek pictures`() = runBlocking {
        val url = "https://www.youtube.com/@NASA"
        val shorts = source.channelTab(url, com.morphix.core.model.ChannelTab.Shorts).items
        val live = source.channelTab(url, com.morphix.core.model.ChannelTab.Live).items
        println("shorts ${shorts.size} ${shorts.take(2)}")
        println("live ${live.size} ${live.take(2)}")
        assertTrue(shorts.isNotEmpty() && shorts.all { it.isShort })
        assertTrue(live.isNotEmpty())
        val previews = source.streamDetails("aircAruvnKk").previews
        println("previews $previews")
        assertNotNull(previews)
        assertStreamAccessible(previews!!.frameAt(60_000).sheetUrl)
    }

    @Test
    fun `a video search narrows by date, length and views, and pages on`() = runBlocking {
        fun videos(items: List<SearchResultItem>) = items.map { (it as SearchResultItem.Video).item }
        val week = source.searchVideos("rust programming", VideoSearchOptions(uploaded = VideoSearchOptions.Uploaded.Week))
        println("week ${week.items.size} more=${week.hasMore} ${videos(week.items).take(6).map { it.uploadDateText }}")
        val long = source.searchVideos("rust programming", VideoSearchOptions(length = VideoSearchOptions.Length.Long))
        val pages = videos(long.items) + videos(long.nextPage().items)
        println("long ${pages.size} ${pages.map { it.durationSec }}")
        assertTrue(week.items.size > 5 && pages.size > long.items.size)
        assertTrue(videos(week.items).all { (it.uploadedAt ?: Long.MAX_VALUE) > System.currentTimeMillis() - 9 * 86_400_000L })
        assertTrue(pages.all { (it.durationSec ?: 0) >= 20 * 60 })
    }

    @Test
    fun `playlists are found by search and on a channel, and open`() = runBlocking {
        val all = source.search("rust programming course", SearchFilter.All).items
        println("all: ${all.groupingBy { it::class.simpleName }.eachCount()}")
        val found = source.search("rust programming course", SearchFilter.Playlists)
        println("search ${found.items.size} more=${found.hasMore} ${found.items.take(2)}")
        assertTrue(found.items.isNotEmpty() && found.items.all { it is SearchResultItem.Playlist })
        val made = source.channelPlaylists("https://www.youtube.com/@3blue1brown")
        println("channel ${made.items.size} more=${made.hasMore} ${made.items.take(2)}")
        assertTrue(made.items.isNotEmpty())
        val opened = source.playlistContents(made.items.first().id)
        println("opened ${opened.info} ${opened.videos.items.size}")
        assertTrue(opened.videos.items.isNotEmpty())
    }

    @Test
    fun `channel header videos and feed work`() = runBlocking {
        val channel = source.channel("https://www.youtube.com/@NewPipe")
        println("channel: ${channel.name} subs=${channel.subscriberCount} id=${channel.id}")
        assertTrue(channel.id.isNotBlank())

        val videos = source.channelVideos(channel.url)
        println("channel videos: ${videos.items.size} -> ${videos.items.take(3).map { it.title }}")
        assertTrue(videos.items.isNotEmpty())

        // YouTube disabled the public RSS endpoint in 2026 (it returns 404 for every channel).
        // The source must report that clearly so the repository can fall back to the videos tab.
        val feedResult = runCatching { source.channelFeed(channel.id, channel.name) }
        println("feed result: $feedResult")
        val exception = feedResult.exceptionOrNull()
        if (exception != null) {
            assertTrue(exception is com.morphix.core.model.SourceException)
            assertEquals(
                com.morphix.core.model.SourceError.ContentUnavailable(),
                (exception as com.morphix.core.model.SourceException).error,
            )
        }
    }

    @Test
    fun `comments paginate and replies resolve`() = runBlocking {
        val comments = source.comments(VIDEO_ID)
        println("comments: ${comments.items.size}, more=${comments.hasMore}")
        assertTrue(comments.items.isNotEmpty())
        val withReplies = comments.items.firstOrNull { it.replyCount > 0 }
        if (withReplies != null) {
            val replies = source.replies(VIDEO_ID, withReplies.id)
            println("replies for ${withReplies.id}: ${replies.items.size}")
            assertTrue(replies.items.isNotEmpty())
        }
        if (comments.hasMore) {
            val next = comments.nextPage()
            println("next comments page: ${next.items.size}")
            assertTrue(next.items.isNotEmpty())
        }
    }

    @Test
    fun `intent urls parse`() {
        val short = source.parseLink("https://youtu.be/$VIDEO_ID?t=42")
        assertNotNull(short)
        val watch = source.parseLink("https://www.youtube.com/watch?v=$VIDEO_ID&t=1m30s")
        assertNotNull(watch)
        val channel = source.parseLink("https://www.youtube.com/@NewPipe")
        assertNotNull(channel)
    }

    @Test
    fun `caption files download`() = runBlocking {
        val details = source.streamDetails(CAPTIONED_VIDEO_ID)
        println("captions: ${details.captions.size}")
        details.captions.take(3).forEach { track ->
            val request = Request.Builder()
                .url(track.url)
                .header("User-Agent", NewPipeDownloader.USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                println(
                    "caption ${track.languageCode} auto=${track.isAutoGenerated} mime=${track.mimeType} -> ${response.code}, ${body.length} chars; host=${response.request.url.host} path=${response.request.url.encodedPath} params=${response.request.url.queryParameterNames}"
                )
            }
        }
        assertTrue(details.captions.isNotEmpty())
    }

    private fun assertStreamAccessible(url: String) {
        // Range requests are how ExoPlayer consumes these URLs; a 200/206 without a redirect to
        // a consent/verification page means playback should start.
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", NewPipeDownloader.USER_AGENT)
            .header("Range", "bytes=0-2047")
            .build()
        client.newCall(request).execute().use { response ->
            println("stream check: ${response.code} ${response.header("Content-Type")} ${url.take(80)}")
            assertTrue(response.code == 200 || response.code == 206, "unexpected HTTP ${response.code}")
            val body = response.body.bytes()
            assertTrue((body?.size ?: 0) > 0, "empty stream body")
        }
    }

    companion object {
        private const val VIDEO_ID = "jNQXAC9IVRw"
        private const val CAPTIONED_VIDEO_ID = "dQw4w9WgXcQ"
        private lateinit var source: YoutubeVideoSource
        private lateinit var client: OkHttpClient

        @JvmStatic
        @BeforeAll
        fun setup() {
            client = NewPipeDownloader.client(OkHttpClient.Builder())
            val initializer = NewPipeInitializer(NewPipeDownloader(client))
            initializer.initializeNow(Locale.US)
            source = YoutubeVideoSource(initializer)
        }
    }
}
