package com.morphix.core.kernel

import android.net.Uri
import androidx.media3.common.Player
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.FeedRefreshResult
import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.ImportResult
import com.morphix.core.model.PagedResult
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.Subscription
import com.morphix.core.model.VideoItem
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.WatchSnapshot
import com.morphix.data.local.query.LocalQueryExecutor
import com.morphix.data.youtube.VideoSource
import com.morphix.media.DownloadItem
import com.morphix.media.PlaybackController
import com.morphix.media.VideoDownloads
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal class FakeVideoSource(private val searchPages: List<List<SearchResultItem>> = listOf(emptyList())) : VideoSource {
    var searchCalls = 0
    var pagesFetched = 0
    var detailCalls = 0
    var relatedVideos: List<VideoItem> = emptyList()
    var trendingVideos: List<VideoItem> = emptyList()

    val searchQueries = mutableListOf<String>()

    /** Pages for a query that must answer differently from [searchPages]; null keeps the default. */
    var pagesForQuery: (String) -> List<List<SearchResultItem>>? = { null }

    override suspend fun search(query: String, filter: SearchFilter): PagedResult<SearchResultItem> {
        searchCalls++
        searchQueries += query
        pagesFetched++
        return FakePaged(pagesForQuery(query) ?: searchPages) { pagesFetched++ }
    }

    override suspend fun suggestions(query: String): List<String> = emptyList()

    var trendingCategory: String? = null
    override suspend fun trending(category: String?): PagedResult<VideoItem> {
        trendingCategory = category
        return FakePaged(listOf(trendingVideos))
    }

    var chapters: List<com.morphix.core.model.Chapter> = emptyList()

    override suspend fun streamDetails(videoId: String, startPositionMs: Long): StreamDetails {
        detailCalls++
        return StreamDetails(
            video = VideoItem(videoId, "https://youtube.com/watch?v=$videoId", videoId),
            related = relatedVideos,
            chapters = chapters,
        )
    }

    val playlistsAsked = mutableListOf<String>()
    override suspend fun playlistContents(id: String): com.morphix.core.model.PlaylistContents {
        playlistsAsked += id
        return com.morphix.core.model.PlaylistContents(
            com.morphix.core.model.PlaylistSummary(id, "https://www.youtube.com/playlist?list=$id", "A playlist"),
            channelVideos(id),
        )
    }

    override suspend fun channel(url: String): ChannelSummary = ChannelSummary("channel", url, "Channel")

    override suspend fun channelVideos(url: String): PagedResult<VideoItem> =
        FakePaged(searchPages.map { page -> page.mapNotNull { (it as? SearchResultItem.Video)?.item } }) {
            pagesFetched++
        }

    override suspend fun channelPlaylists(url: String): PagedResult<com.morphix.core.model.PlaylistSummary> =
        FakePaged(searchPages.map { page -> page.mapNotNull { (it as? SearchResultItem.Playlist)?.item } })

    override suspend fun comments(videoId: String): PagedResult<com.morphix.core.model.CommentItem> = FakePaged(listOf(emptyList()))

    override suspend fun replies(videoId: String, commentId: String): PagedResult<com.morphix.core.model.CommentItem> =
        FakePaged(listOf(emptyList()))

    override suspend fun channelFeed(channelId: String, channelName: String): List<com.morphix.core.model.FeedEntry> = emptyList()

    override fun parseLink(url: String): com.morphix.core.model.ParsedLink? =
        url.substringAfter("playlist?list=", "").takeIf { it.isNotEmpty() }?.let { com.morphix.core.model.ParsedLink.Playlist(it) }

    private class FakePaged<T>(private val pages: List<List<T>>, private val onAdvance: () -> Unit = {}) : PagedResult<T> {
        private var index = 0
        override val items: List<T> get() = pages.getOrElse(index) { emptyList() }
        override val hasMore: Boolean get() = index < pages.lastIndex
        override suspend fun nextPage(): PagedResult<T> {
            index++
            onAdvance()
            return this
        }
    }
}

internal class FakePlaybackController : PlaybackController {
    private val _playback = MutableStateFlow(PlaybackInfo())
    override val playback: StateFlow<PlaybackInfo> = _playback
    override val player: StateFlow<Player?> = MutableStateFlow(null)

    val played = mutableListOf<String>()
    var stopped = false
    val departed = kotlinx.coroutines.flow.MutableSharedFlow<PlaybackInfo>(extraBufferCapacity = 8)
    override val departures: kotlinx.coroutines.flow.Flow<PlaybackInfo> = departed

    fun emit(info: PlaybackInfo) {
        _playback.value = info
    }

    override var currentDetails: StreamDetails? = null

    override suspend fun play(
        videoId: String,
        startPositionMs: Long?,
        audioOnly: Boolean,
        details: StreamDetails?,
        endMs: Long?,
    ) {
        played += videoId
        starts += startPositionMs
    }

    val starts = mutableListOf<Long?>()
    val pendingSkips = mutableListOf<Pair<Long, Long>>()
    override fun takeCountedSkips(): List<Pair<Long, Long>> = pendingSkips.toList().also { pendingSkips.clear() }

    val prepared = mutableListOf<String>()
    override fun prepareNext(videoId: String) {
        prepared += videoId
    }

    override fun togglePlayPause() = Unit
    var resumed = 0
    override fun play() {
        resumed++
    }
    override fun pause() = Unit
    val seeks = mutableListOf<Long>()
    override fun seekTo(positionMs: Long) {
        seeks += positionMs
    }
    override fun seekBy(deltaMs: Long) = Unit
    val speeds = mutableListOf<Float>()
    override fun setSpeed(speed: Float) {
        speeds += speed
    }

    val skipped = mutableListOf<String>()
    override fun skipSegments(category: String) {
        skipped += category
    }

    override suspend fun setQuality(height: Int?) = Unit
    override suspend fun setCaptionsEnabled(enabled: Boolean) = Unit
    var audioOnly = false
    var audioOnlyThisVideo = false
    override suspend fun setAudioOnly(enabled: Boolean, thisVideoOnly: Boolean) {
        audioOnlyThisVideo = thisVideoOnly
        audioOnly = enabled
    }

    override fun stop() {
        stopped = true
    }
}

internal class FakeVideoDownloads : VideoDownloads {
    override val videos = MutableStateFlow<List<DownloadItem>>(emptyList())
    val saved = mutableSetOf<String>()
    var saveResult = true

    override fun isSaved(videoId: String): Boolean = videoId in saved

    override fun offlineDetails(videoId: String): StreamDetails? = null

    override suspend fun save(videoId: String, details: StreamDetails?): Boolean {
        if (saveResult) saved += videoId
        return saveResult
    }

    override fun remove(videoId: String) {
        saved -= videoId
    }
}

internal class FakeHistoryRepository : HistoryRepository {
    val historyFlow = MutableStateFlow<List<HistoryEntry>>(emptyList())
    override val history: Flow<List<HistoryEntry>> = historyFlow
    override val continueWatching: Flow<List<HistoryEntry>> = MutableStateFlow(emptyList())
    val records = mutableListOf<Record>()
    val states = mutableMapOf<String, WatchSnapshot>()
    val completed = mutableSetOf<String>()

    data class Record(val video: VideoItem, val positionMs: Long, val durationMs: Long, val completed: Boolean)

    override suspend fun getPosition(videoId: String): Long? = states[videoId]?.positionMs

    override suspend fun record(video: VideoItem, positionMs: Long, durationMs: Long, completed: Boolean) {
        records += Record(video, positionMs, durationMs, completed)
    }

    override suspend fun markNotCompleted(videoId: String): Boolean = error("not used")

    override suspend fun markCompleted(videoId: String): Boolean {
        if (videoId !in states) return false
        completed += videoId
        return true
    }

    override suspend fun watchStates(videoIds: List<String>): Map<String, WatchSnapshot> =
        videoIds.mapNotNull { id -> states[id]?.let { id to it } }.toMap()

    override suspend fun delete(videoId: String) = Unit
    override suspend fun clear() = Unit

    /** Time played per day and video. */
    val watchTime = mutableMapOf<Pair<Long, String>, Long>()
    override suspend fun addWatchTime(videoId: String, day: Long, playedMs: Long) {
        watchTime.merge(day to videoId, playedMs, Long::plus)
    }

    val spans = mutableMapOf<String, List<Pair<Long, Long>>>()
    override suspend fun spans(videoId: String): List<Pair<Long, Long>> = spans[videoId].orEmpty()
    override suspend fun replaceSpans(videoId: String, ranges: List<Pair<Long, Long>>) {
        spans[videoId] = ranges
    }
}

internal class FakeCollectionRepository : CollectionRepository {
    data class Collection(val id: String, val name: String, val type: String?, val parentId: String?, var position: Int)

    val collections = linkedMapOf<String, Collection>()
    val items = mutableMapOf<String, MutableList<String>>()
    val partTitles = mutableMapOf<Pair<String, String>, String?>()
    val partBounds = mutableMapOf<Pair<String, String>, Pair<Long, Long?>>()
    val partDone = mutableMapOf<Pair<String, String>, Long?>()
    val partWatched = mutableMapOf<Pair<String, String>, Long>()
    val fields = mutableMapOf<Triple<String, String, String>, String>()
    private var nextId = 1

    override suspend fun create(name: String, type: String?, parentId: String?, id: String?, position: Int?): String {
        val newId = id ?: "col${nextId++}"
        collections[newId] = Collection(newId, name, type, parentId, position ?: collections.size)
        items[newId] = mutableListOf()
        return newId
    }

    override suspend fun exists(collectionId: String): Boolean = collectionId in collections

    override suspend fun firstForVideo(videoId: String): com.morphix.core.model.CollectionRef? {
        val id = collections.keys.firstOrNull { it != "liked" && items[it]?.contains(videoId) == true } ?: return null
        return com.morphix.core.model.CollectionRef(id, collections[id]?.type)
    }

    override suspend fun containsItem(collectionId: String, videoId: String): Boolean = items[collectionId]?.contains(videoId) == true

    override suspend fun containsEntry(collectionId: String, itemId: String): Boolean =
        items[collectionId]?.contains(itemId) == true

    override suspend fun rename(collectionId: String, name: String): Boolean {
        val collection = collections[collectionId] ?: return false
        collections[collectionId] = collection.copy(name = name)
        return true
    }

    override suspend fun delete(collectionId: String): Boolean {
        items.remove(collectionId)
        fields.keys.removeAll { it.first == collectionId }
        return collections.remove(collectionId) != null
    }

    override suspend fun addItem(collectionId: String, videoId: String, position: Int?): Boolean {
        if (collectionId !in collections) return false
        val list = items.getOrPut(collectionId) { mutableListOf() }
        if (list.contains(videoId)) return false
        if (position == null || position >= list.size) list += videoId else list.add(position, videoId)
        return true
    }

    override suspend fun addPart(
        collectionId: String,
        videoId: String,
        startMs: Long,
        endMs: Long?,
        title: String?,
        position: Int?,
    ): Boolean {
        if (collectionId !in collections) return false
        val itemId = "$videoId@$startMs"
        val list = items.getOrPut(collectionId) { mutableListOf() }
        if (itemId in list) return false
        if (position == null || position >= list.size) list += itemId else list.add(position, itemId)
        partTitles[collectionId to itemId] = title
        partBounds[collectionId to itemId] = startMs to endMs
        return true
    }

    private val folders = MutableStateFlow<Map<String, List<ChannelSummary>>>(emptyMap())
    override fun channels(collectionId: String): Flow<List<ChannelSummary>> = folders.map { it[collectionId].orEmpty() }
    override suspend fun addChannel(collectionId: String, channel: ChannelSummary): Boolean {
        val list = folders.value[collectionId].orEmpty()
        if (collectionId !in collections || list.any { it.id == channel.id }) return false
        folders.value += collectionId to list + channel
        return true
    }

    override suspend fun removeChannel(collectionId: String, channelId: String): Boolean {
        val list = folders.value[collectionId].orEmpty()
        folders.value += collectionId to list.filterNot { it.id == channelId }
        return list.any { it.id == channelId }
    }

    override suspend fun removeItem(collectionId: String, videoId: String, itemId: String?): Boolean {
        partTitles.remove(collectionId to (itemId ?: videoId))
        return items[collectionId]?.remove(itemId ?: videoId) == true
    }

    override suspend fun moveItem(collectionId: String, videoId: String, position: Int, itemId: String?): Boolean {
        val list = items[collectionId] ?: return false
        val id = itemId ?: videoId
        if (!list.remove(id)) return false
        list.add(position.coerceIn(0, list.size), id)
        return true
    }

    override suspend fun arrange(collectionId: String, items: List<Pair<String, Map<String, String>>>): Boolean {
        val list = this.items[collectionId] ?: return false
        val first = items.map { it.first }
        if (!list.containsAll(first)) return false
        val rest = list - first.toSet()
        list.clear()
        list += first + rest
        items.forEach { (id, values) -> values.forEach { (key, value) -> setField(collectionId, id, key, value, id) } }
        return true
    }

    override suspend fun setField(collectionId: String, videoId: String, key: String, value: String, itemId: String?) {
        fields[Triple(collectionId, itemId ?: videoId, key)] = value
    }

    override suspend fun fields(collectionId: String, videoId: String): Map<String, String> = fields.entries
        .filter { it.key.first == collectionId && it.key.second == videoId }
        .associate { it.key.third to it.value }

    override suspend fun containedVideoIds(collectionId: String, videoIds: List<String>): Set<String> =
        videoIds.filter { items[collectionId]?.contains(it) == true }.toSet()

    val likes = MutableStateFlow<List<com.morphix.core.model.LikedVideo>>(emptyList())
    override val likedIds: Flow<Set<String>> = MutableStateFlow(emptySet())
    override suspend fun liked(limit: Int) = likes.value.take(limit)

    override suspend fun nextVideoId(collectionId: String, afterVideoId: String?): String? {
        val list = items[collectionId]?.filter { '@' !in it } ?: return null
        val index = list.indexOf(afterVideoId)
        return list.getOrNull(index + 1)
    }

    private fun saved(collectionId: String, itemId: String): com.morphix.data.local.SavedPart? {
        val collection = collections[collectionId] ?: return null
        if (items[collectionId]?.contains(itemId) != true) return null
        val bounds = partBounds[collectionId to itemId]
        val videoId = bounds?.let { itemId.substringBefore('@') } ?: itemId
        return com.morphix.data.local.SavedPart(
            collectionId,
            collection.type,
            itemId,
            videoId,
            bounds?.first,
            bounds?.second,
            partDone[collectionId to itemId],
        )
    }

    override suspend fun findEntry(collectionId: String, itemId: String) = saved(collectionId, itemId)

    override suspend fun itemAfter(collectionId: String, afterItemId: String): com.morphix.data.local.SavedPart? {
        val list = items[collectionId] ?: return null
        val index = list.indexOf(afterItemId)
        if (index < 0) return null
        val next = list.getOrNull(index + 1) ?: return null
        return saved(collectionId, next)
    }

    override suspend fun partsOf(videoId: String): List<com.morphix.data.local.SavedPart> =
        collections.keys.flatMap { id ->
            items[id].orEmpty().filter { it.startsWith("$videoId@") }.mapNotNull { saved(id, it) }
        }

    override suspend fun setPartProgress(collectionId: String, itemId: String, watchedMs: Long, done: Boolean) {
        if (saved(collectionId, itemId) == null) return
        partWatched[collectionId to itemId] = watchedMs
        partDone[collectionId to itemId] = if (!done) {
            null
        } else {
            partDone[collectionId to itemId] ?: 1L
        }
    }

    override suspend fun setPartDone(collectionId: String, itemId: String, done: Boolean) {
        if (saved(collectionId, itemId) == null) return
        partDone[collectionId to itemId] = if (!done) null else partDone[collectionId to itemId] ?: 1L
    }
}

internal class FakeVideoRepository : com.morphix.data.local.VideoRepository {
    val videos = mutableMapOf<String, VideoItem>()

    override suspend fun upsert(video: VideoItem) {
        videos[video.id] = video
    }

    override suspend fun find(videoId: String): VideoItem? = videos[videoId]

    override suspend fun recordDuration(video: VideoItem) = Unit
}

internal class FakeFeedRepository : FeedRepository {
    override val feed: Flow<List<VideoItem>> = MutableStateFlow(emptyList())
    override val lastUpdated: Flow<Long?> = MutableStateFlow(null)
    var refreshes = 0
    override val newUploads = kotlinx.coroutines.flow.MutableSharedFlow<List<VideoItem>>()

    override suspend fun refresh(force: Boolean): FeedRefreshResult {
        refreshes++
        return FeedRefreshResult(fetchedChannels = 1, failedChannels = 0, itemCount = 3, durationMs = 1)
    }

    override suspend fun clearCache() = Unit
}

internal class FakeSubscriptionRepository : SubscriptionRepository {
    private val rows = MutableStateFlow<List<Subscription>>(emptyList())
    override val subscriptions: Flow<List<Subscription>> = rows
    val subscribed = mutableSetOf<String>()
    val unsubscribed = mutableSetOf<String>()

    override fun isSubscribed(channelId: String): Flow<Boolean> = flowOf(channelId in subscribed)
    override suspend fun subscribe(channel: ChannelSummary) {
        subscribed += channel.id
        rows.value = rows.value + Subscription(channel.id, channel.url, channel.name, subscribedAt = 42L)
    }

    override suspend fun unsubscribe(channelId: String) {
        unsubscribed += channelId
        rows.value = rows.value.filterNot { it.channelId == channelId }
    }

    override suspend fun importFrom(uri: Uri): ImportResult = ImportResult(0, 0, 0)
    override suspend fun exportTo(uri: Uri): Int = 0
    override suspend fun exportJson(): String = ""
}

internal class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppSettings> = state

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }

    override suspend fun set(settings: AppSettings) {
        state.value = settings
    }
}

internal class FakeLocalQueryExecutor : LocalQueryExecutor {
    val queries = mutableListOf<Query>()
    var data: QueryState.Data = QueryState.Data(emptyList())

    override fun observe(query: Query, keep: ((Row.Video) -> Boolean)?): Flow<QueryState> {
        queries += query
        return flowOf(if (keep == null) data else data.copy(rows = data.rows.filter { it is Row.Video && keep(it) }))
    }
}

internal fun testKernel(
    videoSource: FakeVideoSource = FakeVideoSource(),
    playback: FakePlaybackController = FakePlaybackController(),
    history: FakeHistoryRepository = FakeHistoryRepository(),
    collections: FakeCollectionRepository = FakeCollectionRepository(),
    feed: FakeFeedRepository = FakeFeedRepository(),
    subscriptions: FakeSubscriptionRepository = FakeSubscriptionRepository(),
    settings: FakeSettingsRepository = FakeSettingsRepository(),
    local: FakeLocalQueryExecutor = FakeLocalQueryExecutor(),
    videos: FakeVideoRepository = FakeVideoRepository(),
    relatedCache: FakeRelatedCacheRepository = FakeRelatedCacheRepository(),
    feedback: FakeFeedbackRepository = FakeFeedbackRepository(),
    labeler: InterestLabeler = InterestLabeler.None,
    interests: com.morphix.data.local.InterestProfileStore = com.morphix.data.local.repo.InterestProfileStoreImpl(),
    imported: com.morphix.data.local.ImportedHistoryRepository = FakeImportedHistoryRepository(),
    queue: com.morphix.media.PlaybackQueue = com.morphix.media.PlaybackQueue(),
    sleepTimer: com.morphix.media.SleepTimer = com.morphix.media.SleepTimer(playback),
    downloads: FakeVideoDownloads = FakeVideoDownloads(),
    notifier: FakeNotifier = FakeNotifier(),
): MorphixKernel = MorphixKernel(
    localQuery = local,
    videoSource = videoSource,
    feedRepository = feed,
    historyRepository = history,
    subscriptionRepository = subscriptions,
    collectionRepository = collections,
    settingsRepository = settings,
    videoRepository = videos,
    playbackController = playback,
    relatedCache = relatedCache,
    feedbackRepository = feedback,
    interestLabeler = labeler,
    interestProfile = interests,
    importedHistory = imported,
    queue = queue,
    sleepTimer = sleepTimer,
    downloads = downloads,
    notifier = notifier,
)

internal class FakeNotifier(var allowed: Boolean = true) : UserNotifier {
    val shown = mutableListOf<Triple<String, String?, String?>>()
    override fun show(title: String, text: String?, videoId: String?): Boolean {
        if (allowed) shown += Triple(title, text, videoId)
        return allowed
    }
}

internal fun testVideo(id: String, durationSec: Long? = 100, uploadedAt: Long? = 1_000L): SearchResultItem.Video = SearchResultItem.Video(
    VideoItem(
        id = id,
        url = "https://youtube.com/watch?v=$id",
        title = id,
        channelId = "UC$id",
        channelName = "Channel $id",
        durationSec = durationSec,
        uploadedAt = uploadedAt,
    ),
)

internal fun QueryState.rowsOrEmpty(): List<Row> = (this as? QueryState.Data)?.rows.orEmpty()

internal class FakeRelatedCacheRepository : com.morphix.data.local.RelatedCacheRepository {
    val stored = mutableMapOf<String, com.morphix.data.local.VideoSignals>()

    override suspend fun get(videoIds: List<String>, maxAgeMs: Long): Map<String, com.morphix.data.local.VideoSignals> =
        videoIds.mapNotNull { id -> stored[id]?.let { id to it } }.toMap()

    override suspend fun put(videoId: String, signals: com.morphix.data.local.VideoSignals) {
        stored[videoId] = signals
    }

    override suspend fun setTopics(topics: Map<String, String>) {
        topics.forEach { (id, topic) -> stored[id]?.let { stored[id] = it.copy(topic = topic) } }
    }

    var lastFeed: List<VideoItem> = emptyList()

    val filteredFeeds = mutableMapOf<String, List<VideoItem>>()

    override suspend fun saveLastFeed(items: List<VideoItem>, list: String) {
        if (list.isEmpty()) lastFeed = items else filteredFeeds[list] = items
    }

    override suspend fun lastFeed(list: String): List<VideoItem> = if (list.isEmpty()) lastFeed else filteredFeeds[list].orEmpty()

    var held: Map<String, com.morphix.data.local.HeldList> = emptyMap()

    override suspend fun heldLists() = held

    override suspend fun saveHeldLists(lists: Map<String, com.morphix.data.local.HeldList>) {
        held = lists
    }

    var shown: Map<String, List<Long>> = emptyMap()

    override suspend fun shownDays(): Map<String, List<Long>> = shown

    override suspend fun saveShownDays(days: Map<String, List<Long>>) {
        shown = days
    }

    override suspend fun clear() {
        stored.clear()
        lastFeed = emptyList()
        shown = emptyMap()
    }
}

internal class FakeImportedHistoryRepository(
    var state: com.morphix.data.local.ImportedHistory? = null
) : com.morphix.data.local.ImportedHistoryRepository {
    val batchState = MutableStateFlow(state?.batches.orEmpty())

    override val batches: Flow<List<com.morphix.data.local.ImportedBatch>> = batchState

    override suspend fun history(): com.morphix.data.local.ImportedHistory? = state

    override suspend fun preview(uris: List<Uri>): com.morphix.data.local.TakeoutPreview =
        throw UnsupportedOperationException()

    override suspend fun apply(id: String): com.morphix.data.local.ImportedBatch? =
        throw UnsupportedOperationException()

    override fun discard(id: String) = Unit

    override suspend fun forget(batchId: String?): com.morphix.data.local.ForgottenImport? = null

    override suspend fun restore(forgotten: com.morphix.data.local.ForgottenImport) = Unit
}

internal class FakeFeedbackRepository : com.morphix.data.local.RecommendationFeedbackRepository {
    val state = MutableStateFlow(com.morphix.data.local.RecommendationFeedback())
    override val feedback: Flow<com.morphix.data.local.RecommendationFeedback> = state

    override suspend fun notInterested(videoId: String, channelId: String?, title: String?) {
        state.value = state.value.copy(
            notInterested = state.value.notInterested + videoId,
            notInterestedChannels = state.value.notInterestedChannels + listOfNotNull(channelId),
        )
    }

    override suspend fun hideChannel(channelId: String, channelName: String?) {
        state.value = state.value.copy(hiddenChannels = state.value.hiddenChannels + channelId)
    }

    override suspend fun unhideChannel(channelId: String) {
        state.value = state.value.copy(hiddenChannels = state.value.hiddenChannels - channelId)
    }

    override suspend fun restoreVideo(videoId: String) {
        state.value = state.value.copy(notInterested = state.value.notInterested - videoId)
    }

    override suspend fun muteTopic(label: String) {
        state.value = state.value.copy(mutedTopics = state.value.mutedTopics + label)
    }

    override suspend fun unmuteTopic(label: String) {
        state.value = state.value.copy(mutedTopics = state.value.mutedTopics - label)
    }

    override suspend fun clearNotInterested() {
        state.value = state.value.copy(notInterested = emptySet(), notInterestedChannels = emptySet())
    }

    override suspend fun clear() {
        state.value = com.morphix.data.local.RecommendationFeedback()
    }
}
