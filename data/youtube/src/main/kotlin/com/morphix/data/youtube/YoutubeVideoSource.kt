package com.morphix.data.youtube

import android.util.Log
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.CommentItem
import com.morphix.core.model.FeedEntry
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaylistContents
import com.morphix.core.model.PlaylistSummary
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.SimplePagedResult
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoSearchOptions
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * NewPipe Extractor implementation of [VideoSource]. Every public entry point runs on
 * Dispatchers.IO and converts extractor failures to [com.morphix.core.model.SourceException].
 *
 * Note: extractor 0.27.1 does not use any poToken-capable client yet (its
 * YoutubeStreamExtractor.setPoTokenProvider is a no-op), so no WebView/BotGuard provider is
 * needed. This is recorded in docs/decisions.md and must be revisited when the extractor gains
 * SABR support.
 */
@Singleton
class YoutubeVideoSource @Inject constructor(private val initializer: NewPipeInitializer) : VideoSource {

    private val service: StreamingService get() = ServiceList.YouTube

    /** Comment reply cursors from the last comments page, keyed by comment id. */
    private val replyCursors = ConcurrentHashMap<String, Page>()

    /** One extraction per video while it is running; related videos reuse it through [VideoSource.related]. */
    private val detailsInFlight = InFlightCoalescer<String, StreamDetails>()

    /**
     * The last few videos' details, so reopening a video just watched skips extraction. Stream
     * URLs stay valid for hours; half an hour keeps well inside that.
     */
    private val recentDetails = object : LinkedHashMap<String, Pair<Long, StreamDetails>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, StreamDetails>>?) = size > DETAILS_CACHE_SIZE
    }

    private val rssUnavailable = java.util.concurrent.atomic.AtomicInteger(0)

    override suspend fun search(query: String, filter: SearchFilter): PagedResult<SearchResultItem> = guarded {
        val contentFilter = when (filter) {
            SearchFilter.All -> "all"
            SearchFilter.Videos -> "videos"
            SearchFilter.Channels -> "channels"
            SearchFilter.Playlists -> "playlists"
        }
        val extractor = service.getSearchExtractor(query, listOf(contentFilter), "")
        extractor.fetchPage()
        searchSlice(extractor, extractor.initialPage)
    }

    /** The extractor has no way to pass these on, so the first page is asked for here; it reads the rest. */
    override suspend fun searchVideos(query: String, options: VideoSearchOptions): PagedResult<SearchResultItem> {
        if (options.isDefault) return search(query, SearchFilter.Videos)
        return guarded {
            val extractor = service.getSearchExtractor(query, listOf("videos"), "")
            searchSlice(extractor, FilteredSearch.firstPage(extractor, query, options))
        }
    }

    private fun searchSlice(
        extractor: org.schabi.newpipe.extractor.search.SearchExtractor,
        page: org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<org.schabi.newpipe.extractor.InfoItem>
    ): PagedResult<SearchResultItem> = Slice(
        items = page.items.mapNotNull { item ->
            when (item) {
                is StreamInfoItem -> item.toVideoItem()?.let(SearchResultItem::Video)

                is org.schabi.newpipe.extractor.channel.ChannelInfoItem ->
                    item.toChannelSummary()?.let(SearchResultItem::Channel)

                is PlaylistInfoItem -> item.toPlaylistSummary()?.let(SearchResultItem::Playlist)

                else -> null
            }
        },
        next = page.nextPage
    ) { next ->
        guarded { searchSlice(extractor, extractor.getPage(next)) }
    }

    override suspend fun suggestions(query: String): List<String> = guarded {
        service.suggestionExtractor.suggestionList(query).orEmpty()
    }

    override suspend fun trending(category: String?): PagedResult<VideoItem> = guarded {
        if (category in CHARTS) {
            chart(category!!)
        } else {
            // "all": one chart failing (YouTube changes them often) must not empty the others.
            // The charts load side by side: one after another took over 30 s on a slow phone.
            val charts = coroutineScope {
                MIXED_CHARTS.map { name ->
                    async {
                        runCatching { chart(name).items }.onFailure {
                            if (it is CancellationException) throw it
                            Log.w(TAG, "Trending chart $name failed: ${it.javaClass.simpleName}: ${it.message}")
                        }
                    }
                }.awaitAll()
            }
            if (charts.all { it.isFailure }) throw charts.first().exceptionOrNull()!!
            SimplePagedResult(interleave(charts.map { it.getOrDefault(emptyList()) }))
        }
    }

    /** A chart is never really empty: the extractor hides a refused request that way, so it is a failure here. */
    private fun chart(category: String): PagedResult<VideoItem> {
        val extractor = when (category) {
            TrendingCategories.MUSIC -> playlist(ChartPlaylists.music(NewPipe.getPreferredContentCountry().countryCode))
            TrendingCategories.MOVIES -> playlist(ChartPlaylists.MOVIES)
            else -> service.kioskList.getExtractorById(KIOSK_IDS.getValue(category), null)
        }
        extractor.fetchPage()
        val first = trendingSlice(extractor, extractor.initialPage)
        if (first.items.isEmpty()) throw SourceException(SourceError.ParsingFailed("The $category chart came back empty"))
        return first
    }

    private fun playlist(id: String): PlaylistExtractor = service.getPlaylistExtractor(YoutubeUrls.playlistUrl(id))

    override suspend fun playlistContents(id: String): PlaylistContents = guarded {
        val extractor = playlist(id)
        extractor.fetchPage()
        // Only the videos matter: a header field YouTube left out must not fail the page.
        fun <T> optional(read: () -> T): T? = runCatching(read).getOrNull()
        val videos = trendingSlice(extractor, extractor.initialPage)
        PlaylistContents(
            info = PlaylistSummary(
                id = id,
                url = YoutubeUrls.playlistUrl(id),
                title = optional { extractor.name }?.takeIf { it.isNotBlank() } ?: "Playlist",
                thumbnailUrl = optional { extractor.thumbnails.bestUrl(720) } ?: videos.items.firstOrNull()?.thumbnailUrl,
                channelName = optional { extractor.uploaderName }?.takeIf { it.isNotBlank() },
                channelUrl = optional { extractor.uploaderUrl }?.takeIf { it.isNotBlank() },
                videoCount = optional { extractor.streamCount }?.takeIf { it >= 0 },
                description = optional { extractor.description?.content?.cleanDescription() }?.takeIf { it.isNotBlank() }
            ),
            videos = videos
        )
    }

    /** Round-robin over the charts, without repeating a video. */
    private fun interleave(lists: List<List<VideoItem>>): List<VideoItem> {
        val seen = HashSet<String>()
        val out = ArrayList<VideoItem>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) {
            lists.forEach { list -> list.getOrNull(i)?.let { if (seen.add(it.id)) out += it } }
        }
        return out
    }

    private fun trendingSlice(
        extractor: ListExtractor<out InfoItem>,
        page: ListExtractor.InfoItemsPage<out InfoItem>
    ): PagedResult<VideoItem> = Slice(
        items = page.items.filterIsInstance<StreamInfoItem>().mapNotNull { it.toVideoItem() },
        next = page.nextPage
    ) { next ->
        guarded { trendingSlice(extractor, extractor.getPage(next)) }
    }

    override suspend fun streamDetails(videoId: String, startPositionMs: Long): StreamDetails {
        val now = System.currentTimeMillis()
        val cached = synchronized(recentDetails) { recentDetails[videoId] }?.takeIf { now - it.first < DETAILS_CACHE_MS }?.second
        val details = cached ?: detailsInFlight.run(videoId) { loadStreamDetails(videoId) }.also {
            synchronized(recentDetails) { recentDetails[videoId] = now to it }
        }
        return details.copy(
            startPositionMs = if (startPositionMs > 0) startPositionMs else details.startPositionMs
        )
    }

    override suspend fun freshStreamDetails(videoId: String): StreamDetails = loadStreamDetails(videoId).also {
        synchronized(recentDetails) { recentDetails[videoId] = System.currentTimeMillis() to it }
    }

    private suspend fun loadStreamDetails(videoId: String): StreamDetails = guarded {
        val extractor = service.getStreamExtractor(YoutubeUrls.watchUrl(videoId))
        val info = StreamInfo.getInfo(extractor)
        info.toStreamDetails()
    }

    override suspend fun channel(url: String): ChannelSummary = guarded {
        val info = ChannelInfo.getInfo(service, url)
        ChannelSummary(
            id = info.id,
            url = info.url,
            name = info.name.orEmpty(),
            avatarUrl = info.avatars.bestUrl(160),
            bannerUrl = info.banners.bestUrl(720),
            subscriberCount = info.subscriberCount.takeIf { it >= 0 },
            description = info.description?.takeIf { it.isNotBlank() },
            isVerified = info.isVerified
        )
    }

    override suspend fun channelVideos(url: String): PagedResult<VideoItem> = channelTab(url, ChannelTab.Videos)

    override suspend fun channelTab(url: String, tab: ChannelTab): PagedResult<VideoItem> = guarded {
        channelTabSlice(url, tab) { (it as? StreamInfoItem)?.toVideoItem() }
    }

    override suspend fun channelPlaylists(url: String): PagedResult<PlaylistSummary> = guarded {
        channelTabSlice(url, ChannelTab.Playlists) { (it as? PlaylistInfoItem)?.toPlaylistSummary() }
    }

    private fun <T> channelTabSlice(url: String, tab: ChannelTab, map: (InfoItem) -> T?): PagedResult<T> {
        val info = ChannelInfo.getInfo(service, url)
        val name = when (tab) {
            ChannelTab.Videos -> ChannelTabs.VIDEOS
            ChannelTab.Shorts -> ChannelTabs.SHORTS
            ChannelTab.Live -> ChannelTabs.LIVESTREAMS
            ChannelTab.Playlists -> ChannelTabs.PLAYLISTS
        }
        // A channel lists only the tabs it has. Videos is asked for anyway, as it always was.
        val listed = info.tabs.any { name in it.contentFilters }
        if (tab != ChannelTab.Videos && !listed) return SimplePagedResult(emptyList())
        val extractor = service.getChannelTabExtractorFromIdAndBaseUrl(info.id, name, info.url)
        extractor.fetchPage()
        return tabPage(extractor, extractor.initialPage, map)
    }

    private fun <T> tabPage(
        tab: org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor,
        page: ListExtractor.InfoItemsPage<InfoItem>,
        map: (InfoItem) -> T?
    ): PagedResult<T> = Slice(items = page.items.mapNotNull(map), next = page.nextPage) { next ->
        guarded { tabPage(tab, tab.getPage(next), map) }
    }

    override suspend fun comments(videoId: String): PagedResult<CommentItem> = guarded {
        commentsSlice(videoId, null)
    }

    private suspend fun commentsSlice(videoId: String, cursor: Page?): PagedResult<CommentItem> {
        val extractor = service.getCommentsExtractor(YoutubeUrls.watchUrl(videoId))
        val page = if (cursor == null) {
            extractor.fetchPage()
            extractor.initialPage
        } else {
            extractor.getPage(cursor)
        }
        page.items.forEach { rememberReplies(it) }
        return Slice(
            items = page.items.map { it.toCommentItem() },
            next = page.nextPage
        ) { next ->
            guarded { commentsSlice(videoId, next) }
        }
    }

    override suspend fun replies(videoId: String, commentId: String): PagedResult<CommentItem> = guarded {
        val cursor = replyCursors[commentId] ?: lookupReplyCursor(videoId, commentId)
            ?: return@guarded Slice(emptyList(), null) { error("no more replies") }
        repliesSlice(videoId, cursor)
    }

    private suspend fun repliesSlice(videoId: String, cursor: Page): PagedResult<CommentItem> {
        val extractor = service.getCommentsExtractor(YoutubeUrls.watchUrl(videoId))
        val page = extractor.getPage(cursor)
        page.items.forEach { rememberReplies(it) }
        return Slice(
            items = page.items.map { it.toCommentItem() },
            next = page.nextPage
        ) { next ->
            guarded { repliesSlice(videoId, next) }
        }
    }

    private suspend fun lookupReplyCursor(videoId: String, commentId: String): Page? {
        val extractor = service.getCommentsExtractor(YoutubeUrls.watchUrl(videoId))
        extractor.fetchPage()
        extractor.initialPage.items.forEach { rememberReplies(it) }
        return replyCursors[commentId]
    }

    private fun rememberReplies(item: CommentsInfoItem) {
        item.replies?.let { page -> replyCursors[item.commentId] = page }
    }

    override suspend fun channelFeed(channelId: String, channelName: String): List<FeedEntry> = guarded {
        // YouTube removed the public RSS endpoint in 2026; it answers 404 for every channel.
        // Three consecutive failures disable it for the rest of the process so a 50-channel
        // feed refresh does not spend 50 pointless requests before using the videos tab.
        if (rssUnavailable.get() >= RSS_FAILURE_THRESHOLD) {
            throw SourceException(SourceError.ContentUnavailable())
        }
        try {
            val extractor = requireNotNull(
                service.getFeedExtractor(YoutubeUrls.channelUrl(channelId))
            ) { "No feed extractor for YouTube" }
            extractor.fetchPage()
            val now = System.currentTimeMillis()
            val entries = extractor.initialPage.items.mapNotNull { item ->
                val video = item.toVideoItem(forcedChannelName = channelName)
                    ?: return@mapNotNull null
                FeedEntry(
                    video = video.copy(channelId = channelId),
                    channelId = channelId,
                    channelName = channelName,
                    fetchedAt = now
                )
            }
            rssUnavailable.set(0)
            entries
        } catch (e: SourceException) {
            if (e.error is SourceError.ContentUnavailable) rssUnavailable.incrementAndGet()
            throw e
        }
    }

    override suspend fun channelVideoDurations(channelId: String): Map<String, Long> = guarded {
        val tab = service.getChannelTabExtractorFromIdAndBaseUrl(
            channelId,
            ChannelTabs.VIDEOS,
            YoutubeUrls.channelUrl(channelId)
        )
        tab.fetchPage()
        tab.initialPage.items.filterIsInstance<StreamInfoItem>().mapNotNull { item ->
            val id = YoutubeUrls.videoId(item.url) ?: return@mapNotNull null
            item.duration.takeIf { it > 0 }?.let { id to it }
        }.toMap()
    }

    override fun parseLink(url: String): ParsedLink? = YoutubeUrls.parse(url)

    private fun CommentsInfoItem.toCommentItem(): CommentItem = CommentItem(
        id = commentId,
        author = uploaderName.orEmpty().ifBlank { "(unknown)" },
        authorUrl = uploaderUrl?.takeIf { it.isNotBlank() },
        avatarUrl = uploaderAvatars.bestUrl(96),
        text = commentText?.content.orEmpty().cleanDescription(),
        likeCount = likeCount.takeIf { it >= 0 },
        publishedText = textualUploadDate?.takeIf { it.isNotBlank() },
        replyCount = replyCount.takeIf { it > 0 } ?: 0,
        isHearted = isHeartedByUploader,
        isPinned = isPinned,
        timestampSeconds = streamPosition.takeIf { it > 0 }
    )

    private suspend fun <T> guarded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        initializer.ensureInitialized()
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.d(TAG, "Extraction failed: ${t.javaClass.simpleName}: ${t.message}")
            throw t.toSourceException()
        }
    }

    private class Slice<T>(override val items: List<T>, private val next: Page?, private val fetch: suspend (Page) -> PagedResult<T>) :
        PagedResult<T> {
        override val hasMore: Boolean get() = next != null

        override suspend fun nextPage(): PagedResult<T> {
            val cursor = next ?: throw NoSuchElementException("No more pages")
            return fetch(cursor)
        }
    }

    private companion object {
        val KIOSK_IDS = mapOf(
            TrendingCategories.GAMING to "trending_gaming",
            TrendingCategories.PODCASTS to "trending_podcasts_episodes",
            TrendingCategories.LIVE to "live"
        )
        val CHARTS = TrendingCategories.all - TrendingCategories.ALL
        val MIXED_CHARTS = listOf(
            TrendingCategories.GAMING,
            TrendingCategories.MUSIC,
            TrendingCategories.MOVIES,
            TrendingCategories.PODCASTS
        )
        const val TAG = "YoutubeVideoSource"
        const val RSS_FAILURE_THRESHOLD = 3
    }
}

private const val DETAILS_CACHE_SIZE = 12
private const val DETAILS_CACHE_MS = 30 * 60_000L
