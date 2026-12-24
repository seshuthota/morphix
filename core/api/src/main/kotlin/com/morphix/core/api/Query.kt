package com.morphix.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Stable source names. The catalog is the authority; these constants stop typos in code. */
object Sources {
    const val FEED = "feed"
    const val HISTORY = "history"
    const val COLLECTION = "collection"
    const val COLLECTIONS = "collections"
    const val SUBSCRIPTIONS = "subscriptions"
    const val SEARCH = "search"
    const val CHANNEL_VIDEOS = "channelVideos"
    const val CHANNEL = "channel"
    const val PLAYLIST = "playlist"
    const val RELATED = "related"
    const val TRENDING = "trending"
    const val RECOMMENDED = "recommended"
    const val HIDDEN_VIDEOS = "hiddenVideos"
    const val HIDDEN_CHANNELS = "hiddenChannels"
    const val CHAPTERS = "chapters"
    const val COLLECTION_CHANNELS = "collectionChannels"
    const val WATCHED_CHANNELS = "watchedChannels"
    const val WATCH_DAYS = "watchDays"
    const val TOPIC = "topic"

    val all: List<String> = listOf(
        FEED,
        HISTORY,
        COLLECTION,
        COLLECTIONS,
        SUBSCRIPTIONS,
        SEARCH,
        CHANNEL_VIDEOS,
        CHANNEL,
        PLAYLIST,
        RELATED,
        TRENDING,
        RECOMMENDED,
        HIDDEN_VIDEOS,
        HIDDEN_CHANNELS,
        CHAPTERS,
        COLLECTION_CHANNELS,
        WATCHED_CHANNELS,
        WATCH_DAYS,
        TOPIC,
    )
}

/** The row type a source produces. */
@Serializable
enum class RowType {
    @SerialName("video")
    Video,

    @SerialName("channel")
    Channel,

    @SerialName("playlist")
    Playlist,

    @SerialName("collection")
    Collection,

    /** One day with how long was watched on it. */
    @SerialName("day")
    Day
}

/** The last days up to and including today, as the `period` param of the watch time sources. */
enum class WatchPeriod(val id: String, val days: Int) {
    Today("today", 1),
    Week("week", 7),
    Month("month", 30),
    Year("year", 365);

    companion object {
        const val PARAM = "period"

        /** What the sources that are always about a period use when none is given. */
        val Default = Week

        val ids: List<String> = entries.map { it.id }

        fun of(id: String?): WatchPeriod? = entries.firstOrNull { it.id == id }
    }
}

/** Whether a source is served from Room (live) or YouTube (paged, best effort). */
@Serializable
enum class SourceKind {
    @SerialName("local")
    Local,

    @SerialName("remote")
    Remote
}

/** How much of a video the user has watched. Derived from `watch_history`. */
@Serializable
enum class WatchState {
    @SerialName("unwatched")
    Unwatched,

    @SerialName("inProgress")
    InProgress,

    @SerialName("completed")
    Completed
}

/** Channels described by what the user does, worked out when the query runs, so they stay current. */
@Serializable
enum class ChannelSet {
    /** The channels with the most recent watching. */
    @SerialName("mostWatched")
    MostWatched,

    /** Channels with no watched video, here or in an imported YouTube history. */
    @SerialName("neverWatched")
    NeverWatched,

    @SerialName("subscribed")
    Subscribed
}

/** Param values that stand for something about the user; the core fills them in and keeps them current. */
object LiveParams {
    /** The video finished most recently. A `videoId` of the `related` source. */
    const val LAST_FINISHED_VIDEO = "user.lastFinishedVideo"

    /** The video playing now. A `videoId` of the `chapters` source. */
    const val NOW_PLAYING = "user.nowPlaying"

    const val PREFIX = "user."

    val all: Set<String> = setOf(LAST_FINISHED_VIDEO, NOW_PLAYING)
}

/** A sort field and an optional direction. `null` means "use the catalog default". */
@Serializable
data class SortSpec(val field: String, val descending: Boolean? = null)

/**
 * The video filters shared by every source that returns videos (plan §3.2).
 *
 * All fields are nullable/empty by default, meaning "no constraint". A row whose value is
 * unknown for an active filter **fails** that filter; this is enforced in SQL and in the remote
 * post-filter.
 *
 * [fieldEquals] is the typed per-item field equality available on `collection` rows. It is a map
 * rather than a list so a JSON object is the natural encoding; duplicate keys are impossible.
 */
@Serializable
data class VideoFilters(
    val durationMinSec: Long? = null,
    val durationMaxSec: Long? = null,
    val isShort: Boolean? = null,
    val isLive: Boolean? = null,
    val titleContainsAny: List<String> = emptyList(),
    val titleContainsNone: List<String> = emptyList(),
    /** false drops titles that are mostly in capitals (see `TitleStyle`), true keeps only those. */
    val titleAllCaps: Boolean? = null,
    val channelIn: List<String> = emptyList(),
    val channelNotIn: List<String> = emptyList(),
    /** Only rows whose channel is in this live set. */
    val channelSet: ChannelSet? = null,
    /** Only rows whose channel is in this collection (a folder of channels). Live, like [channelSet]. */
    val channelInCollection: String? = null,
    val uploadedWithinDays: Int? = null,
    val watchState: WatchState? = null,
    /** false keeps what is not watched to the end, started or not; true keeps only what is. */
    val completed: Boolean? = null,
    /** Only rows that belong to this collection. */
    val inCollection: String? = null,
    /** Collection item field equality (`collection` source only). */
    val fieldEquals: Map<String, String> = emptyMap()
) {
    /** True when no constraint is active, used by validators and remote fast paths. */
    val isEmpty: Boolean
        get() = durationMinSec == null &&
            durationMaxSec == null &&
            isShort == null &&
            isLive == null &&
            titleContainsAny.isEmpty() &&
            titleContainsNone.isEmpty() &&
            titleAllCaps == null &&
            channelIn.isEmpty() &&
            channelNotIn.isEmpty() &&
            channelSet == null &&
            channelInCollection == null &&
            uploadedWithinDays == null &&
            watchState == null &&
            completed == null &&
            inCollection == null &&
            fieldEquals.isEmpty()

    /** Names of the active filters, in declaration order. */
    fun activeNames(): List<String> = buildList {
        if (durationMinSec != null) add("durationMinSec")
        if (durationMaxSec != null) add("durationMaxSec")
        if (isShort != null) add("isShort")
        if (isLive != null) add("isLive")
        if (titleContainsAny.isNotEmpty()) add("titleContainsAny")
        if (titleContainsNone.isNotEmpty()) add("titleContainsNone")
        if (titleAllCaps != null) add("titleAllCaps")
        if (channelIn.isNotEmpty()) add("channelIn")
        if (channelNotIn.isNotEmpty()) add("channelNotIn")
        if (channelSet != null) add("channelSet")
        if (channelInCollection != null) add("channelInCollection")
        if (uploadedWithinDays != null) add("uploadedWithinDays")
        if (watchState != null) add("watchState")
        if (completed != null) add("completed")
        if (inCollection != null) add("inCollection")
        if (fieldEquals.isNotEmpty()) add("fieldEquals")
    }
}

/** How long a list stays the same. */
@Serializable
enum class Hold {
    /** Until 04:00, when a late evening is over too. */
    @SerialName("day")
    Day
}

/**
 * A request for rows. [params] carries source-specific required inputs (`collectionId`, `text`,
 * `channel`, `videoId`) and optional ones (`kind`, `type`, `parentId`). [limit] is a page size and
 * is capped by the catalog at 50.
 */
@Serializable
data class Query(
    val source: String,
    val params: Map<String, String> = emptyMap(),
    val filters: VideoFilters = VideoFilters(),
    val sort: SortSpec? = null,
    val limit: Int = 20,
    /** More, less or one in N of something (`recommended` only). */
    val rules: List<FeedRule> = emptyList(),
    /** The first result stays, whatever is refreshed, and there is no next page. */
    val hold: Hold? = null
)
