package com.morphix.core.kernel

import com.morphix.core.api.ChannelSet
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Part
import com.morphix.core.api.Query
import com.morphix.core.api.QueryError
import com.morphix.core.api.QueryState
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.Row
import com.morphix.core.api.RuleReport
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import com.morphix.core.api.toVideoItem
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.PagedResult
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaylistSummary
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.TitleStyle
import com.morphix.core.model.TitleWords
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoSearchOptions
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.RecommendationFeedback
import com.morphix.data.local.RecommendationFeedbackRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.WatchSnapshot
import com.morphix.data.youtube.VideoSource
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.encodeToString

/**
 * Remote half of Contract 1. YouTube sources cannot sort or filter on the server, so this runner
 * post-filters page by page, fetches at most three provider pages per call, and keeps the stateful
 * [PagedResult] behind an opaque cursor in a 32-entry LRU.
 */
internal class RemoteQueryRunner(
    private val videoSource: VideoSource,
    private val historyRepository: HistoryRepository,
    private val collectionRepository: CollectionRepository,
    private val forYou: ForYouFeed? = null,
    private val feedRepository: FeedRepository? = null,
    private val feedbackRepository: RecommendationFeedbackRepository? = null,
    private val subscriptions: SubscriptionRepository? = null,
    /** A new, changed or forgotten Takeout import rebuilds the feed. */
    private val importedHistory: ImportedHistoryRepository? = null,
    private val live: LiveValues? = null,
    /** Details already loaded for the video playing now, so chapters do not ask YouTube again. */
    private val playingDetails: () -> StreamDetails? = { null },
    /** A download's stored details, used when this video is not the one playing. */
    private val offlineDetails: (String) -> StreamDetails? = { null },
    capacity: Int = CURSOR_CAPACITY
) {
    private val cursors = CursorCache(capacity)
    private val lists = VideoLists(videoSource) { subscriptions?.subscriptions?.first().orEmpty() }
    private val seen = object : LinkedHashMap<String, VideoItem>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VideoItem>?): Boolean = size > SEEN_CAPACITY
    }

    /**
     * Metadata of a video that a remote query returned recently. Remote rows are not stored, so
     * this is the only place their title and thumbnail live until the video is watched.
     */
    fun seenVideo(videoId: String): VideoItem? = synchronized(seen) { seen[videoId] }

    /** Rows of a list that was kept from an earlier run, which no query of this run has shown. */
    fun remember(rows: List<Row>) = synchronized(seen) {
        rows.filterIsInstance<Row.Video>().forEach { seen.getOrPut(it.id) { it.toVideoItem() } }
    }

    /** Videos known from elsewhere, such as an upload found by the feed. */
    fun rememberVideos(videos: List<VideoItem>) = synchronized(seen) { videos.forEach { seen[it.id] = it } }

    fun first(query: Query): Flow<QueryState> {
        if (query.source == Sources.RECOMMENDED) return recommendedFlow(query)
        if (query.source == Sources.CHANNEL) return channelFlow(query)
        return flow {
            emit(QueryState.Loading)
            emit(firstPage(query))
        }
    }

    /**
     * "For you" follows what was watched and what subscriptions uploaded: it re-runs when the seed
     * videos or the subscription feed change, a little after the change so it does not compete
     * with the video that just started.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun recommendedFlow(query: Query): Flow<QueryState> {
        var first = true
        var lastFeedback: RecommendationFeedback? = null
        val feedIds = feedRepository?.feed?.map { items -> items.take(FEED_SIGNATURE_ITEMS).map { it.id } }
            ?: flowOf(emptyList())
        val feedback = feedbackRepository?.feedback ?: flowOf(RecommendationFeedback())
        val imports = importedHistory?.batches
            ?.map { batches -> batches.joinToString("|") { it.id + ":" + it.importedAt } }
            ?: flowOf("")
        return combine(
            historyRepository.history.map(::seedSignature).distinctUntilChanged(),
            feedIds.distinctUntilChanged(),
            feedback.distinctUntilChanged(),
            imports.distinctUntilChanged()
        ) { seeds, feed, fb, imports -> RecommendedInputs(seeds, feed, fb, imports) }
            .distinctUntilChanged()
            .transformLatest { input ->
                val fb = input.feedback
                // Feedback ("Not interested") applies at once; a new watch waits a moment so the
                // rebuild does not compete with the video that just started.
                val feedbackOnly = lastFeedback != null && lastFeedback != fb
                lastFeedback = fb
                if (first) {
                    first = false
                    // Every observation after the app's first is someone asking for new videos.
                    fresh = observations.getAndIncrement() > 0
                    FeedLog.d("observe: start, fresh=$fresh")
                    // The last list fills an empty screen at once; the new one is offered when it
                    // is ready. A screen already showing a list (pull-to-refresh) keeps it.
                    val last = lastFeed(query)
                    val saved = if (last.isEmpty()) null else pageOf(query, last) as? QueryState.Data
                    if (saved != null && saved.rows.isNotEmpty()) {
                        emit(saved.copy(saved = true))
                        FeedLog.d("observe: saved list ${last.size}, building")
                        emit(firstPage(query).held())
                        FeedLog.d("observe: new list emitted (held)")
                        return@transformLatest
                    }
                    emit(QueryState.Loading)
                    emit(firstPage(query))
                    FeedLog.d("observe: first list shown (no saved list)")
                    return@transformLatest
                }
                // "Not interested" applies at once. A new watch or upload is offered, not swapped
                // in, so the list does not change under the user.
                if (feedbackOnly) {
                    emit(firstPage(query))
                } else {
                    delay(RECOMMENDED_SETTLE_MS)
                    emit(firstPage(query).held())
                }
            }
    }

    /**
     * One channel's header. The page is fetched once; whether the user follows it stays live, so
     * Subscribe and Unsubscribe show at once wherever the header is.
     */
    private fun channelFlow(query: Query): Flow<QueryState> = flow {
        validationProblem(query)?.let { problem ->
            emit(QueryState.Failed(SourceError.Unknown(problem)))
            return@flow
        }
        emit(QueryState.Loading)
        val channel = try {
            videoSource.channel(query.params["channel"].orEmpty())
        } catch (error: Exception) {
            emit(QueryState.Failed(error.toSourceError()))
            return@flow
        }
        val followedAt = subscriptions?.subscriptions
            ?.map { list -> list.firstOrNull { it.channelId == channel.id }?.subscribedAt }
            ?: flowOf(null)
        emitAll(
            followedAt.distinctUntilChanged().map { at ->
                QueryState.Data(listOf(channel.toChannelRow().copy(subscribedAt = at, bannerUrl = channel.bannerUrl)))
            }
        )
    }

    private fun ChannelSummary.toChannelRow(): Row.Channel = Row.Channel(
        id = id,
        url = url,
        name = name,
        avatarUrl = avatarUrl,
        subscriberCount = subscriberCount,
        description = description,
        subscribedAt = null
    )

    /** Everything "For you" is built from; a change to any of it rebuilds the list. */
    private data class RecommendedInputs(
        val seeds: List<String>,
        val feed: List<String>,
        val feedback: RecommendationFeedback,
        val imports: String,
    )

    private fun seedSignature(history: List<com.morphix.core.model.HistoryEntry>): List<String> = if (forYou == null) {
        history.take(RECOMMENDED_SEEDS).map { it.videoId }
    } else {
        // Sorted: progress while a video plays reorders weights but should not trigger a rebuild.
        ForYouRanker.seeds(history, System.currentTimeMillis()).map { it.videoId }.sorted()
    }

    /** How many times "For you" has been observed: the first is the app starting. */
    private val observations = java.util.concurrent.atomic.AtomicInteger()

    /** Whether the current "For you" observation was asked for; see [ForYouFeed.build]. */
    @Volatile private var fresh = false

    private fun QueryState.held(): QueryState = if (this is QueryState.Data) copy(held = true) else this

    private suspend fun lastFeed(query: Query): List<VideoItem> {
        val feed = forYou ?: return emptyList()
        val history = historyRepository.history.first()
        val feedback = feedbackRepository?.feedback?.first() ?: RecommendationFeedback()
        return feed.lastFeed(history, feedback, listKey(query), fallback = query.rules.isEmpty())
    }

    /** The first page of a list already in hand, paged like any remote result. */
    private suspend fun pageOf(query: Query, items: List<VideoItem>): QueryState = try {
        fill(CursorState(queryKey(query), SingleRemotePager(items.map { RemoteItem.Video(it) })), query, includeCurrent = true)
    } catch (error: Exception) {
        QueryState.Failed(error.toSourceError())
    }

    suspend fun firstPage(query: Query): QueryState {
        val problem = validationProblem(query)
        if (problem != null) return QueryState.Failed(SourceError.Unknown(problem))
        val pager = try {
            pagerFor(query)
        } catch (error: Exception) {
            return QueryState.Failed(error.toSourceError())
        }
        val state = CursorState(queryKey(query), pager)
        return try {
            fill(state, query, includeCurrent = true).copy(rules = (pager as? SingleRemotePager)?.rules.orEmpty())
        } catch (error: Exception) {
            QueryState.Failed(error.toSourceError())
        }
    }

    suspend fun loadMore(query: Query, cursor: String): PageResult {
        validationProblem(query)?.let { problem ->
            return PageResult.Failed(PageFailureCodes.INVALID_QUERY, problem)
        }
        val state = cursors.get(cursor)
            ?: return PageResult.Failed(
                PageFailureCodes.EXPIRED,
                "This cursor is no longer cached"
            )
        if (state.queryKey != queryKey(query)) {
            return PageResult.Failed(
                PageFailureCodes.EXPIRED,
                "This cursor belongs to another query"
            )
        }
        val data = fill(state, query, includeCurrent = false)
        return PageResult.Page(data.rows, data.cursor)
    }

    private suspend fun fill(state: CursorState, query: Query, includeCurrent: Boolean): QueryState.Data {
        val output = state.pending.toMutableList()
        state.pending.clear()
        var providerPages = 0

        if (includeCurrent) {
            output += process(state.pager.current(), query)
            providerPages++
        }

        while (output.size < query.limit && providerPages < MAX_PROVIDER_PAGES && state.pager.hasMore) {
            val next = state.pager.advance() ?: break
            output += process(next, query)
            providerPages++
        }

        val rows = output.take(query.limit)
        state.pending.addAll(output.drop(query.limit))
        val cursor = if (state.pending.isNotEmpty() || state.pager.hasMore) {
            cursors.put(state)
        } else {
            null
        }
        return QueryState.Data(rows, cursor)
    }

    private suspend fun pagerFor(query: Query): RemotePager = when (query.source) {
        Sources.SEARCH -> {
            val filter = when (query.params["kind"]) {
                "videos" -> SearchFilter.Videos
                "channels" -> SearchFilter.Channels
                "playlists" -> SearchFilter.Playlists
                else -> SearchFilter.All
            }
            val text = query.params["text"].orEmpty()
            val options = VideoSearchOptions.of(query.params)
            // Only videos have a length or a date, so with one of these "all" means videos.
            val videosOnly = !options.isDefault && (filter == SearchFilter.All || filter == SearchFilter.Videos)
            val found = if (videosOnly) videoSource.searchVideos(text, options) else videoSource.search(text, filter)
            PagedRemotePager(found) { item ->
                when (item) {
                    is SearchResultItem.Video -> RemoteItem.Video(item.item)
                    is SearchResultItem.Channel -> RemoteItem.Channel(item.item)
                    is SearchResultItem.Playlist -> RemoteItem.Playlist(item.item)
                }
            }
        }

        Sources.CHANNEL_VIDEOS -> {
            val channel = query.params["channel"].orEmpty()
            val tab = ChannelTab.of(query.params["tab"]) ?: ChannelTab.Videos
            if (tab == ChannelTab.Playlists) {
                PagedRemotePager(videoSource.channelPlaylists(channel)) { RemoteItem.Playlist(it) }
            } else {
                PagedRemotePager(videoSource.channelTab(channel, tab)) { RemoteItem.Video(it) }
            }
        }

        Sources.PLAYLIST -> {
            val given = query.params["playlist"].orEmpty().trim()
            val id = (videoSource.parseLink(given) as? ParsedLink.Playlist)?.id ?: given
            PagedRemotePager(videoSource.playlistContents(id).videos) { RemoteItem.Video(it) }
        }

        Sources.RELATED -> {
            val videoId = query.params["videoId"].orEmpty()
            val related = videoSource.streamDetails(videoId).related
            SingleRemotePager(related.map { RemoteItem.Video(it) })
        }

        Sources.TRENDING -> PagedRemotePager(videoSource.trending(query.params["category"])) { RemoteItem.Video(it) }

        Sources.TOPIC -> {
            val feedback = feedbackRepository?.feedback?.first() ?: RecommendationFeedback()
            val found = lists.topic(query.params, query.filters.uploadedWithinDays, System.currentTimeMillis(), TOPIC_AGE_MS)
                ?: throw SourceException(SourceError.Network)
            SingleRemotePager(
                found.filter { it.id !in feedback.notInterested && it.channelId !in feedback.hiddenChannels }.map { RemoteItem.Video(it) }
            )
        }

        Sources.RECOMMENDED -> recommended(query).let { list ->
            SingleRemotePager(list.videos.map { RemoteItem.Video(it.item, it.reason) }, list.rules)
        }

        Sources.CHAPTERS -> chaptersPager(query)

        else -> error("Source '${query.source}' is not remote")
    }

    /**
     * One row per chapter. Fewer than two chapters is an empty list. The video playing now, and a
     * saved download, are used before asking YouTube.
     */
    private suspend fun chaptersPager(query: Query): RemotePager {
        val videoId = query.params["videoId"].orEmpty()
        if (videoId.isBlank()) return SingleRemotePager(emptyList())
        val details = chapterDetails(videoId) ?: return SingleRemotePager(emptyList())
        val chapters = details.chapters
        if (chapters.size < 2) return SingleRemotePager(emptyList())
        val videoEnd = details.video.durationSec?.let { it * 1_000L }
        val rows = chapters.mapIndexed { index, chapter ->
            // The last chapter ends with the video. Without a length (a live stream) it has no end.
            val end = chapters.getOrNull(index + 1)?.startMs ?: videoEnd?.takeIf { it > chapter.startMs }
            val length = end?.let { (it - chapter.startMs).coerceAtLeast(0) / 1000 }
            RemoteItem.Video(
                item = details.video.copy(title = chapter.title, durationSec = length),
                itemId = "$videoId@${chapter.startMs}",
                part = Part(startMs = chapter.startMs, endMs = end, videoTitle = details.video.title),
            )
        }
        return SingleRemotePager(rows)
    }

    private suspend fun chapterDetails(videoId: String): StreamDetails? {
        playingDetails()?.takeIf { it.video.id == videoId }?.let { return it }
        offlineDetails(videoId)?.takeIf { it.chapters.size >= 2 }?.let { return it }
        return runCatching { videoSource.streamDetails(videoId) }.getOrNull()
    }

    /**
     * The "For you" pool. With a [ForYouFeed] it is the ranked mix of related videos, subscription
     * uploads and frequently watched channels (see [ForYouRanker]); without one (tests that do not
     * wire it) it falls back to the related videos of the last few watched. It is rebuilt on every
     * call: a new observation (pull-to-refresh) or a changed input. That is cheap because the
     * feed caches its network inputs (related lists on the device, channels and trending for an
     * hour); rebuilds for unchanged inputs are already filtered out by [recommendedFlow].
     */
    private suspend fun recommended(query: Query): RankedList {
        val history = historyRepository.history.first()
        val feedback = feedbackRepository?.feedback?.first() ?: RecommendationFeedback()
        return forYou?.buildList(history, feedback, fresh, forYouList(query)) ?: run {
            val watched = history.map { it.videoId }.toSet()
            val seen = mutableSetOf<String>()
            history.take(RECOMMENDED_SEEDS).map { it.videoId }
                .flatMap { videoId ->
                    runCatching { videoSource.related(videoId).items }.getOrDefault(emptyList())
                }
                .filter { it.id !in watched && seen.add(it.id) }
                .map { RankedVideo(it, null) }
                .let { RankedList(it) }
        }
    }

    /** Which For you list a query is. Shorts are never in For you, so hiding them changes nothing. */
    private fun listKey(query: Query): String {
        val filters = if (query.filters.isShort == false) query.filters.copy(isShort = null) else query.filters
        val named = if (filters.isEmpty) ForYouList.MAIN else MorphixJson.encodeToString(filters)
        return if (query.rules.isEmpty()) named else named + MorphixJson.encodeToString(query.rules)
    }

    /** The filters choose among every candidate, before the mix, not among what the mix left. */
    private fun forYouList(query: Query): ForYouList {
        val key = listKey(query)
        if (key == ForYouList.MAIN) return ForYouList()
        return ForYouList(
            key,
            rules = query.rules,
            mostWatched = query.filters.channelSet == ChannelSet.MostWatched ||
                query.rules.any { it.match.channelSet == ChannelSet.MostWatched },
        ) { items -> rows(items.map { RemoteItem.Video(it) }, query).mapNotNull { (it as? Row.Video)?.id }.toSet() }
    }

    private suspend fun process(items: List<RemoteItem>, query: Query): List<Row> {
        synchronized(seen) { items.filterIsInstance<RemoteItem.Video>().forEach { seen[it.item.id] = it.item } }
        return rows(items, query)
    }

    /** The items as rows, without those the filters drop. */
    private suspend fun rows(items: List<RemoteItem>, query: Query): List<Row> {
        if (items.isEmpty()) return emptyList()
        val videos = items.filterIsInstance<RemoteItem.Video>().map { it.item }
        val accepts = live?.channels(query.filters)?.first()
        val snapshots = historyRepository.watchStates(videos.map { it.id })
        val contained = query.filters.inCollection?.let { collectionId ->
            collectionRepository.containedVideoIds(collectionId, videos.map { it.id })
        }.orEmpty()

        return items.mapNotNull { item ->
            when (item) {
                is RemoteItem.Channel -> item.item.toChannelRow()

                is RemoteItem.Playlist -> item.item.toPlaylistRow()

                is RemoteItem.Video -> {
                    val snapshot = if (item.part == null) snapshots[item.item.id] else null
                    val row = item.item.toRow(snapshot, item.reason).copy(itemId = item.itemId, part = item.part)
                    row.takeIf {
                        it.passes(query.filters, contained) && accepts?.invoke(it.channelId, it.channelName) != false
                    }
                }
            }
        }
    }

    private fun PlaylistSummary.toPlaylistRow() = Row.Playlist(
        id = id,
        url = url,
        title = title,
        thumbnailUrl = thumbnailUrl,
        channelName = channelName,
        channelUrl = channelUrl,
        videoCount = videoCount,
    )

    private fun VideoItem.toRow(snapshot: WatchSnapshot?, reason: String? = null): Row.Video = Row.Video(
        id = id,
        url = url,
        title = title,
        channelId = channelId,
        channelName = channelName,
        channelUrl = channelUrl,
        channelAvatarUrl = channelAvatarUrl,
        thumbnailUrl = thumbnailUrl,
        durationSec = durationSec,
        uploadedAt = uploadedAt,
        viewCount = viewCount,
        isShort = isShort,
        isLive = isLive,
        reason = reason
    ).watched(snapshot)

    /** Unknown values fail an active filter; this mirrors the local SQL exactly. */
    private fun Row.Video.passes(filters: VideoFilters, contained: Set<String>): Boolean {
        filters.durationMinSec?.let { minimum ->
            val duration = durationSec
            if (duration == null || duration < minimum) return false
        }
        filters.durationMaxSec?.let { maximum ->
            val duration = durationSec
            if (duration == null || duration > maximum) return false
        }
        filters.isShort?.let { if (isShort != it) return false }
        filters.isLive?.let { if (isLive != it) return false }
        if (filters.titleContainsAny.isNotEmpty() &&
            filters.titleContainsAny.none { title.contains(it, ignoreCase = true) }
        ) {
            return false
        }
        if (TitleWords.mentionsAny(title, filters.titleContainsNone)) return false
        if (filters.titleAllCaps != null && TitleStyle.isAllCaps(title) != filters.titleAllCaps) return false
        val channel = channelId
        if (filters.channelIn.isNotEmpty() && (channel == null || channel !in filters.channelIn)) {
            return false
        }
        // An unknown channel is not a blocked one.
        if (channel != null && channel in filters.channelNotIn) return false
        filters.uploadedWithinDays?.let { days ->
            val cutoff = System.currentTimeMillis() - days.toLong() * DAY_MS
            val uploaded = uploadedAt
            if (uploaded == null || uploaded < cutoff) return false
        }
        filters.watchState?.let { if (watchState != it) return false }
        filters.completed?.let { if ((watchState == WatchState.Completed) != it) return false }
        filters.inCollection?.let { if (id !in contained) return false }
        if (filters.fieldEquals.isNotEmpty()) return false
        return true
    }

    private fun validationProblem(query: Query): String? {
        val errors: List<QueryError> = QueryValidator.validate(query)
        return errors.firstOrNull()?.let { "${it.code} on ${it.field}: ${it.message}" }
    }

    private fun queryKey(query: Query): String = MorphixJson.encodeToString(query)

    /**
     * Wraps one stateful [PagedResult]. [current] is idempotent; [advance] is the only method that
     * touches the network, and it is called only when another provider page is needed.
     */
    private class PagedRemotePager<T>(private var page: PagedResult<T>, private val map: (T) -> RemoteItem?) : RemotePager {
        private var cached: List<RemoteItem>? = null

        override val hasMore: Boolean get() = page.hasMore

        override fun current(): List<RemoteItem> = cached ?: page.items.mapNotNull(map).also { cached = it }

        override suspend fun advance(): List<RemoteItem>? {
            if (!page.hasMore) return null
            page = page.nextPage()
            cached = page.items.mapNotNull(map)
            return cached
        }
    }

    private class SingleRemotePager(private val items: List<RemoteItem>, val rules: List<RuleReport> = emptyList()) : RemotePager {
        override val hasMore: Boolean get() = false

        override fun current(): List<RemoteItem> = items

        override suspend fun advance(): List<RemoteItem>? = null
    }

    private interface RemotePager {
        val hasMore: Boolean

        fun current(): List<RemoteItem>

        suspend fun advance(): List<RemoteItem>?
    }

    private sealed interface RemoteItem {
        data class Video(
            val item: VideoItem,
            val reason: String? = null,
            val itemId: String = "",
            val part: Part? = null,
        ) : RemoteItem

        data class Channel(val item: ChannelSummary) : RemoteItem

        data class Playlist(val item: PlaylistSummary) : RemoteItem
    }

    private class CursorState(val queryKey: String, val pager: RemotePager, val pending: MutableList<Row> = mutableListOf())

    private class CursorCache(private val capacity: Int) {
        private val entries = object : LinkedHashMap<String, CursorState>(capacity, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CursorState>?): Boolean = size > capacity
        }

        @Synchronized
        fun put(state: CursorState): String {
            val token = UUID.randomUUID().toString()
            entries[token] = state
            return token
        }

        @Synchronized
        fun get(token: String): CursorState? = entries[token]
    }

    private fun Exception.toSourceError(): SourceError = (this as? com.morphix.core.model.SourceException)?.error
        ?: SourceError.Unknown(message ?: javaClass.simpleName)

    private companion object {
        const val CURSOR_CAPACITY = 32
        const val SEEN_CAPACITY = 500

        /** How old the lists of a topic feed may be when it is opened or pulled. */
        const val TOPIC_AGE_MS = 20 * 60 * 1000L
        const val MAX_PROVIDER_PAGES = 3
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val RECOMMENDED_SEEDS = 3
        const val RECOMMENDED_SETTLE_MS = 5_000L
        const val FEED_SIGNATURE_ITEMS = 20
    }
}
