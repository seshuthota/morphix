package com.morphix.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.CommentItem
import com.morphix.core.model.PagedResult
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoPreviews
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.youtube.DeArrowBranding
import com.morphix.data.youtube.DeArrowClient
import com.morphix.data.youtube.VideoSource
import com.morphix.media.PlaybackController
import com.morphix.media.VideoDownloads
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Stable section ids; the future config engine reorders this list. */
enum class VideoSectionId(val id: String) {
    Player("player"),
    VideoInfo("video_info"),
    Description("description"),
    Chapters("chapters"),
    Comments("comments"),
    Related("related"),
}

data class RepliesUiState(
    val items: List<CommentItem> = emptyList(),
    val expanded: Boolean = false,
    val isLoading: Boolean = false,
    val hasMore: Boolean = false,
    val error: SourceError? = null,
)

data class VideoUiState(
    val sections: List<VideoSectionId> = listOf(
        VideoSectionId.Player,
        VideoSectionId.VideoInfo,
        VideoSectionId.Description,
        VideoSectionId.Comments,
        VideoSectionId.Related,
    ),
    val videoId: String = "",
    val details: StreamDetails? = null,
    val isLoading: Boolean = true,
    val error: SourceError? = null,
    val isSubscribed: Boolean = false,
    val descriptionExpanded: Boolean = false,
    val comments: List<CommentItem> = emptyList(),
    val commentsLoading: Boolean = false,
    val commentsHasMore: Boolean = false,
    val commentsError: SourceError? = null,
    val expandedComments: Set<String> = emptySet(),
    val replies: Map<String, RepliesUiState> = emptyMap(),
    val playback: PlaybackInfo = PlaybackInfo(),
    /** The card's title and thumbnail, shown while [details] load. */
    val preview: VideoPreviews.Preview? = null,
    /** Chapter starts that are done, from played stretches or a hand tick. */
    val doneChapterStarts: Set<Long> = emptySet(),
)

@HiltViewModel
class VideoViewModel @Inject constructor(
    private val videoSource: VideoSource,
    private val subscriptionRepository: SubscriptionRepository,
    private val playbackController: PlaybackController,
    private val playbackQueue: com.morphix.media.PlaybackQueue,
    private val sleepTimer: com.morphix.media.SleepTimer,
    private val diagnostics: com.morphix.media.PlaybackDiagnostics,
    private val downloads: VideoDownloads,
    private val deArrow: DeArrowClient,
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    private val collectionRepository: CollectionRepository,
) : ViewModel() {

    /** The recent playback failures, for the error card's Copy log. */
    fun playbackLog(): String = diagnostics.asText()

    /** The app-wide sleep timer, so it keeps running after this screen is closed. */
    val sleep: kotlinx.coroutines.flow.StateFlow<com.morphix.media.SleepTimer.State> = sleepTimer.state

    fun startSleep(minutes: Int) = sleepTimer.start(minutes)

    fun startCloseAppSleep(minutes: Int) = sleepTimer.startCloseApp(minutes)

    fun startSleepAtEndOfVideo() = sleepTimer.startEndOfItem()

    fun cancelSleep() = sleepTimer.cancel()

    fun setAudioOnly(enabled: Boolean) {
        viewModelScope.launch { playbackController.setAudioOnly(enabled) }
    }

    fun toggleDownload() = playbackController.toggleDownload()

    /** "Play next" / "Add to queue" picks; they play before autoplay when the video ends. */
    val queue: StateFlow<List<com.morphix.core.model.VideoItem>> = playbackQueue.items

    fun removeFromQueue(videoId: String) = playbackQueue.remove(videoId)

    fun clearQueue() = playbackQueue.clear()

    fun moveInQueue(videoId: String, toIndex: Int) = playbackQueue.move(videoId, toIndex)

    private data class DetailsState(
        val details: StreamDetails? = null,
        /** Community branding is a display overlay; [details] keeps the real title for history. */
        val branding: DeArrowBranding? = null,
        val isLoading: Boolean = true,
        val error: SourceError? = null,
        val preview: VideoPreviews.Preview? = null,
    )

    private data class CommentsState(
        val items: List<CommentItem> = emptyList(),
        val isLoading: Boolean = false,
        val hasMore: Boolean = false,
        val hasLoaded: Boolean = false,
        val error: SourceError? = null,
    )

    private val detailsState = MutableStateFlow(DetailsState())
    private val commentsState = MutableStateFlow(CommentsState())
    private val subscribed = MutableStateFlow(false)
    private val descriptionExpanded = MutableStateFlow(false)
    private val expandedComments = MutableStateFlow<Set<String>>(emptySet())
    private val replies = MutableStateFlow<Map<String, RepliesUiState>>(emptyMap())

    private var videoId: String = ""
    private val shownVideoId = MutableStateFlow("")

    /** The last explicit start acted on, so it is applied once. */
    private var handledStart: Pair<String, Long>? = null
    private var commentsPage: PagedResult<CommentItem>? = null
    private var subscriptionJob: Job? = null

    /** The course the video shown is a lesson of, or null. */
    val lessonPath: StateFlow<com.morphix.data.local.LessonPath?> = shownVideoId
        .flatMapLatest { if (it.isBlank()) flowOf(null) else collectionRepository.lessonPath(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Marks the lesson shown as done without watching it to the end, or takes that back; [then] runs once it is stored. */
    fun setLessonDone(done: Boolean, then: () -> Unit = {}) {
        val video = detailsState.value.details?.video ?: return
        viewModelScope.launch {
            if (done) {
                historyRepository.record(video, positionMs = 0, durationMs = (video.durationSec ?: 0) * 1_000L, completed = true)
            } else {
                historyRepository.markNotCompleted(video.id)
            }
            then()
        }
    }

    private val doneChapterStarts = shownVideoId.flatMapLatest { id ->
        if (id.isBlank()) {
            flowOf(emptySet())
        } else {
            combine(
                historyRepository.observeSpans(id),
                collectionRepository.observeDonePartStarts(id),
                detailsState,
            ) { spans, hand, details ->
                val current = details.details?.takeIf { it.video.id == id }
                doneChapterStarts(
                    chapters = current?.chapters.orEmpty(),
                    spans = spans,
                    durationMs = current?.video?.durationSec?.times(1_000L),
                    handDone = hand.toSet(),
                )
            }
        }
    }

    val uiState: StateFlow<VideoUiState> = combine(
        detailsState,
        commentsState,
        playbackController.playback,
        subscribed,
        combine(descriptionExpanded, expandedComments, replies, doneChapterStarts) { expanded, comments, replies, done ->
            Extra(expanded, comments, replies, done)
        },
    ) { details, comments, playback, isSubscribed, extra ->
        VideoUiState(
            videoId = videoId,
            details = details.details?.withBranding(details.branding),
            isLoading = details.isLoading,
            error = details.error,
            preview = details.preview,
            isSubscribed = isSubscribed,
            descriptionExpanded = extra.expanded,
            comments = comments.items,
            commentsLoading = comments.isLoading,
            commentsHasMore = comments.hasMore,
            commentsError = comments.error,
            expandedComments = extra.comments,
            replies = extra.replies,
            playback = playback,
            doneChapterStarts = extra.done,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VideoUiState())

    private data class Extra(
        val expanded: Boolean,
        val comments: Set<String>,
        val replies: Map<String, RepliesUiState>,
        val done: Set<Long>,
    )

    /** The service's player, for rendering the surface. Owned by the media module. */
    val player = playbackController.player

    /** [withComments] false leaves them until [showComments]: Shorts are swiped past too fast to ask for each. */
    fun load(newVideoId: String, requestedStartMs: Long? = null, endMs: Long? = null, withComments: Boolean = true) {
        // A link's own start time is an instruction, even when this video is already playing (in
        // the mini player or on this page): go there instead of carrying on. Zero is the
        // beginning. It is acted on once per page, so a recomposition does not pull the user back.
        val open = openAt(newVideoId, requestedStartMs, endMs, handledStart)
        open?.let { handledStart = newVideoId to it.startMs }
        val playingThis = playbackController.playback.value.videoId == newVideoId
        if (open != null && playingThis) {
            playbackController.goTo(open)
        }
        val loaded = detailsState.value.details
        if (newVideoId == videoId && loaded != null) {
            // Back to this page after another video played (related, queue, autoplay): the page
            // and the player must show the same video, so this one resumes where it was left.
            if (!playingThis) {
                viewModelScope.launch {
                    playbackController.play(
                        videoId = newVideoId,
                        startPositionMs = open?.startMs,
                        endMs = open?.endMs,
                        details = loaded,
                    )
                }
            }
            return
        }
        videoId = newVideoId
        shownVideoId.value = newVideoId
        commentsState.value = CommentsState()
        commentsPage = null
        expandedComments.value = emptySet()
        replies.value = emptyMap()
        subscriptionJob?.cancel()
        // Comments are independent of stream extraction, so they start at once.
        if (withComments) loadComments(newVideoId)

        // Reopened from the mini player: the player already holds this video's details.
        val playing = playbackController.currentDetails
            ?.takeIf { it.video.id == newVideoId && playbackController.playback.value.videoId == newVideoId }
        if (playing != null) {
            showDetails(newVideoId, playing)
            return
        }
        playbackController.expect(newVideoId)
        // Until the details arrive the page shows the card's thumbnail and title, not a blank.
        detailsState.value = DetailsState(isLoading = true, preview = VideoPreviews.get(newVideoId))

        detailsJob = viewModelScope.launch {
            // A link's own start time wins, including 0. Null resumes where the video was left.
            val resumePosition = open?.startMs
            val started = android.os.SystemClock.elapsedRealtime()
            runCatching { videoSource.streamDetails(newVideoId) }
                // A saved video plays without extraction: its metadata and tracks are on disk.
                .recoverCatching { error -> downloads.offlineDetails(newVideoId) ?: throw error }
                .onSuccess { details ->
                    android.util.Log.i(TAG, "$newVideoId: details in ${android.os.SystemClock.elapsedRealtime() - started} ms")
                    if (videoId != newVideoId) return@onSuccess
                    showDetails(newVideoId, details)
                    if (playbackController.playback.value.videoId != newVideoId) {
                        playbackController.play(
                            videoId = newVideoId,
                            startPositionMs = resumePosition,
                            endMs = open?.endMs,
                            details = details,
                        )
                    }
                }
                .onFailure { error ->
                    // The page was left, or shows another video by now.
                    if (error is CancellationException) throw error
                    if (videoId != newVideoId) return@onFailure
                    // The error page has no player on it, so what played before must not go on
                    // unseen. Paused, it waits in the mini player.
                    playbackController.pause()
                    detailsState.value = DetailsState(
                        isLoading = false,
                        error = (error as? SourceException)?.error
                            ?: SourceError.Unknown(error.message),
                    )
                }
        }
    }

    private fun showDetails(forVideoId: String, details: StreamDetails) {
        detailsState.value = DetailsState(details = details, isLoading = false)
        VideoPreviews.rememberVideos(details.related)
        details.video.channelId?.let { channelId ->
            subscriptionJob = viewModelScope.launch {
                subscriptionRepository.isSubscribed(channelId).collect {
                    subscribed.value = it
                }
            }
        }
        viewModelScope.launch {
            if (!settingsRepository.settings.first().deArrow) return@launch
            val branding = deArrow.branding(forVideoId) ?: return@launch
            if (videoId != forVideoId) return@launch
            detailsState.update { it.copy(branding = branding) }
        }
    }

    private fun loadComments(forVideoId: String) {
        if (forVideoId != videoId) return
        commentsState.value = CommentsState(isLoading = true)
        viewModelScope.launch {
            runCatching { videoSource.comments(forVideoId) }
                .onSuccess { page ->
                    // Another video is shown by now; these are not its comments.
                    if (forVideoId != videoId) return@onSuccess
                    commentsPage = page
                    commentsState.value = CommentsState(
                        items = page.items,
                        hasMore = page.hasMore,
                        hasLoaded = true,
                    )
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    if (forVideoId != videoId) return@onFailure
                    commentsState.value = CommentsState(
                        isLoading = false,
                        hasLoaded = true,
                        error = (error as? SourceException)?.error
                            ?: SourceError.Unknown(error.message),
                    )
                }
        }
    }

    fun loadMoreComments() {
        val page = commentsPage ?: return
        if (!page.hasMore || commentsState.value.isLoading) return
        commentsState.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            runCatching { page.nextPage() }
                .onSuccess { next ->
                    commentsPage = next
                    commentsState.update {
                        it.copy(
                            items = it.items + next.items,
                            hasMore = next.hasMore,
                            isLoading = false,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    commentsState.update {
                        it.copy(
                            isLoading = false,
                            error = (error as? SourceException)?.error
                                ?: SourceError.Unknown(error.message),
                        )
                    }
                }
        }
    }

    private var detailsJob: Job? = null

    /** The Shorts shown on this page. */
    private val shorts = mutableSetOf<String>()

    /**
     * Shows a Short. The one before it goes quiet at once, not when this one is ready, and it starts
     * from its beginning each time it is swiped to.
     */
    fun loadShort(id: String) {
        if (playbackController.playback.value.videoId != id) playbackController.pause()
        // One that was swiped past before it was ready is not wanted any more.
        if (id != videoId) detailsJob?.cancel()
        shorts += id
        load(id, requestedStartMs = 0, withComments = false)
    }

    fun prepareNext(id: String) = playbackController.prepareNext(id)

    /**
     * The Shorts page is gone. A Short does not go on in the mini player; a video that plays by now
     * was opened from here and is left alone, except that it must not repeat.
     */
    fun leaveShorts() {
        detailsJob?.cancel()
        playbackController.setLooping(false)
        if (playbackController.playback.value.videoId in shorts) playbackController.stop()
    }

    fun showComments() {
        if (!commentsState.value.hasLoaded && !commentsState.value.isLoading) loadComments(videoId)
    }

    fun retryComments() = loadComments(videoId)

    fun toggleDescription() = descriptionExpanded.update { !it }

    fun toggleCommentExpanded(commentId: String) {
        expandedComments.update { current ->
            if (commentId in current) current - commentId else current + commentId
        }
    }

    fun toggleReplies(commentId: String) {
        val current = replies.value[commentId] ?: RepliesUiState()
        if (current.expanded) {
            replies.update { it + (commentId to current.copy(expanded = false)) }
            return
        }
        replies.update { it + (commentId to current.copy(expanded = true)) }
        if (current.items.isEmpty() && !current.isLoading) loadRepliesPage(commentId, reset = true)
    }

    fun loadMoreReplies(commentId: String) {
        val current = replies.value[commentId] ?: return
        if (current.isLoading || !current.hasMore) return
        loadRepliesPage(commentId, reset = false)
    }

    private fun loadRepliesPage(commentId: String, reset: Boolean) {
        val current = replies.value[commentId] ?: RepliesUiState(expanded = true)
        replies.update { it + (commentId to current.copy(isLoading = true, error = null)) }
        viewModelScope.launch {
            val result = runCatching {
                if (reset) {
                    videoSource.replies(videoId, commentId)
                } else {
                    repliesPage(commentId)?.nextPage()
                }
            }
            result.fold(
                onSuccess = { page ->
                    if (page == null) {
                        replies.update {
                            it + (commentId to current.copy(isLoading = false, hasMore = false))
                        }
                        return@fold
                    }
                    if (reset) repliesPages[commentId] = page
                    replies.update {
                        val previous = it[commentId] ?: current
                        it + (
                            commentId to previous.copy(
                                items = if (reset) page.items else previous.items + page.items,
                                hasMore = page.hasMore,
                                isLoading = false,
                                expanded = true,
                            )
                            )
                    }
                },
                onFailure = { error ->
                    replies.update {
                        it + (
                            commentId to current.copy(
                                isLoading = false,
                                error = (error as? SourceException)?.error
                                    ?: SourceError.Unknown(error.message),
                            )
                            )
                    }
                },
            )
        }
    }

    private val repliesPages = mutableMapOf<String, PagedResult<CommentItem>>()

    private fun repliesPage(commentId: String): PagedResult<CommentItem>? = repliesPages[commentId]

    fun toggleSubscription() {
        val details = detailsState.value.details ?: return
        val channel = com.morphix.core.model.ChannelSummary(
            id = details.video.channelId ?: details.video.channelUrl ?: return,
            url = details.video.channelUrl ?: return,
            name = details.video.channelName ?: "Channel",
            avatarUrl = details.uploaderAvatarUrl ?: details.video.channelAvatarUrl,
            subscriberCount = details.subscriberCount,
        )
        viewModelScope.launch {
            if (subscribed.value) {
                subscriptionRepository.unsubscribe(channel.id)
            } else {
                subscriptionRepository.subscribe(channel)
            }
        }
    }

    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)

    fun seekToTimestamp(seconds: Int) = playbackController.seekTo(seconds * 1000L)

    fun seekBy(deltaMs: Long) = playbackController.seekBy(deltaMs)

    fun togglePlayPause() = playbackController.togglePlayPause()

    fun setSpeed(speed: Float) = playbackController.setSpeed(speed)

    fun holdSpeed(speed: Float?) = playbackController.holdSpeed(speed)

    fun seekToLive() = playbackController.seekToLive()

    fun setAudioTrack(trackId: String?) {
        viewModelScope.launch { playbackController.setAudioTrack(trackId) }
    }

    fun setQuality(height: Int?) {
        viewModelScope.launch { playbackController.setQuality(height) }
    }

    fun setCaptionsEnabled(enabled: Boolean) {
        viewModelScope.launch { playbackController.setCaptionsEnabled(enabled) }
    }

    fun selectCaption(url: String?) {
        viewModelScope.launch { playbackController.selectCaption(url) }
    }

    fun setLooping(looping: Boolean) = playbackController.setLooping(looping)

    fun retryPlayback() {
        // A failed load can report 0; then the saved position (null) is the right place.
        val position = playbackController.playback.value.positionMs.takeIf { it > 0 }
        viewModelScope.launch {
            playbackController.play(
                videoId = videoId,
                startPositionMs = position,
                details = detailsState.value.details,
            )
        }
    }

    fun retryAll() {
        detailsState.value = DetailsState(isLoading = true)
        load(videoId)
    }
}

/** The community title and artwork shown on screen; the real metadata still reaches history. */
private fun StreamDetails.withBranding(branding: DeArrowBranding?): StreamDetails {
    if (branding == null) return this
    return copy(
        video = video.copy(
            title = branding.title ?: video.title,
            thumbnailUrl = branding.thumbnailUrl ?: video.thumbnailUrl,
        ),
    )
}

private const val TAG = "MorphixVideo"

/** A start the page was asked to open at. Null from [openAt] means resume. */
internal data class OpenAt(val startMs: Long, val endMs: Long?)

/**
 * The start to honour this time. A missing start resumes. The same start on the same video is
 * honoured once, so a recomposition does not jump back to it. Zero is the beginning.
 */
internal fun openAt(videoId: String, startMs: Long?, endMs: Long?, handled: Pair<String, Long>?): OpenAt? {
    if (startMs == null || handled == videoId to startMs) return null
    return OpenAt(startMs, endMs)
}

/**
 * Where to seek when this video is already playing. A position already inside the part stays.
 * A moment, which has no end, always seeks to its start.
 */
internal fun seekTarget(positionMs: Long, open: OpenAt): Long? {
    val end = open.endMs
    if (end != null && positionMs in open.startMs until end) return null
    return open.startMs
}

/** Plays from [open] in the video that is already loaded. A tap on a part plays it, paused or not. */
internal fun PlaybackController.goTo(open: OpenAt) {
    seekTarget(playback.value.positionMs, open)?.let(::seekTo)
    play()
}
