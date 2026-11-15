package com.morphix.data.youtube

import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CommentItem
import com.morphix.core.model.FeedEntry
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem

/**
 * The only surface the app uses to talk to YouTube. No extractor type appears in this interface.
 *
 * Implementations must perform all work off the main thread and translate failures into
 * [com.morphix.core.model.SourceException].
 */
interface VideoSource {
    suspend fun search(query: String, filter: SearchFilter = SearchFilter.All): PagedResult<SearchResultItem>

    suspend fun suggestions(query: String): List<String>

    suspend fun streamDetails(videoId: String, startPositionMs: Long = 0L): StreamDetails

    /** Full channel header. [url] may be a /channel/, /@handle or /c/ URL. */
    suspend fun channel(url: String): ChannelSummary

    /** Videos tab of a channel, paginated. */
    suspend fun channelVideos(url: String): PagedResult<VideoItem>

    /** Top level comments, paginated. */
    suspend fun comments(videoId: String): PagedResult<CommentItem>

    /** Replies to a single comment, paginated. */
    suspend fun replies(videoId: String, commentId: String): PagedResult<CommentItem>

    /** RSS based channel uploads. Fast and pageless. */
    suspend fun channelFeed(channelId: String, channelName: String): List<FeedEntry>

    /** Pure URL parsing for intents. Returns null for unsupported URLs. */
    fun parseLink(url: String): ParsedLink?
}
