package com.morphix.core.api

import com.morphix.core.model.SponsorSegments
import com.morphix.core.model.VideoSearchOptions
import kotlinx.serialization.Serializable

/** One filter a source accepts, with the one-line description the agent will read. */
@Serializable
data class FilterCapability(val name: String, val description: String)

/** One sort field a source accepts. A null direction means ascending. */
@Serializable
data class SortCapability(val field: String, val defaultDescending: Boolean = false, val description: String = "")

/** A source and everything a caller may ask of it. */
@Serializable
data class SourceCapability(
    val name: String,
    val kind: SourceKind,
    val rowTypes: List<RowType>,
    val requiredParams: List<String> = emptyList(),
    val optionalParams: List<String> = emptyList(),
    val filters: List<FilterCapability> = emptyList(),
    val sorts: List<SortCapability> = emptyList(),
    /** True when the source may sort by a collection item field key supplied at runtime. */
    val allowsFieldSort: Boolean = false,
    /** Local sources are live and can be observed with a larger limit; remote sources page. */
    val paginated: Boolean = true,
    /** Largest legal `Query.limit` for this source. */
    val maxLimit: Int,
    val description: String,
) {
    fun allowsFilter(name: String): Boolean = filters.any { it.name == name }

    fun defaultDescending(field: String): Boolean = sorts.firstOrNull { it.field == field }?.defaultDescending ?: false
}

/** A parameter of an action. `type` is a human/agent-readable JSON-ish type name. */
@Serializable
data class ParamCapability(
    val name: String,
    val type: String,
    val required: Boolean = true,
    val values: List<String> = emptyList(),
    val description: String = "",
    /** The smallest and largest number allowed. */
    val min: Double? = null,
    val max: Double? = null,
)

@Serializable
data class ActionCapability(val name: String, val params: List<ParamCapability> = emptyList(), val description: String)

@Serializable
data class EventCapability(val name: String, val payload: List<ParamCapability> = emptyList(), val description: String)

/**
 * The machine-readable capability set (plan §3, Contract 1). It is a value, not a hard-coded
 * switch: validators, the debug screen and later the agent all read the same catalog.
 */
@Serializable
data class CapabilityCatalog(val sources: List<SourceCapability>, val actions: List<ActionCapability>, val events: List<EventCapability>) {
    fun source(name: String): SourceCapability? = sources.firstOrNull { it.name == name }

    fun action(name: String): ActionCapability? = actions.firstOrNull { it.name == name }

    companion object {
        /** The catalog this install ships. */
        val Default: CapabilityCatalog = defaultCatalog()
    }
}

private val videoFilters = listOf(
    FilterCapability("durationMinSec", "Duration at least this many seconds; unknown durations fail."),
    FilterCapability("durationMaxSec", "Duration at most this many seconds; unknown durations fail."),
    FilterCapability("isShort", "Keep Shorts (true) or drop them (false)."),
    FilterCapability("isLive", "Keep live streams (true) or drop them (false)."),
    FilterCapability("titleContainsAny", "Keep rows whose title contains at least one term."),
    FilterCapability(
        "titleContainsNone",
        "Drop rows whose title has any term as a whole word or its plural (\"crypto\" leaves \"cryptocurrency\": give both)."
    ),
    FilterCapability("titleAllCaps", "false drops titles mostly in CAPITALS, true keeps only those."),
    FilterCapability("channelIn", "Keep rows from these channel ids; unknown channel fails."),
    FilterCapability("channelNotIn", "Drop rows from these channel ids; unknown channel passes."),
    FilterCapability(
        "channelSet",
        "mostWatched, neverWatched or subscribed: channels by what the user does; follows them as they watch.",
    ),
    FilterCapability("channelInCollection", "Keep rows whose channel is in this collection id (a folder of channels)."),
    FilterCapability("uploadedWithinDays", "Keep rows uploaded in the last N days; unknown dates fail."),
    FilterCapability("watchState", "unwatched, inProgress or completed."),
    FilterCapability("completed", "false keeps what is not finished, started or not."),
    FilterCapability("inCollection", "Keep rows that belong to this collection id."),
)

private val fieldFilter = FilterCapability(
    "fieldEquals",
    "Collection item field equality: every key/value pair must match.",
)

private val localVideoSorts = listOf(
    SortCapability("uploadedAt", defaultDescending = true, description = "Upload date."),
    SortCapability("fetchedAt", defaultDescending = true, description = "When the feed row was fetched."),
)

private val historySorts = listOf(
    SortCapability("lastWatchedAt", defaultDescending = true, description = "Most recent watch first."),
    SortCapability("playedMs", defaultDescending = true, description = "Longest watched in params.period first."),
)

private val collectionSorts = listOf(
    SortCapability("position", defaultDescending = false, description = "Manual item order."),
    SortCapability("addedAt", defaultDescending = true, description = "When the item was added."),
)

private val collectionsSorts = listOf(
    SortCapability("position", defaultDescending = false, description = "Manual collection order."),
    SortCapability("name", defaultDescending = false, description = "Alphabetical."),
    SortCapability("progress", defaultDescending = true, description = "Completed share, highest first."),
)

private val subscriptionSorts = listOf(
    SortCapability("name", defaultDescending = false, description = "Alphabetical."),
    SortCapability("subscribedAt", defaultDescending = true, description = "Most recently followed first."),
)

private fun remoteVideoFilters(includeUploadedWithinDays: Boolean) = if (includeUploadedWithinDays) {
    videoFilters
} else {
    videoFilters.filterNot {
        it.name == "uploadedWithinDays"
    }
}

private fun defaultSources(): List<SourceCapability> = listOf(
    SourceCapability(
        name = Sources.FEED,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Video),
        filters = videoFilters,
        sorts = localVideoSorts,
        maxLimit = 500,
        description = "The cached subscription feed, newest first. Live from Room; request up to 500 rows per observation, no cursor.",
    ),
    SourceCapability(
        name = Sources.HISTORY,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Video),
        optionalParams = listOf("q", WatchPeriod.PARAM),
        filters = videoFilters,
        sorts = historySorts,
        maxLimit = 500,
        description = "Watch history with position and completion. Optional params.q searches the " +
            "titles and channel names (case-insensitive, at most 100 characters). Optional " +
            "params.period (today, week, month, year) keeps what was watched in it; each video then " +
            "shows how long. Live from Room; request up to 500 rows per observation, no cursor.",
    ),
    SourceCapability(
        name = Sources.WATCHED_CHANNELS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Channel),
        optionalParams = listOf(WatchPeriod.PARAM),
        filters = videoFilters,
        maxLimit = 500,
        description = "Channels by how long the user watched them, longest first, for ChannelList. " +
            "params.period: today, week (default, the last 7 days), month or year. Filters choose which videos count. Live from Room; no cursor.",
    ),
    SourceCapability(
        name = Sources.WATCH_DAYS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Day),
        optionalParams = listOf(WatchPeriod.PARAM),
        filters = videoFilters,
        maxLimit = 500,
        description = "How long the user watched per day, for DayBars and Stat (measure watchTime or streak). " +
            "params.period: today, week (default, the last 7 days), month or year; it decides the rows, not " +
            "limit. Filters choose which videos count, e.g. inCollection. Live from Room; no cursor.",
    ),
    SourceCapability(
        name = Sources.HIDDEN_VIDEOS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Video),
        maxLimit = 500,
        description = "Videos the user marked Not interested, newest first. Metadata comes from " +
            "the video or feed row when it still exists, else from the saved title. Live from " +
            "Room; no cursor.",
    ),
    SourceCapability(
        name = Sources.HIDDEN_CHANNELS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Channel),
        maxLimit = 500,
        description = "Channels the user asked For you not to recommend, newest first, with the " +
            "saved name. Live from Room; no cursor.",
    ),
    SourceCapability(
        name = Sources.COLLECTION,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Video),
        requiredParams = listOf("collectionId"),
        filters = videoFilters + fieldFilter,
        sorts = collectionSorts,
        allowsFieldSort = true,
        maxLimit = 500,
        description = "Items of one collection, with typed item fields. Live from Room; request up to 500 rows per observation, no cursor.",
    ),
    SourceCapability(
        name = Sources.COLLECTIONS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Collection),
        optionalParams = listOf("type", "parentId"),
        sorts = collectionsSorts,
        maxLimit = 500,
        description = "User collections with item, channel and completed counts. Live from Room; at most 500 rows, no cursor.",
    ),
    SourceCapability(
        name = Sources.COLLECTION_CHANNELS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Channel),
        requiredParams = listOf("collectionId"),
        maxLimit = 500,
        description = "The channels in one collection (a folder), in the order they were added. For their " +
            "videos use feed (followed channels only) with filters.channelInCollection. Live from Room; no cursor.",
    ),
    SourceCapability(
        name = Sources.SUBSCRIPTIONS,
        kind = SourceKind.Local,
        rowTypes = listOf(RowType.Channel),
        sorts = subscriptionSorts,
        maxLimit = 500,
        description = "Channels the user follows. Live from Room; request up to 500 rows per observation, no cursor.",
    ),
    SourceCapability(
        name = Sources.SEARCH,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video, RowType.Channel, RowType.Playlist),
        requiredParams = listOf("text"),
        optionalParams = listOf("kind") + VideoSearchOptions.params.keys,
        filters = remoteVideoFilters(includeUploadedWithinDays = false),
        maxLimit = 50,
        description = "YouTube search. Optional params.kind: all (default), videos, channels or playlists. " +
            "For videos also params.uploaded (today, week, month, year), params.length (short under 4 min, medium, " +
            "long over 20) and params.order (relevance, views). Filters apply to videos. Post-filtered page by page; up to 50 rows per page; no sort.",
    ),
    SourceCapability(
        name = Sources.TOPIC,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video),
        optionalParams = listOf(TopicParams.SEARCHES, TopicParams.CHANNELS, TopicParams.UPLOADED),
        filters = remoteVideoFilters(includeUploadedWithinDays = true),
        maxLimit = 50,
        description = "A feed about one subject, newest first: several searches and channels (followed or not) in one list, " +
            "without repeats or videos hardly anyone watched. params.searches: 1-${TopicParams.MAX_SEARCHES} phrases with | between, " +
            "params.channels: up to ${TopicParams.MAX_CHANNELS} ids or names with | between, at least one of the two. " +
            "params.uploaded (today, week, month (default), year, any): older videos fill in only when there are few; " +
            "filters.uploadedWithinDays is a strict limit. No sort.",
    ),
    SourceCapability(
        name = Sources.CHANNEL_VIDEOS,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video, RowType.Playlist),
        requiredParams = listOf("channel"),
        optionalParams = listOf("tab"),
        filters = remoteVideoFilters(includeUploadedWithinDays = true),
        maxLimit = 50,
        description = "One tab of a channel. Optional params.tab: videos (default), shorts, live (current and " +
            "past streams) or playlists (for PlaylistList; filters do not apply). Post-filtered page by page; up to 50 rows per page; no sort.",
    ),
    SourceCapability(
        name = Sources.CHANNEL,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Channel),
        requiredParams = listOf("channel"),
        maxLimit = 1,
        description = "One channel's page header: name, avatar, banner, subscriber count, description " +
            "and whether the user follows it (subscribedAt, live). params.channel is the channel URL.",
    ),
    SourceCapability(
        name = Sources.PLAYLIST,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video),
        requiredParams = listOf("playlist"),
        filters = remoteVideoFilters(includeUploadedWithinDays = false),
        maxLimit = 50,
        description = "A YouTube playlist's videos in its order. params.playlist is its link or id. " +
            "Up to 50 rows per page; no sort.",
    ),
    SourceCapability(
        name = Sources.RELATED,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video),
        requiredParams = listOf("videoId"),
        filters = remoteVideoFilters(includeUploadedWithinDays = true),
        maxLimit = 50,
        description = "Videos related to one video; videoId \"user.lastFinishedVideo\" follows the last video the " +
            "user finished. Usually one provider page; up to 50 rows; no sort.",
    ),
    SourceCapability(
        name = Sources.TRENDING,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video),
        optionalParams = listOf("category"),
        filters = remoteVideoFilters(includeUploadedWithinDays = true),
        maxLimit = 50,
        description = "YouTube's trending charts. Optional params.category: all (default; gaming, " +
            "music, trailers and podcasts mixed), gaming, music, movies, podcasts or live. " +
            "Post-filtered; up to 50 rows per page; no sort.",
    ),
    SourceCapability(
        name = Sources.RECOMMENDED,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video),
        filters = remoteVideoFilters(includeUploadedWithinDays = true),
        maxLimit = 50,
        description = "The For you feed: related videos of what you watched (weighted by how much " +
            "and how recently), uploads from subscriptions and from channels you watch often, ranked " +
            "and mixed so no topic or channel takes over. Shorts and anything already watched are " +
            "left out. Up to 200 rows, paged 50 at a time; rebuilt when you watch something or " +
            "subscriptions upload.",
    ),
    SourceCapability(
        name = Sources.CHAPTERS,
        kind = SourceKind.Remote,
        rowTypes = listOf(RowType.Video),
        requiredParams = listOf("videoId"),
        maxLimit = 500,
        description = "Chapters of one video, one row each. videoId may be \"user.nowPlaying\". " +
            "Empty when there are fewer than two. Uses cached details; up to 500 rows; no sort.",
    ),
)

private fun defaultActions(): List<ActionCapability> = listOf(
    ActionCapability(
        "navigate",
        listOf(
            ParamCapability("screen", "string", description = "Screen or nav tab id."),
            ParamCapability("params", "map<string,string>", required = false),
        ),
        "Open a screen by id. Dropped when the app is not in the foreground.",
    ),
    ActionCapability(
        "openVideo",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("startMs", "long", required = false, description = "0 is the beginning. Absent resumes."),
            ParamCapability("endMs", "long", required = false),
        ),
        "Open the native video screen. A saved position inside startMs and endMs resumes there. " +
            "Dropped when not in the foreground.",
    ),
    ActionCapability(
        "openChannel",
        listOf(ParamCapability("url", "string")),
        "Open a channel by URL. Dropped when not in the foreground.",
    ),
    ActionCapability(
        "openPlaylist",
        listOf(ParamCapability("playlist", "string", description = "Its link or id.")),
        "Open a YouTube playlist's page. Dropped when not in the foreground.",
    ),
    ActionCapability("back", emptyList(), "Pop the active back stack. Dropped when not in the foreground."),
    ActionCapability("play", listOf(ParamCapability("videoId", "string")), "Start playback."),
    ActionCapability(
        "player.sleep",
        listOf(
            ParamCapability("minutes", "int", description = "1 to 600.", min = 1.0, max = 600.0),
            ParamCapability("mode", "string", required = false, values = listOf("pause", "closeApp")),
        ),
        "Start a sleep timer. mode=pause pauses playback at zero; mode=closeApp stops playback " +
            "and closes the app, like a bedtime timer.",
    ),
    ActionCapability(
        "player.sleepEndOfItem",
        emptyList(),
        "Stop after the current video ends; the queue and autoplay do not start another one.",
    ),
    ActionCapability("player.cancelSleep", emptyList(), "Cancel a running sleep timer."),
    ActionCapability(
        "player.audioOnly",
        listOf(ParamCapability("enabled", "bool"), ParamCapability("scope", "string", required = false, values = listOf("video"))),
        "Play only the audio track, or restore video, keeping the position; scope video ends it with this video.",
    ),
    ActionCapability(
        "player.speed",
        listOf(ParamCapability("speed", "number", description = "1 is normal.", min = 0.25, max = 3.0)),
        "Set the speed of the video playing now; the next one starts at the usual speed.",
    ),
    ActionCapability(
        "player.skipSegments",
        listOf(ParamCapability("category", "string", values = SponsorSegments.DefaultCategories)),
        "Skip one kind of segment in the video playing now, where the SponsorBlock community has marked it and with Skip sponsors on.",
    ),
    ActionCapability(
        "collection.shuffle",
        listOf(ParamCapability("collectionId", "string")),
        "Play a collection in random order, through the queue.",
    ),
    ActionCapability(
        "download.save",
        listOf(ParamCapability("videoId", "string", required = false)),
        "Save a video for offline playback at up to 1080p in a format this device can decode. " +
            "Without videoId, saves the video playing now.",
    ),
    ActionCapability(
        "download.remove",
        listOf(ParamCapability("videoId", "string")),
        "Delete a saved video from this device.",
    ),
    ActionCapability(
        "settings.set",
        listOf(
            ParamCapability(
                "key",
                "string",
                values = listOf("sponsorBlock", "deArrow", "pictureInPicture", "autoplayNext", "pauseHistory", "pauseLearning"),
            ),
            ParamCapability("enabled", "bool"),
        ),
        "Turn one player setting on or off. sponsorBlock and deArrow are the community " +
            "integrations; pauseHistory stops new resume points from being saved.",
    ),
    ActionCapability(
        "playNextInCollection",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability(
                "afterItemId",
                "string",
                required = false,
                description = "Play the item after this one. A part that continues within 2 seconds is not seeked.",
            ),
        ),
        "Play the next whole video, or the item after afterItemId. After the last one nothing plays.",
    ),
    ActionCapability(
        "part.markDone",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("itemId", "string"),
            ParamCapability("done", "bool"),
        ),
        "Tick a part done or not done by hand.",
    ),
    ActionCapability(
        "playRelated",
        listOf(ParamCapability("videoId", "string")),
        "Play the first video YouTube lists as related to this one (rejected with no_next when " +
            "there is none).",
    ),
    ActionCapability(
        "queue.playNext",
        listOf(ParamCapability("videoId", "string")),
        "Put a video at the front of the playback queue. Queued videos play when the current one " +
            "ends, before any autoplay. When nothing is playing the video opens now.",
    ),
    ActionCapability(
        "queue.add",
        listOf(ParamCapability("videoId", "string")),
        "Put a video at the end of the playback queue. When nothing is playing the video opens now.",
    ),
    ActionCapability("queue.remove", listOf(ParamCapability("videoId", "string")), "Take a video out of the playback queue."),
    ActionCapability(
        "queue.move",
        listOf(ParamCapability("videoId", "string"), ParamCapability("index", "int")),
        "Move a queued video to a new place; index 0 plays next. Rejected with not_queued when the " +
            "video is not in the queue.",
    ),
    ActionCapability("queue.clear", emptyList(), "Empty the playback queue."),
    ActionCapability(
        "queue.skip",
        emptyList(),
        "Play the first queued video now (rejected with no_next when the queue is empty).",
    ),
    ActionCapability(
        "subscribe",
        listOf(
            ParamCapability("channelId", "string"),
            ParamCapability("url", "string"),
            ParamCapability("name", "string"),
            ParamCapability("avatarUrl", "string", required = false),
            ParamCapability("subscriberCount", "long", required = false),
        ),
        "Follow a channel.",
    ),
    ActionCapability(
        "unsubscribe",
        listOf(ParamCapability("channelId", "string")),
        "Unfollow a channel.",
    ),
    ActionCapability(
        "collection.create",
        listOf(
            ParamCapability("id", "string", required = false),
            ParamCapability("name", "string"),
            ParamCapability("collectionType", "string", required = false),
            ParamCapability("parentId", "string", required = false),
            ParamCapability("position", "int", required = false),
        ),
        "Create a user collection. Returns Ok; the id is the given one or generated.",
    ),
    ActionCapability(
        "collection.rename",
        listOf(ParamCapability("collectionId", "string"), ParamCapability("name", "string")),
        "Rename a collection.",
    ),
    ActionCapability(
        "collection.delete",
        listOf(ParamCapability("collectionId", "string")),
        "Delete a collection and its fields; videos and history are kept.",
    ),
    ActionCapability(
        "collection.addItem",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("videoId", "string"),
            ParamCapability("position", "int", required = false),
        ),
        "Add a video to a collection, optionally at a position.",
    ),
    ActionCapability(
        "collection.addPart",
        listOf(
            ParamCapability("collectionId", "string", required = false, description = "Absent saves to Moments."),
            ParamCapability("videoId", "string", required = false),
            ParamCapability("startMs", "long", required = false, description = "Absent uses the position playing now."),
            ParamCapability("endMs", "long", required = false, description = "Absent saves a moment."),
            ParamCapability("title", "string", required = false),
        ),
        "Save a part of a video; without videoId or startMs, the moment playing now.",
    ),
    ActionCapability(
        "collection.addParts",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("parts", "array"),
        ),
        "Save many parts in one step. Times come from a chapters read.",
    ),
    ActionCapability(
        "collection.removeItem",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("videoId", "string"),
            ParamCapability("itemId", "string", required = false, description = "Absent removes the whole video."),
        ),
        "Remove a video, or one part of it, from a collection.",
    ),
    ActionCapability(
        "collection.addChannel",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("channelId", "string"),
            ParamCapability("url", "string", required = false),
            ParamCapability("name", "string", required = false),
        ),
        "Put a channel into a collection, as in a folder. A channel the user does not follow needs url and name.",
    ),
    ActionCapability(
        "collection.addChannels",
        listOf(ParamCapability("collectionId", "string"), ParamCapability("channels", "array")),
        "Put many channels into a collection in one step.",
    ),
    ActionCapability(
        "collection.removeChannel",
        listOf(ParamCapability("collectionId", "string"), ParamCapability("channelId", "string")),
        "Take a channel out of a collection; the subscription stays.",
    ),
    ActionCapability(
        "video.like",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("liked", "bool", required = false, description = "false takes the like back."),
        ),
        "Like a video in Morphix; liked videos are the built-in collection \"liked\". YouTube is not told.",
    ),
    ActionCapability(
        "collection.moveItem",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("videoId", "string"),
            ParamCapability("position", "int"),
            ParamCapability("itemId", "string", required = false, description = "Absent moves the whole video."),
        ),
        "Move a collection item to a zero-based position.",
    ),
    ActionCapability(
        "collection.arrange",
        listOf(ParamCapability("collectionId", "string"), ParamCapability("items", "array")),
        "Put a collection's videos in this order and set their fields, in one step.",
    ),
    ActionCapability(
        "item.setField",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("videoId", "string"),
            ParamCapability("key", "string"),
            ParamCapability("value", "string"),
            ParamCapability("itemId", "string", required = false, description = "Absent sets the field on the whole video."),
        ),
        "Set a typed field on a collection item.",
    ),
    ActionCapability(
        "history.markCompleted",
        listOf(ParamCapability("videoId", "string")),
        "Mark a video completed.",
    ),
    ActionCapability(
        "history.remove",
        listOf(ParamCapability("videoId", "string")),
        "Remove one video from history.",
    ),
    ActionCapability(
        "recommendations.notInterested",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("channelId", "string", required = false),
            ParamCapability("title", "string", required = false),
        ),
        "Never show this video in For you again; its channel ranks a little lower.",
    ),
    ActionCapability(
        "recommendations.undoNotInterested",
        listOf(ParamCapability("videoId", "string")),
        "Let a video marked Not interested appear in For you again.",
    ),
    ActionCapability(
        "recommendations.showChannel",
        listOf(ParamCapability("channelId", "string")),
        "Let a hidden channel appear in For you again.",
    ),
    ActionCapability(
        "recommendations.hideChannel",
        listOf(ParamCapability("channelId", "string"), ParamCapability("channelName", "string", required = false)),
        "Keep a channel out of For you. Search, subscriptions and channel pages still show it.",
    ),
    ActionCapability(
        "notify",
        listOf(
            ParamCapability("title", "string"),
            ParamCapability("text", "string", required = false),
            ParamCapability("videoId", "string", required = false),
        ),
        "Show a phone notification, also while the app is closed; a tap opens the video.",
    ),
    ActionCapability("feed.refresh", emptyList(), "Refresh the subscription feed now."),
    ActionCapability(
        "showMessage",
        listOf(ParamCapability("text", "string")),
        "Show a short message in the shell. Dropped when not in the foreground.",
    ),
)

private fun defaultEvents(): List<EventCapability> = listOf(
    EventCapability(
        "playback.started",
        listOf(ParamCapability("videoId", "string"), ParamCapability("title", "string", required = false)),
        "A new video began playing.",
    ),
    EventCapability("playback.paused", listOf(ParamCapability("videoId", "string")), "Playback paused."),
    EventCapability(
        "playback.progress",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("percent", "int", values = listOf("25", "50", "75", "90")),
        ),
        "A progress threshold was crossed.",
    ),
    EventCapability(
        "playback.completed",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("collectionId", "string", required = false, description = "First collection containing the video."),
            ParamCapability("collectionType", "string", required = false),
        ),
        "Playback reached the very end. For \"when I finish or have watched a video\" use video.finished.",
    ),
    EventCapability(
        "video.finished",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("collectionId", "string", required = false, description = "First collection containing the video."),
            ParamCapability("collectionType", "string", required = false),
        ),
        "The user watched a video: 90% or more, then it ended or they left it.",
    ),
    EventCapability(
        "part.finished",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("itemId", "string"),
            ParamCapability("collectionId", "string"),
            ParamCapability("collectionType", "string", required = false),
        ),
        "A part was watched: 90% of that part, then its end was crossed or the video was left. " +
            "inCollection means this collection. playNextInCollection may run only while that video still plays.",
    ),
    EventCapability("video.liked", listOf(ParamCapability("videoId", "string")), "The user liked a video."),
    EventCapability("video.unliked", listOf(ParamCapability("videoId", "string")), "The user took a like back."),
    EventCapability(
        "collection.changed",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability(
                "change",
                "enum",
                values = listOf("created", "renamed", "deleted", "itemAdded", "itemRemoved", "itemMoved", "channelAdded", "channelRemoved"),
            ),
            ParamCapability("videoId", "string", required = false, description = "The video added, removed or moved."),
            ParamCapability("itemId", "string", required = false, description = "The collection item, when one changed."),
        ),
        "A collection or its items changed.",
    ),
    EventCapability(
        "item.fieldChanged",
        listOf(
            ParamCapability("collectionId", "string"),
            ParamCapability("videoId", "string"),
            ParamCapability("key", "string"),
            ParamCapability("value", "string"),
        ),
        "A collection item field was set.",
    ),
    EventCapability(
        "subscription.changed",
        listOf(ParamCapability("channelId", "string"), ParamCapability("subscribed", "bool")),
        "A subscription was added or removed.",
    ),
    EventCapability(
        "channel.uploaded",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("title", "string"),
            ParamCapability("channelId", "string"),
            ParamCapability("channelName", "string"),
        ),
        "A followed channel uploaded a video; checked about every hour, also while the app is closed. " +
            "inCollection means a folder that holds the channel.",
    ),
    EventCapability(
        "video.skipped",
        listOf(
            ParamCapability("videoId", "string"),
            ParamCapability("channelId", "string", required = false),
            ParamCapability("channelName", "string", required = false),
            ParamCapability("count", "int", description = "Videos of this channel skipped in the last 30 days, this one included."),
        ),
        "The user left a video within its first minute (or first quarter, when shorter); countAtLeast reads count.",
    ),
    EventCapability("feed.refreshed", listOf(ParamCapability("itemCount", "int")), "The feed refresh finished."),
    EventCapability(
        "device.screenOff",
        listOf(ParamCapability("videoId", "string")),
        "The phone's screen went off while a video was playing.",
    ),
    EventCapability(
        "device.screenOn",
        listOf(ParamCapability("videoId", "string")),
        "The phone's screen came on while a video was playing.",
    ),
    EventCapability("screen.opened", listOf(ParamCapability("screenId", "string")), "A screen became visible."),
)

private fun defaultCatalog(): CapabilityCatalog = CapabilityCatalog(
    sources = defaultSources(),
    actions = defaultActions(),
    events = defaultEvents(),
)
