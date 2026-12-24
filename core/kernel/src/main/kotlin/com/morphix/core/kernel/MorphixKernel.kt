package com.morphix.core.kernel

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.ChannelSpec
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.LiveParams
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.RuleMatch
import com.morphix.core.api.SourceKind
import com.morphix.core.api.Sources
import com.morphix.core.api.UiCommand
import com.morphix.core.api.UiCommandBus
import com.morphix.core.api.toVideoItem
import com.morphix.core.model.BuiltInCollections
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.PART_FOLLOW_MS
import com.morphix.core.model.ParsedLink
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.SourceError
import com.morphix.core.model.SponsorSegments
import com.morphix.core.model.TitleStyle
import com.morphix.core.model.VideoItem
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.InterestProfileStore
import com.morphix.data.local.RecommendationFeedbackRepository
import com.morphix.data.local.RelatedCacheRepository
import com.morphix.data.local.SavedPart
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.VideoRepository
import com.morphix.data.youtube.VideoSource
import com.morphix.media.PlaybackController
import com.morphix.media.PlaybackQueue
import com.morphix.media.VideoDownloads
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Contract 1 implementation over Room, youtube and media (plan §3).
 *
 * It owns two application-scoped behaviours that used to live in `AppViewModel`: watch-history
 * recording and autoplay. Both keep running while the UI is gone, which is why the scope is the
 * kernel's, not a ViewModel's.
 */
@Singleton
class MorphixKernel @Inject constructor(
    private val localQuery: com.morphix.data.local.query.LocalQueryExecutor,
    private val videoSource: VideoSource,
    private val feedRepository: FeedRepository,
    private val historyRepository: HistoryRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val collectionRepository: CollectionRepository,
    private val settingsRepository: SettingsRepository,
    private val videoRepository: VideoRepository,
    private val playbackController: PlaybackController,
    private val relatedCache: RelatedCacheRepository,
    private val feedbackRepository: RecommendationFeedbackRepository,
    private val interestLabeler: InterestLabeler,
    private val interestProfile: InterestProfileStore,
    private val importedHistory: ImportedHistoryRepository,
    private val queue: PlaybackQueue,
    private val sleepTimer: com.morphix.media.SleepTimer,
    private val downloads: VideoDownloads,
    private val notifier: UserNotifier,
) : MorphixCore,
    UiCommandBus {

    override val catalog: CapabilityCatalog = CapabilityCatalog.Default

    private val starting = StartingProfile(importedHistory)

    private val live =
        LiveValues(historyRepository, subscriptionRepository, starting, importedHistory.batches, collections = collectionRepository)

    private val remote = RemoteQueryRunner(
        videoSource,
        historyRepository,
        collectionRepository,
        forYou = ForYouFeed(
            videoSource,
            relatedCache,
            feedRepository,
            subscriptionRepository,
            labeler = interestLabeler,
            interestProfile = interestProfile,
            starting = starting,
            channelSets = { live.channels(it).first() },
            labelsEnabled = {
                val settings = settingsRepository.settings.first()
                settings.aiInterestLabels && !settings.pauseLearning
            },
            learnUntil = { settingsRepository.settings.first().let { if (it.pauseLearning) it.learningPausedAt else null } },
            likes = { collectionRepository.liked(LIKES_FOR_TASTE) },
        ),
        feedRepository = feedRepository,
        feedbackRepository = feedbackRepository,
        subscriptions = subscriptionRepository,
        importedHistory = importedHistory,
        live = live,
        playingDetails = { playbackController.currentDetails },
        offlineDetails = { videoId -> downloads.offlineDetails(videoId) },
    )

    private val heldLists = HeldLists(relatedCache, historyRepository, feedbackRepository)

    private val partProgress = PartProgress(
        history = historyRepository,
        collections = collectionRepository,
        pauseHistory = { settingsRepository.settings.first().pauseHistory },
        emit = { event -> emit(event) },
    )

    private val _events = MutableSharedFlow<AppEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val events: SharedFlow<AppEvent> = _events.asSharedFlow()

    private val _commands = MutableSharedFlow<UiCommand>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val commands: SharedFlow<UiCommand> = _commands.asSharedFlow()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var started = false

    /** Starts the application-scoped observers. Idempotent; the app calls it from Application. */
    fun start(scope: CoroutineScope = appScope) {
        synchronized(this) {
            if (started) return
            started = true
        }
        scope.launch { observePlayback() }
        scope.launch {
            feedRepository.newUploads.collect { videos ->
                remote.rememberVideos(videos)
                videos.forEach { video ->
                    emit(AppEvent.ChannelUploaded(video.id, video.title, video.channelId.orEmpty(), video.channelName.orEmpty()))
                }
            }
        }
        // The exact spot a video was left at when another one replaced it or playback stopped.
        scope.launch {
            playbackController.departures.collect { info ->
                val videoId = info.videoId?.takeIf { it.isNotBlank() } ?: return@collect
                // A live stream has no spot to come back to.
                if (info.isLive || info.positionMs < 1_000) return@collect
                if (settingsRepository.settings.first().pauseHistory) return@collect
                runCatching {
                    historyRepository.record(info.toVideoItem(), info.positionMs, info.durationMs, completed = false)
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observe(query: Query): Flow<QueryState> {
        val problem = validationProblem(query)
        if (problem != null) {
            return kotlinx.coroutines.flow.flowOf(QueryState.Failed(SourceError.Unknown(problem)))
        }
        if (query.hold != null) {
            return heldLists.observe(query, ::observe).onEach { state -> if (state is QueryState.Data) remote.remember(state.rows) }
        }
        val source = catalog.source(query.source) ?: return kotlinx.coroutines.flow.flowOf(
            QueryState.Failed(SourceError.Unknown("Unknown source '${query.source}'")),
        )
        return when (source.kind) {
            SourceKind.Local -> {
                val allCaps = query.filters.titleAllCaps
                val channels = live.channels(query.filters)
                if (channels == null && allCaps == null) {
                    localQuery.observe(query)
                } else {
                    (channels ?: flowOf { _, _ -> true }).flatMapLatest { accepts ->
                        localQuery.observe(query) { row ->
                            accepts(row.channelId, row.channelName) && (allCaps == null || TitleStyle.isAllCaps(row.title) == allCaps)
                        }
                    }
                }
            }

            SourceKind.Remote -> {
                nowPlaying(query)
                    .flatMapLatest { prepared -> if (prepared == null) flowOf(null) else live.resolve(prepared) }
                    .flatMapLatest { resolved ->
                        // Nothing playing or finished yet: an empty list, not an error.
                        if (resolved == null) flowOf(QueryState.Data(emptyList())) else remote.first(resolved)
                    }
            }
        }
    }

    override suspend fun loadMore(query: Query, cursor: String): PageResult {
        validationProblem(query)?.let { problem ->
            return PageResult.Failed(PageFailureCodes.INVALID_QUERY, problem)
        }
        val source = catalog.source(query.source)
            ?: return PageResult.Failed(
                PageFailureCodes.INVALID_QUERY,
                "Unknown source '${query.source}'",
            )
        return when (source.kind) {
            SourceKind.Local -> PageResult.Failed(
                PageFailureCodes.INVALID_QUERY,
                "Local sources are live; observe again with a larger limit",
            )

            SourceKind.Remote -> withNowPlaying(query)?.let { live.resolveNow(it) }?.let { remote.loadMore(it, cursor) }
                ?: PageResult.Failed(PageFailureCodes.EXPIRED, "This list has no value to follow any more")
        }
    }

    /**
     * Replaces `user.nowPlaying` before any other live value. Null when nothing is playing: that is
     * an empty list, and a blank video id would fail the required-param check.
     */
    private fun withNowPlaying(query: Query, playing: String? = playbackController.playback.value.videoId): Query? {
        if (query.params.values.none { it == LiveParams.NOW_PLAYING }) return query
        val id = playing?.takeIf { it.isNotBlank() } ?: return null
        return query.copy(
            params = query.params.mapValues { (_, value) -> if (value == LiveParams.NOW_PLAYING) id else value },
        )
    }

    /** [withNowPlaying], again each time another video plays. */
    private fun nowPlaying(query: Query): Flow<Query?> {
        if (query.params.values.none { it == LiveParams.NOW_PLAYING }) return flowOf(query)
        return playbackController.playback.map { it.videoId }.distinctUntilChanged().map { withNowPlaying(query, it) }
    }

    /** The stored video, or null when only its id is known. */
    private suspend fun storedVideo(videoId: String): VideoItem? =
        runCatching { videoRepository.find(videoId) }.getOrNull()?.takeIf { it.title.isNotBlank() && it.title != videoId }

    /** Fills in a video that was added by its id alone, wherever it was put. */
    private fun lookUp(videoId: String) {
        appScope.launch {
            runCatching { videoSource.streamDetails(videoId).video }.onSuccess { video ->
                videoRepository.upsert(video)
                if (queue.contains(videoId)) queue.update(video)
            }
        }
    }

    override suspend fun perform(action: Action): ActionResult = try {
        when (action) {
            is Action.Navigate -> {
                if (action.screen.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "screen must not be blank")
                } else {
                    publish(UiCommand.Navigate(action.screen, action.params))
                }
            }

            is Action.OpenVideo -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else {
                    publish(UiCommand.OpenVideo(action.videoId, action.startMs, action.endMs, action.shorts))
                }
            }

            is Action.OpenChannel -> {
                if (action.url.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "url must not be blank")
                } else {
                    publish(UiCommand.OpenChannel(action.url))
                }
            }

            is Action.OpenPlaylist -> {
                val given = action.playlist.trim()
                if (given.isEmpty()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "playlist must not be blank")
                } else {
                    publish(UiCommand.OpenPlaylist((videoSource.parseLink(given) as? ParsedLink.Playlist)?.id ?: given))
                }
            }

            Action.Back -> publish(UiCommand.Back)

            is Action.Play -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else {
                    playbackController.play(action.videoId)
                    ActionResult.Ok()
                }
            }

            is Action.PlayerSleep -> {
                when {
                    action.minutes !in 1..600 -> reject(RejectCodes.INVALID_ARGUMENT, "minutes must be between 1 and 600")

                    action.mode == "pause" -> {
                        sleepTimer.start(action.minutes)
                        ActionResult.Ok()
                    }

                    action.mode == "closeApp" -> {
                        sleepTimer.startCloseApp(action.minutes)
                        ActionResult.Ok()
                    }

                    else -> reject(RejectCodes.INVALID_ARGUMENT, "mode must be pause or closeApp")
                }
            }

            Action.PlayerSleepEndOfItem -> {
                sleepTimer.startEndOfItem()
                ActionResult.Ok()
            }

            Action.PlayerCancelSleep -> {
                sleepTimer.cancel()
                ActionResult.Ok()
            }

            is Action.PlayerAudioOnly -> {
                playbackController.setAudioOnly(action.enabled, thisVideoOnly = action.scope == "video")
                ActionResult.Ok()
            }

            is Action.PlayerSpeed -> when {
                action.speed !in 0.25f..3f -> reject(RejectCodes.INVALID_ARGUMENT, "speed must be between 0.25 and 3")

                playbackController.playback.value.videoId == null -> reject(RejectCodes.INVALID_ARGUMENT, "no video is playing")

                else -> {
                    playbackController.setSpeed(action.speed)
                    ActionResult.Ok()
                }
            }

            is Action.PlayerSkipSegments -> when {
                action.category !in SponsorSegments.DefaultCategories ->
                    reject(RejectCodes.INVALID_ARGUMENT, "unknown segment category '${action.category}'")

                !settingsRepository.settings.first().let { it.sponsorBlock || it.detectSegments } ->
                    reject(RejectCodes.FAILED, "Skip sponsors is off in Settings, so no segments are known")

                else -> {
                    playbackController.skipSegments(action.category)
                    ActionResult.Ok()
                }
            }

            is Action.CollectionShuffle -> shuffle(action.collectionId)

            is Action.DownloadSave -> {
                val requested: String? = action.videoId
                val id = if (requested == null) {
                    playbackController.playback.value.videoId
                } else {
                    requested.trim().takeIf { it.isNotEmpty() }
                }
                when {
                    id.isNullOrBlank() -> reject(RejectCodes.INVALID_ARGUMENT, "no video is playing; pass videoId")
                    downloads.save(id) -> ActionResult.Ok()
                    else -> reject(RejectCodes.FAILED, "This video has no downloadable stream this device can play")
                }
            }

            is Action.DownloadRemove -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else {
                    downloads.remove(action.videoId)
                    ActionResult.Ok()
                }
            }

            is Action.SettingsSet -> {
                val update: ((com.morphix.core.model.AppSettings) -> com.morphix.core.model.AppSettings)? = when (action.key) {
                    "sponsorBlock" -> { settings -> settings.copy(sponsorBlock = action.enabled) }
                    "deArrow" -> { settings -> settings.copy(deArrow = action.enabled) }
                    "pictureInPicture" -> { settings -> settings.copy(pictureInPicture = action.enabled) }
                    "autoplayNext" -> { settings -> settings.copy(autoplayNext = action.enabled) }
                    "pauseHistory" -> { settings -> settings.copy(pauseHistory = action.enabled) }
                    "pauseLearning" -> { settings -> settings.pauseLearning(action.enabled, System.currentTimeMillis()) }
                    else -> null
                }
                if (update == null) {
                    reject(RejectCodes.INVALID_ARGUMENT, "unknown setting '${action.key}'")
                } else {
                    settingsRepository.update(update)
                    ActionResult.Ok()
                }
            }

            is Action.PlayNextInCollection -> playNext(action)

            is Action.PartMarkDone -> markDone(action)

            is Action.PlayRelated -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else if (queueOwnsNext(action.videoId)) {
                    reject(RejectCodes.NO_NEXT, QUEUE_PLAYS_NEXT)
                } else {
                    // A failed lookup throws and becomes Rejected(failed) below.
                    val related = videoSource.streamDetails(action.videoId).related.firstOrNull()
                    if (related == null) {
                        reject(RejectCodes.NO_NEXT, "no related video")
                    } else {
                        playbackController.play(related.id)
                        ActionResult.Ok()
                    }
                }
            }

            is Action.Subscribe -> {
                if (action.channelId.isBlank() || action.url.isBlank() || action.name.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "channelId, url and name are required")
                } else {
                    subscriptionRepository.subscribe(
                        ChannelSummary(
                            id = action.channelId,
                            url = action.url,
                            name = action.name,
                            avatarUrl = action.avatarUrl,
                            subscriberCount = action.subscriberCount,
                        ),
                    )
                    emit(AppEvent.SubscriptionChanged(action.channelId, subscribed = true))
                    ActionResult.Ok()
                }
            }

            is Action.Unsubscribe -> {
                if (action.channelId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "channelId must not be blank")
                } else {
                    subscriptionRepository.unsubscribe(action.channelId)
                    emit(AppEvent.SubscriptionChanged(action.channelId, subscribed = false))
                    ActionResult.Ok()
                }
            }

            is Action.CollectionCreate -> {
                if (action.name.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "name must not be blank")
                } else {
                    val id = collectionRepository.create(
                        name = action.name,
                        type = action.type,
                        parentId = action.parentId,
                        id = action.id,
                        position = action.position,
                    )
                    emit(AppEvent.CollectionChanged(id, CollectionChange.Created))
                    ActionResult.Ok(createdId = id)
                }
            }

            is Action.CollectionRename -> {
                if (action.name.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "name must not be blank")
                } else if (!collectionRepository.exists(action.collectionId)) {
                    reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")
                } else {
                    collectionRepository.rename(action.collectionId, action.name)
                    emit(AppEvent.CollectionChanged(action.collectionId, CollectionChange.Renamed))
                    ActionResult.Ok()
                }
            }

            is Action.CollectionDelete -> {
                if (!collectionRepository.exists(action.collectionId)) {
                    reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")
                } else if (action.collectionId == BuiltInCollections.LIKED) {
                    reject(RejectCodes.INVALID_ARGUMENT, "Liked is built in. Take likes back instead.")
                } else if (action.collectionId == BuiltInCollections.MOMENTS) {
                    reject(RejectCodes.INVALID_ARGUMENT, "Moments is built in.")
                } else {
                    collectionRepository.delete(action.collectionId)
                    emit(AppEvent.CollectionChanged(action.collectionId, CollectionChange.Deleted))
                    ActionResult.Ok()
                }
            }

            is Action.VideoLike -> like(action.videoId, action.liked)

            is Action.CollectionAddItem -> {
                if (action.collectionId == BuiltInCollections.LIKED) ensureLiked()
                when {
                    !collectionRepository.exists(action.collectionId) ->
                        reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")

                    action.videoId.isBlank() ->
                        reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")

                    collectionRepository.containsItem(action.collectionId, action.videoId) ->
                        reject(RejectCodes.ALREADY_DONE, "The video is already in this collection")

                    collectionRepository.addItem(action.collectionId, action.videoId, action.position) -> {
                        action.fields.filterKeys { it.isNotBlank() }.forEach { (key, value) ->
                            collectionRepository.setField(action.collectionId, action.videoId, key, value, action.videoId)
                        }
                        // Remote rows are not stored, so without this the row would show the bare id.
                        if (storedVideo(action.videoId) == null) {
                            remote.seenVideo(action.videoId)?.let { videoRepository.upsert(it) } ?: lookUp(action.videoId)
                        }
                        emit(
                            AppEvent.CollectionChanged(
                                action.collectionId,
                                CollectionChange.ItemAdded,
                                action.videoId,
                                action.videoId,
                            ),
                        )
                        if (action.collectionId == BuiltInCollections.LIKED) emit(AppEvent.VideoLiked(action.videoId))
                        ActionResult.Ok()
                    }

                    else -> reject(RejectCodes.FAILED, "Could not add the item")
                }
            }

            is Action.CollectionAddChannel -> with(action) {
                addChannels(collectionId, listOf(ChannelSpec(channelId, url, name, avatarUrl)))
            }

            is Action.CollectionAddChannels -> addChannels(action.collectionId, action.channels)

            is Action.CollectionRemoveChannel -> if (collectionRepository.removeChannel(action.collectionId, action.channelId)) {
                emit(AppEvent.CollectionChanged(action.collectionId, CollectionChange.ChannelRemoved))
                ActionResult.Ok()
            } else {
                reject(RejectCodes.ALREADY_DONE, "The channel is not in this collection")
            }

            is Action.CollectionAddPart -> addPart(action)

            is Action.CollectionAddParts -> addParts(action)

            is Action.CollectionRemoveItem -> {
                val itemId = action.itemId ?: action.videoId
                when {
                    !collectionRepository.exists(action.collectionId) ->
                        reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")

                    !collectionRepository.containsEntry(action.collectionId, itemId) ->
                        reject(RejectCodes.ALREADY_DONE, "The video is not in this collection")

                    else -> {
                        collectionRepository.removeItem(action.collectionId, action.videoId, itemId)
                        emit(
                            AppEvent.CollectionChanged(
                                action.collectionId,
                                CollectionChange.ItemRemoved,
                                action.videoId,
                                itemId,
                            ),
                        )
                        if (action.collectionId == BuiltInCollections.LIKED && itemId == action.videoId) {
                            emit(AppEvent.VideoUnliked(action.videoId))
                        }
                        ActionResult.Ok()
                    }
                }
            }

            is Action.CollectionMoveItem -> {
                val itemId = action.itemId ?: action.videoId
                when {
                    !collectionRepository.exists(action.collectionId) ->
                        reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")

                    !collectionRepository.containsEntry(action.collectionId, itemId) ->
                        reject(RejectCodes.NOT_FOUND, "The video is not in this collection")

                    action.position < 0 ->
                        reject(RejectCodes.INVALID_ARGUMENT, "position must not be negative")

                    else -> {
                        collectionRepository.moveItem(
                            action.collectionId,
                            action.videoId,
                            action.position,
                            itemId,
                        )
                        emit(
                            AppEvent.CollectionChanged(
                                action.collectionId,
                                CollectionChange.ItemMoved,
                                action.videoId,
                                itemId,
                            ),
                        )
                        ActionResult.Ok()
                    }
                }
            }

            is Action.CollectionArrange -> when {
                action.items.isEmpty() -> reject(RejectCodes.INVALID_ARGUMENT, "items must not be empty")

                !collectionRepository.exists(action.collectionId) ->
                    reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")

                collectionRepository.arrange(
                    action.collectionId,
                    action.items.map { item -> item.videoId to item.fields.filterKeys { it.isNotBlank() } },
                ) -> {
                    val first = action.items.first().videoId
                    emit(AppEvent.CollectionChanged(action.collectionId, CollectionChange.ItemMoved, first, first))
                    ActionResult.Ok()
                }

                else -> reject(RejectCodes.NOT_FOUND, "Some of these videos are no longer in this collection")
            }

            is Action.ItemSetField -> {
                val itemId = action.itemId ?: action.videoId
                when {
                    action.key.isBlank() ->
                        reject(RejectCodes.INVALID_ARGUMENT, "key must not be blank")

                    !collectionRepository.exists(action.collectionId) ->
                        reject(RejectCodes.NOT_FOUND, "No collection '${action.collectionId}'")

                    !collectionRepository.containsEntry(action.collectionId, itemId) ->
                        reject(RejectCodes.NOT_FOUND, "The video is not in this collection")

                    else -> {
                        collectionRepository.setField(
                            action.collectionId,
                            action.videoId,
                            action.key,
                            action.value,
                            itemId,
                        )
                        emit(
                            AppEvent.ItemFieldChanged(
                                action.collectionId,
                                action.videoId,
                                action.key,
                                action.value,
                            ),
                        )
                        ActionResult.Ok()
                    }
                }
            }

            is Action.HistoryMarkCompleted -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else if (!historyRepository.markCompleted(action.videoId)) {
                    reject(RejectCodes.NOT_FOUND, "The video is not in history")
                } else {
                    ActionResult.Ok()
                }
            }

            is Action.HistoryRemove -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else {
                    historyRepository.delete(action.videoId)
                    ActionResult.Ok()
                }
            }

            is Action.RecommendationsNotInterested -> {
                if (action.videoId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
                } else {
                    feedbackRepository.notInterested(action.videoId, action.channelId?.takeIf { it.isNotBlank() }, action.title)
                    publish(
                        UiCommand.ShowMessage(
                            "You won't see this video in For you",
                            actionLabel = "Undo",
                            action = Action.RecommendationsUndoNotInterested(action.videoId),
                        ),
                    )
                    ActionResult.Ok()
                }
            }

            is Action.RecommendationsUndoNotInterested -> {
                feedbackRepository.restoreVideo(action.videoId)
                ActionResult.Ok()
            }

            is Action.RecommendationsShowChannel -> {
                feedbackRepository.unhideChannel(action.channelId)
                ActionResult.Ok()
            }

            is Action.RecommendationsHideChannel -> {
                if (action.channelId.isBlank()) {
                    reject(RejectCodes.INVALID_ARGUMENT, "channelId must not be blank")
                } else {
                    if (action.channelId in feedbackRepository.feedback.first().hiddenChannels) {
                        return reject(RejectCodes.ALREADY_DONE, "This channel is already hidden")
                    }
                    feedbackRepository.hideChannel(action.channelId, action.channelName)
                    val name = action.channelName?.takeIf { it.isNotBlank() } ?: "this channel"
                    publish(
                        UiCommand.ShowMessage(
                            "You won't see $name in For you",
                            actionLabel = "Undo",
                            action = Action.RecommendationsShowChannel(action.channelId),
                        ),
                    )
                    ActionResult.Ok()
                }
            }

            is Action.QueuePlayNext -> enqueue(action.videoId, next = true)

            is Action.QueueAdd -> enqueue(action.videoId, next = false)

            is Action.QueueRemove -> {
                queue.remove(action.videoId)
                ActionResult.Ok()
            }

            is Action.QueueMove -> if (queue.move(action.videoId, action.index)) {
                ActionResult.Ok()
            } else {
                reject("not_queued", "That video is not in the queue.")
            }

            Action.QueueClear -> {
                queue.clear()
                ActionResult.Ok()
            }

            Action.QueueSkip -> {
                val next = queue.poll()
                if (next == null) {
                    reject(RejectCodes.NO_NEXT, "the queue is empty")
                } else {
                    playQueued(next.id)
                    ActionResult.Ok()
                }
            }

            Action.FeedRefresh -> {
                val result = feedRepository.refresh(force = true)
                emit(AppEvent.FeedRefreshed(result.itemCount))
                ActionResult.Ok()
            }

            is Action.Notify -> when {
                action.title.isBlank() -> reject(RejectCodes.INVALID_ARGUMENT, "title must not be blank")
                notifier.show(action.title, action.text, action.videoId) -> ActionResult.Ok()
                else -> reject(RejectCodes.FAILED, "Notifications are turned off for Morphix")
            }

            is Action.ShowMessage -> publish(UiCommand.ShowMessage(action.text))
        }
    } catch (error: Exception) {
        ActionResult.Rejected(
            RejectCodes.FAILED,
            error.message ?: error.javaClass.simpleName,
        )
    }

    /**
     * The video the queue started after [queueAdvance]'s first id ended. While either of the two
     * is current, the autoplay actions step aside so a completion workflow cannot replace it.
     */
    @Volatile
    private var queueAdvance: Pair<String, String>? = null

    private fun queueOwnsNext(currentVideoId: String?): Boolean {
        val (ended, started) = queueAdvance ?: return false
        return currentVideoId != null && (currentVideoId == ended || currentVideoId == started)
    }

    private suspend fun enqueue(videoId: String, next: Boolean): ActionResult {
        if (videoId.isBlank()) return reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
        val current = playbackController.playback.value.videoId?.takeIf { it.isNotBlank() }
        // Nothing loaded: a queue would never start, so the video opens now.
        if (current == null) return publish(UiCommand.OpenVideo(videoId))
        if (videoId == current) return reject(RejectCodes.INVALID_ARGUMENT, "this video is playing now")

        val known = remote.seenVideo(videoId) ?: storedVideo(videoId)
        val item = known ?: VideoItem(id = videoId, url = "https://www.youtube.com/watch?v=$videoId", title = "")
        val message = if (next) {
            queue.playNext(item)
            "Playing next"
        } else if (queue.add(item)) {
            "Added to queue"
        } else {
            return publishQuietly(UiCommand.ShowMessage("Already in the queue"))
        }
        if (known == null) lookUp(videoId)
        return publishQuietly(UiCommand.ShowMessage(message, actionLabel = "Undo", action = Action.QueueRemove(videoId)))
    }

    /** Liked is an ordinary collection, so every list, sort and backup already knows it. */
    private suspend fun like(videoId: String, liked: Boolean): ActionResult {
        if (videoId.isBlank()) return reject(RejectCodes.INVALID_ARGUMENT, "videoId must not be blank")
        val first = liked && ensureLiked()
        val result = when {
            liked -> perform(Action.CollectionAddItem(BuiltInCollections.LIKED, videoId))
            collectionRepository.exists(BuiltInCollections.LIKED) -> perform(Action.CollectionRemoveItem(BuiltInCollections.LIKED, videoId))
            else -> ActionResult.Ok()
        }
        if (first && result is ActionResult.Ok) publish(UiCommand.ShowMessage("Liked. Your likes stay on this phone."))
        return if (result is ActionResult.Rejected && result.code == RejectCodes.ALREADY_DONE) ActionResult.Ok() else result
    }

    private val likedLock = Mutex()
    private val momentsLock = Mutex()

    /** True when this made the Liked collection. */
    private suspend fun ensureLiked(): Boolean = likedLock.withLock {
        if (collectionRepository.exists(BuiltInCollections.LIKED)) return false
        collectionRepository.create(name = BuiltInCollections.LIKED_NAME, id = BuiltInCollections.LIKED)
        emit(AppEvent.CollectionChanged(BuiltInCollections.LIKED, CollectionChange.Created))
        true
    }

    /** True when this made the Moments collection. */
    private suspend fun ensureMoments(): Boolean = momentsLock.withLock {
        if (collectionRepository.exists(BuiltInCollections.MOMENTS)) return false
        collectionRepository.create(name = BuiltInCollections.MOMENTS_NAME, id = BuiltInCollections.MOMENTS)
        emit(AppEvent.CollectionChanged(BuiltInCollections.MOMENTS, CollectionChange.Created))
        true
    }

    /** Saves a part. No collection means Moments. No video or start means what is playing, now. */
    private suspend fun addPart(action: Action.CollectionAddPart): ActionResult {
        val playing = playbackController.playback.value
        val videoId = action.videoId?.takeIf { it.isNotBlank() }
            ?: playing.videoId?.takeIf { it.isNotBlank() }
            ?: return reject(RejectCodes.INVALID_ARGUMENT, "no video is playing; pass videoId")
        val startMs = action.startMs
            ?: playing.positionMs.takeIf { playing.videoId == videoId }
            ?: return reject(RejectCodes.INVALID_ARGUMENT, "pass startMs")
        val endMs = action.endMs
        if (endMs != null && endMs <= startMs) {
            return reject(RejectCodes.INVALID_ARGUMENT, "endMs must be after startMs")
        }
        val collectionId = action.collectionId?.takeIf { it.isNotBlank() } ?: BuiltInCollections.MOMENTS
        if (collectionId == BuiltInCollections.MOMENTS) ensureMoments()
        if (!collectionRepository.exists(collectionId)) {
            return reject(RejectCodes.NOT_FOUND, "No collection '$collectionId'")
        }
        val title = partTitle(videoId, startMs, action.title)
        val itemId = "$videoId@$startMs"
        if (!collectionRepository.addPart(collectionId, videoId, startMs, endMs, title)) {
            return reject(RejectCodes.ALREADY_DONE, "This part is already in this collection")
        }
        if (storedVideo(videoId) == null) {
            remote.seenVideo(videoId)?.let { videoRepository.upsert(it) } ?: lookUp(videoId)
        }
        emit(AppEvent.CollectionChanged(collectionId, CollectionChange.ItemAdded, videoId, itemId))
        if (endMs != null) {
            partProgress.catchUp(SavedPart(collectionId, null, itemId, videoId, startMs, endMs, null))
        } else {
            // Best effort: saving already succeeded, even when no screen is up to show Undo.
            publish(
                UiCommand.ShowMessage(
                    "Saved this moment",
                    actionLabel = "Undo",
                    action = Action.CollectionRemoveItem(collectionId, videoId, itemId),
                ),
            )
        }
        return ActionResult.Ok()
    }

    /** Puts the channels in the folder. A followed channel needs only its id. */
    private suspend fun addChannels(collectionId: String, channels: List<ChannelSpec>): ActionResult {
        if (!collectionRepository.exists(collectionId)) return reject(RejectCodes.NOT_FOUND, "No collection '$collectionId'")
        if (collectionId in BuiltInCollections.VIDEOS_ONLY) {
            return reject(RejectCodes.INVALID_ARGUMENT, "This collection is for videos")
        }
        if (channels.isEmpty() || channels.any { it.id.isBlank() }) {
            return reject(RejectCodes.INVALID_ARGUMENT, "channels need an id")
        }
        val followed = subscriptionRepository.subscriptions.first().associateBy { it.channelId }
        val known = channels.map { spec ->
            val subscription = followed[spec.id]
            val url = subscription?.url ?: spec.url?.takeIf { it.isNotBlank() }
            val name = subscription?.name ?: spec.name?.takeIf { it.isNotBlank() }
            if (url == null ||
                name == null
            ) {
                return reject(RejectCodes.INVALID_ARGUMENT, "'${spec.id}' is not followed: url and name are required")
            }
            ChannelSummary(id = spec.id, url = url, name = name, avatarUrl = subscription?.avatarUrl ?: spec.avatarUrl)
        }
        if (known.count { collectionRepository.addChannel(collectionId, it) } == 0) {
            return reject(RejectCodes.ALREADY_DONE, "Already in this collection")
        }
        emit(AppEvent.CollectionChanged(collectionId, CollectionChange.ChannelAdded))
        return ActionResult.Ok()
    }

    /** Saves each part. One already saved is skipped. The first other failure is returned. */
    private suspend fun addParts(action: Action.CollectionAddParts): ActionResult {
        if (action.collectionId.isBlank() || action.parts.isEmpty()) {
            return reject(RejectCodes.INVALID_ARGUMENT, "collectionId and parts are required")
        }
        var added = 0
        for (part in action.parts) {
            if (part.videoId.isBlank()) return reject(RejectCodes.INVALID_ARGUMENT, "videoId is required")
            val result = addPart(
                Action.CollectionAddPart(action.collectionId, part.videoId, part.startMs, part.endMs, part.title),
            )
            when {
                result is ActionResult.Ok -> added++
                result is ActionResult.Rejected && result.code == RejectCodes.ALREADY_DONE -> Unit
                else -> return result
            }
        }
        return if (added == 0) {
            reject(RejectCodes.ALREADY_DONE, "These parts are already in this collection")
        } else {
            ActionResult.Ok()
        }
    }

    /** The next whole video, or the item after [Action.PlayNextInCollection.afterItemId]. */
    private suspend fun playNext(action: Action.PlayNextInCollection): ActionResult {
        val current = playbackController.playback.value.videoId
        if (queueOwnsNext(current)) return reject(RejectCodes.NO_NEXT, QUEUE_PLAYS_NEXT)
        if (sleepHolds(current)) return reject(RejectCodes.NO_NEXT, SLEEPS_AFTER_THIS)
        val after = action.afterItemId
        if (after == null) {
            val next = nextInCollection(action.collectionId, current) ?: return reject(RejectCodes.NO_NEXT, "end of collection")
            playbackController.play(next)
            return ActionResult.Ok()
        }
        val currentItem = collectionRepository.findEntry(action.collectionId, after)
            ?: return reject(RejectCodes.NOT_FOUND, "The video is not in this collection")
        if (currentItem.videoId != current) return reject(RejectCodes.NO_NEXT, "that video is no longer playing")
        val next = collectionRepository.itemAfter(action.collectionId, after)
            ?: return reject(RejectCodes.NO_NEXT, "end of collection")
        // "Sleep at the end of this video" means this video: a lesson ending in it may not leave it.
        if (next.videoId != current && sleepTimer.shouldStopAtEnd()) return reject(RejectCodes.NO_NEXT, SLEEPS_AFTER_THIS)
        val start = next.startMs
        val position = playbackController.playback.value.positionMs
        if (next.videoId == current && start != null && abs(start - position) <= PART_FOLLOW_MS) {
            return ActionResult.Ok()
        }
        if (next.videoId == current && start != null) {
            // The same video is loaded: starting it again would reset its speed, quality and audio track.
            playbackController.seekTo(start)
            playbackController.play()
        } else {
            playbackController.play(next.videoId, startPositionMs = start, endMs = next.endMs)
        }
        return ActionResult.Ok()
    }

    private suspend fun markDone(action: Action.PartMarkDone): ActionResult {
        if (action.collectionId.isBlank() || action.itemId.isBlank()) {
            return reject(RejectCodes.INVALID_ARGUMENT, "collectionId and itemId are required")
        }
        val item = collectionRepository.findEntry(action.collectionId, action.itemId)
            ?: return reject(RejectCodes.NOT_FOUND, "The video is not in this collection")
        if (item.startMs == null) return reject(RejectCodes.INVALID_ARGUMENT, "that item is a whole video")
        partProgress.mark(item, action.done)
        return ActionResult.Ok()
    }

    /** The chapter covering [startMs] when this video is already loaded, otherwise "At 12:34". */
    private fun partTitle(videoId: String, startMs: Long, given: String?): String {
        given?.takeIf { it.isNotBlank() }?.let { return it }
        val chapters = playbackController.currentDetails
            ?.takeIf { it.video.id == videoId }
            ?.chapters
            .orEmpty()
        if (chapters.size >= 2) {
            chapters.indexOfLast { it.startMs <= startMs }
                .takeIf { it >= 0 }
                ?.let { chapters[it].title.takeIf { title -> title.isNotBlank() } }
                ?.let { return it }
        }
        return partClock(startMs)
    }

    /**
     * The video "Sleep at the end of this video" stopped at, and when. Its last lesson finishes at the
     * same moment, and the workflow that plays the next one runs just after the timer is spent.
     */
    @Volatile private var sleptAt: Pair<String, Long>? = null

    private fun sleepHolds(current: String?): Boolean {
        if (current == null || !playbackController.playback.value.isEnded) return false
        if (sleepTimer.shouldStopAtEnd()) return true
        val (videoId, at) = sleptAt ?: return false
        return videoId == current && System.currentTimeMillis() - at < SLEEP_HOLD_MS
    }

    /** The queue is the only play order there is, so a shuffled collection goes through it. */
    private suspend fun shuffle(collectionId: String): ActionResult {
        if (!collectionRepository.exists(collectionId)) return reject(RejectCodes.NOT_FOUND, "Collection not found: $collectionId")
        if (queueOwnsNext(playbackController.playback.value.videoId)) return reject(RejectCodes.NO_NEXT, QUEUE_PLAYS_NEXT)
        val query = Query(Sources.COLLECTION, params = mapOf("collectionId" to collectionId), limit = SHUFFLE_LIMIT)
        val state = localQuery.observe(query).first { it !is QueryState.Loading }
        val rows = (state as? QueryState.Data)?.rows.orEmpty().filterIsInstance<Row.Video>()
        val videos = rows.filter { it.part == null }.shuffled()
        val first = when {
            videos.isNotEmpty() -> videos.first()
            rows.isNotEmpty() -> return reject(RejectCodes.NO_NEXT, "this collection only has parts of videos")
            else -> return reject(RejectCodes.NO_NEXT, "the collection is empty")
        }
        // Shuffling again gives a new order; videos of other origins stay, in front.
        queue.remove(first.id)
        queue.putLast(
            videos.drop(1).map { it.toVideoItem() },
        )
        playbackController.play(first.id)
        return ActionResult.Ok()
    }

    /** "Play all": [videos] after the first play next, before anything queued earlier. The caller opens the first. */
    fun queueAfterFirst(videos: List<VideoItem>) {
        val first = videos.firstOrNull() ?: return
        remote.rememberVideos(videos)
        queue.remove(first.id)
        queue.putFirst(videos.drop(1).filter { it.id != first.id })
    }

    /**
     * Keeps a YouTube playlist as a collection of the same name, in its order. Saving it again adds
     * the videos that are new in it. The collection's id comes from the playlist, so there is one.
     */
    suspend fun savePlaylist(playlistId: String, title: String, videos: List<VideoItem>): ActionResult {
        if (videos.isEmpty()) return reject(RejectCodes.INVALID_ARGUMENT, "the playlist has no videos")
        val id = "playlist-$playlistId"
        val known = collectionRepository.exists(id)
        if (!known) collectionRepository.create(name = title, id = id)
        // Only what is missing: adding a video again would move it and lose its fields.
        val present = collectionRepository.containedVideoIds(id, videos.map { it.id })
        val missing = videos.distinctBy { it.id }.filter { it.id !in present }
        missing.forEach { video ->
            videoRepository.upsert(video)
            collectionRepository.addItem(id, video.id)
        }
        val added = missing.size
        if (!known) emit(AppEvent.CollectionChanged(id, CollectionChange.Created))
        val text = when {
            !known -> "Saved to your Library: $title"
            added > 0 -> "Added $added new ${if (added == 1) "video" else "videos"} to $title"
            else -> "$title is already in your Library"
        }
        publish(UiCommand.ShowMessage(text))
        return ActionResult.Ok(createdId = id)
    }

    /** A confirmation the user may miss in the background; the action itself already succeeded. */
    private fun publishQuietly(command: UiCommand): ActionResult {
        publish(command)
        return ActionResult.Ok()
    }

    /** Plays a queued video, resuming where the user left it. */
    // Resumes where the video was left: the controller reads the saved position.
    private suspend fun playQueued(videoId: String) = playbackController.play(videoId)

    private fun publish(command: UiCommand): ActionResult {
        if (_commands.subscriptionCount.value == 0) {
            return reject(RejectCodes.NOT_FOREGROUND, "The app is not in the foreground")
        }
        return if (_commands.tryEmit(command)) {
            ActionResult.Ok()
        } else {
            reject(RejectCodes.FAILED, "The command buffer is full")
        }
    }

    private fun reject(code: String, message: String) = ActionResult.Rejected(code, message)

    private fun emit(event: AppEvent) {
        _events.tryEmit(event)
    }

    /** The shell reports which screen became visible; used by workflows in P5. */
    fun onScreenOpened(screenId: String) {
        if (screenId.isNotBlank()) emit(AppEvent.ScreenOpened(screenId))
    }

    /** The app reports the phone's screen going off or on; it matters only to what is playing. */
    fun onScreenPower(on: Boolean) {
        val info = playbackController.playback.value
        val videoId = info.videoId?.takeIf { it.isNotBlank() && (info.isPlaying || info.isBuffering) } ?: return
        emit(if (on) AppEvent.ScreenOn(videoId) else AppEvent.ScreenOff(videoId))
    }

    override suspend fun videoMatches(videoId: String, match: RuleMatch): Boolean {
        val details = playbackController.currentDetails?.takeIf { it.video.id == videoId }
        val item = details?.video ?: remote.seenVideo(videoId) ?: videoRepository.find(videoId) ?: return false
        val known = relatedCache.get(listOf(videoId), Long.MAX_VALUE)[videoId]
        return FeedRules.matches(
            match = match,
            item = item,
            topic = known?.topic ?: known?.category ?: details?.category,
            found = false,
            channels = match.channelSet?.let { live.channels(it).first() },
            now = System.currentTimeMillis(),
        )
    }

    private fun validationProblem(query: Query): String? = QueryValidator.validate(query, catalog).firstOrNull()
        ?.let { "${it.code} on ${it.field}: ${it.message}" }

    private suspend fun observePlayback() {
        var lastVideoId: String? = null
        var lastWasPlaying = false
        var completedFor: String? = null
        // The video being played, once it is watched far enough to count as finished when it is left.
        var watched: String? = null
        // How the video being played stands, to tell a skip when it is left.
        var playing: PlaybackInfo? = null
        var furthestMs = 0L
        val thresholdsFired = mutableSetOf<Int>()

        var lastSavedVideoId: String? = null
        var lastSavedPosition = 0L
        var lastSaveTick = 0L

        playbackController.playback.collect { info ->
            val videoId = info.videoId?.takeIf { it.isNotBlank() }
            if (videoId == null) {
                lastVideoId?.let { partProgress.onLeft(it) }
            } else {
                partProgress.onSample(info, playbackController.takeCountedSkips())
            }
            watched?.takeIf { it != videoId }?.let { left ->
                watched = null
                emitFinished(left)
            }
            playing?.takeIf { it.videoId != videoId }?.let { left ->
                playing = null
                if (completedFor != left.videoId && Skips.isSkip(furthestMs, left.durationMs)) emitSkipped(left)
            }
            if (videoId == null) {
                lastVideoId = null
                lastWasPlaying = false
                return@collect
            }

            if (videoId != lastVideoId) {
                lastVideoId = videoId
                thresholdsFired.clear()
                // A resume at 80 % must not re-announce 25/50/75 as newly crossed.
                if (info.durationMs > 0) {
                    val initialPercent = (info.positionMs * 100 / info.durationMs).toInt()
                    thresholdsFired.addAll(PROGRESS_THRESHOLDS.filter { initialPercent >= it })
                }
                completedFor = null
                emit(AppEvent.PlaybackStarted(videoId, info.title))
            }

            // Loading is not watching: a video that never started was not skipped.
            if (info.durationMs > 0 && (playing != null || info.isPlaying)) {
                furthestMs = maxOf(furthestMs.takeIf { playing != null } ?: 0L, info.positionMs)
                playing = info
            }

            // Replaying the same video (or seeking back to the start) starts a new pass.
            if (!info.isEnded && info.positionMs < 1_000) {
                completedFor = null
                watched = null
                thresholdsFired.clear()
            }

            if (lastWasPlaying && !info.isPlaying && !info.isBuffering && !info.isEnded) {
                emit(AppEvent.PlaybackPaused(videoId))
            }
            lastWasPlaying = info.isPlaying

            if (info.durationMs > 0) {
                val percent = (info.positionMs * 100 / info.durationMs).toInt()
                if (percent >= FINISHED_PERCENT && completedFor != videoId) watched = videoId
                PROGRESS_THRESHOLDS.forEach { threshold ->
                    if (percent >= threshold && thresholdsFired.add(threshold)) {
                        emit(AppEvent.PlaybackProgress(videoId, threshold))
                    }
                }
            }

            recordHistory(info, videoId, lastSavedVideoId, lastSavedPosition, lastSaveTick)
                .let { saved ->
                    if (saved != null) {
                        lastSavedVideoId = saved.first
                        lastSavedPosition = saved.second
                        lastSaveTick = saved.third
                    }
                }

            prepareNext(info, videoId)

            // Emit after the history write so a completion workflow can act on a stored row.
            if (info.isEnded && completedFor != videoId) {
                completedFor = videoId
                watched = null
                // "Sleep at the end of this video": no queue, no autoplay, no completion workflow.
                if (sleepTimer.shouldStopAtEnd()) {
                    sleptAt = videoId to System.currentTimeMillis()
                    sleepTimer.endOfItemReached()
                    playbackController.pause()
                    emitFinished(videoId)
                    return@collect
                }
                // The queue goes first, whatever the autoplay setting: the user picked these.
                val queued = queue.poll()
                queueAdvance = queued?.let { videoId to it.id }
                if (queued != null) {
                    try {
                        playQueued(queued.id)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // A queued video that fails to resolve is dropped; the player shows the error.
                    }
                }
                val collection = runCatching { collectionRepository.firstForVideo(videoId) }.getOrNull()
                nextAfterEnd = collection?.let { NextAfterEnd(it.id, videoId, collectionRepository.nextVideoId(it.id, videoId)) }
                emit(AppEvent.PlaybackCompleted(videoId, collection?.id, collection?.type))
                emit(AppEvent.VideoFinished(videoId, collection?.id, collection?.type))
            }
        }
    }

    /** The video and queue head the next video was last looked up for. */
    private var preparedFor: Pair<String, String?>? = null

    /**
     * Near the end, has what surely plays next fetched, so it begins at once: the head of the queue,
     * or with autoplay on the next video of the collection. Nothing is fetched on a guess.
     */
    private suspend fun prepareNext(info: PlaybackInfo, videoId: String) {
        if (!info.isPlaying || info.durationMs <= 0 || info.isLooping) return
        if (info.durationMs - info.positionMs > PREPARE_NEXT_MS * info.speed) return
        val queued = queue.items.value.firstOrNull()?.id
        if (preparedFor == videoId to queued || sleepTimer.shouldStopAtEnd()) return
        preparedFor = videoId to queued
        val next = queued ?: if (settingsRepository.settings.first().autoplayNext) {
            runCatching {
                collectionRepository.firstForVideo(videoId)?.let { collectionRepository.nextVideoId(it.id, videoId) }
            }.getOrNull()
        } else {
            null
        }
        if (next != null && next != videoId) playbackController.prepareNext(next)
    }

    private suspend fun emitSkipped(left: PlaybackInfo) {
        // The count comes from history, so while history is paused there is nothing honest to say.
        if (settingsRepository.settings.first().pauseHistory) return
        val videoId = left.videoId ?: return
        val others = Skips.others(historyRepository.history.first(), videoId, left.channelName, System.currentTimeMillis())
        emit(AppEvent.VideoSkipped(videoId, left.channelId, left.channelName, others + 1))
    }

    private suspend fun emitFinished(videoId: String) {
        val collection = runCatching { collectionRepository.firstForVideo(videoId) }.getOrNull()
        emit(AppEvent.VideoFinished(videoId, collection?.id, collection?.type))
    }

    /** What followed [videoId] in the collection when it ended: a workflow may take the video out before autoplay asks. */
    private class NextAfterEnd(val collectionId: String, val videoId: String, val next: String?)

    @Volatile private var nextAfterEnd: NextAfterEnd? = null

    private suspend fun nextInCollection(collectionId: String, current: String?): String? {
        val ended = nextAfterEnd?.takeIf { it.collectionId == collectionId && it.videoId == current }
        if (ended != null && !collectionRepository.containsItem(collectionId, ended.videoId)) {
            return ended.next?.takeIf { collectionRepository.containsItem(collectionId, it) }
        }
        return collectionRepository.nextVideoId(collectionId, current)
    }

    private suspend fun recordHistory(
        info: PlaybackInfo,
        videoId: String,
        lastSavedVideoId: String?,
        lastSavedPosition: Long,
        lastSaveTick: Long,
    ): Triple<String, Long, Long>? {
        // "Pause watch history": no new rows and no new resume points until it is turned back on.
        if (settingsRepository.settings.first().pauseHistory) return null
        if (info.positionMs < 1_000 && !info.isEnded) return null
        // While a video loads, the position is not yet the resume point; saving it would lose it.
        if (info.isBuffering && !info.isEnded) return null

        val now = System.currentTimeMillis()
        val changedVideo = videoId != lastSavedVideoId
        if (info.isLive) {
            // It belongs in history, but its position moves with the broadcast: nothing to resume.
            if (!changedVideo || !info.isPlaying) return null
            historyRepository.record(info.toVideoItem(), positionMs = 0L, durationMs = 0L)
            return Triple(videoId, 0L, now)
        }
        val movedEnough = abs(info.positionMs - lastSavedPosition) >= SAVE_EVERY_MS
        val pausedElsewhere = !info.isPlaying && !info.isBuffering &&
            info.positionMs != lastSavedPosition
        if (!(changedVideo || movedEnough || pausedElsewhere || info.isEnded)) return null
        // Completion always persists, even when the previous save was less than 500 ms ago.
        if (!info.isEnded && now - lastSaveTick < 500) return null

        historyRepository.record(
            video = info.toVideoItem(),
            positionMs = info.positionMs,
            durationMs = info.durationMs,
            completed = info.isEnded,
        )
        return Triple(videoId, info.positionMs, now)
    }

    private fun PlaybackInfo.toVideoItem(): VideoItem = VideoItem(
        id = requireNotNull(videoId),
        url = "https://www.youtube.com/watch?v=$videoId",
        title = title ?: "Video",
        channelId = channelId,
        channelName = channelName,
        thumbnailUrl = thumbnailUrl,
        durationSec = (durationMs / 1000).takeIf { !isLive },
        isShort = isShort,
        isLive = isLive,
    )

    private companion object {
        val PROGRESS_THRESHOLDS = listOf(25, 50, 75, 90)

        /** As far as history needs to mark a video watched. */
        const val FINISHED_PERCENT = 90
        const val QUEUE_PLAYS_NEXT = "the queue plays next"
        const val SLEEPS_AFTER_THIS = "playback sleeps at the end of this video"
        const val SHUFFLE_LIMIT = 500

        /** How long workflows of the video that ended are held back. A tap later plays as usual. */
        const val SLEEP_HOLD_MS = 5_000L

        /** The next video is fetched this long before the end of the current one. */
        const val PREPARE_NEXT_MS = 25_000L

        /** The newest likes For you looks at; older ones have faded anyway. */
        const val LIKES_FOR_TASTE = 100

        /** While playing, progress is saved this often; pauses and switches save the exact spot. */
        const val SAVE_EVERY_MS = 2_000L
    }
}

/** "At 12:34", or with hours when the moment is past an hour. */
internal fun partClock(startMs: Long): String {
    val total = (startMs.coerceAtLeast(0) / 1000).toInt()
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        "At %d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "At %d:%02d".format(minutes, seconds)
    }
}
