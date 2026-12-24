package com.morphix.data.youtube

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

/**
 * The only surface the app uses to talk to YouTube. No extractor type appears in this interface.
 *
 * Implementations must perform all work off the main thread and translate failures into
 * [com.morphix.core.model.SourceException].
 */
interface VideoSource {
    suspend fun search(query: String, filter: SearchFilter = SearchFilter.All): PagedResult<SearchResultItem>

    /** Videos only, narrowed or ordered by YouTube. */
    suspend fun searchVideos(query: String, options: VideoSearchOptions): PagedResult<SearchResultItem> =
        search(query, SearchFilter.Videos)

    suspend fun suggestions(query: String): List<String>

    suspend fun streamDetails(videoId: String, startPositionMs: Long = 0L): StreamDetails

    /**
     * [streamDetails] with links YouTube has just handed out, never remembered ones. For when it
     * refuses a link: the same link would be refused again.
     */
    suspend fun freshStreamDetails(videoId: String): StreamDetails = streamDetails(videoId)

    /** Full channel header. [url] may be a /channel/, /@handle or /c/ URL. */
    suspend fun channel(url: String): ChannelSummary

    /** Videos tab of a channel, paginated. */
    suspend fun channelVideos(url: String): PagedResult<VideoItem>

    /** One tab of a channel, paginated. Empty when the channel has no such tab; see [channelPlaylists] for that one. */
    suspend fun channelTab(url: String, tab: ChannelTab): PagedResult<VideoItem> =
        if (tab == ChannelTab.Videos) channelVideos(url) else SimplePagedResult(emptyList())

    /** The playlists a channel made, paginated. Empty when it shows none. */
    suspend fun channelPlaylists(url: String): PagedResult<PlaylistSummary> = SimplePagedResult(emptyList())

    /** A playlist's header and its videos in the playlist's order, paginated. */
    suspend fun playlistContents(id: String): PlaylistContents = throw SourceException(SourceError.ContentUnavailable())

    /** Top level comments, paginated. */
    suspend fun comments(videoId: String): PagedResult<CommentItem>

    /** Replies to a single comment, paginated. */
    suspend fun replies(videoId: String, commentId: String): PagedResult<CommentItem>

    /** RSS based channel uploads. Fast and pageless. */
    suspend fun channelFeed(channelId: String, channelName: String): List<FeedEntry>

    /**
     * Durations (seconds) from the channel's Videos tab, keyed by video id: one request, built from
     * the channel id without loading the channel page. The RSS feed behind [channelFeed] carries no
     * durations, so a feed refresh merges these in. Empty when unknown.
     */
    suspend fun channelVideoDurations(channelId: String): Map<String, Long> = emptyMap()

    /** Videos related to one video, paginated when the provider has more. */
    suspend fun related(videoId: String): PagedResult<VideoItem> =
        SimplePagedResult(streamDetails(videoId).related)

    /**
     * YouTube's trending charts. [category] is one of [TrendingCategories]; `all` (or null)
     * interleaves the gaming, music, trailers and podcast charts into one page, because YouTube
     * retired its single Trending page.
     */
    suspend fun trending(category: String? = null): PagedResult<VideoItem> = SimplePagedResult(emptyList())

    /** Pure URL parsing for intents. Returns null for unsupported URLs. */
    fun parseLink(url: String): ParsedLink?
}

/** Values of the `trending` source's `category` parameter. */
object TrendingCategories {
    const val ALL = "all"
    const val GAMING = "gaming"
    const val MUSIC = "music"
    const val MOVIES = "movies"
    const val PODCASTS = "podcasts"
    const val LIVE = "live"
    val all: Set<String> = setOf(ALL, GAMING, MUSIC, MOVIES, PODCASTS, LIVE)
}
