package com.morphix.media

import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
import com.morphix.core.model.DownloadSelection
import com.morphix.core.model.PlaybackFailure
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.SourceException
import com.morphix.core.model.SponsorSegment
import com.morphix.core.model.SponsorSegments
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoQuality
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.SponsorBlockClient
import com.morphix.data.youtube.VideoSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@UnstableApi
@Singleton
class PlaybackControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val videoSource: VideoSource,
    private val links: StreamLinks,
    private val prefetcher: StreamPrefetcher,
    private val settingsRepository: SettingsRepository,
    private val videoRepository: com.morphix.data.local.VideoRepository,
    private val networkMonitor: NetworkMonitor,
    private val diagnostics: PlaybackDiagnostics,
    private val downloads: VideoDownloads,
    private val sponsorBlock: SponsorBlockClient,
    private val segmentModel: SegmentModelStore,
    private val segmentPredictor: SegmentPredictor,
    private val history: com.morphix.data.local.HistoryRepository,
) : PlaybackController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _playback = MutableStateFlow(PlaybackInfo())
    override val playback: StateFlow<PlaybackInfo> = _playback.asStateFlow()

    private val _player = MutableStateFlow<Player?>(null)
    override val player: StateFlow<Player?> = _player.asStateFlow()

    private var controller: MediaController? = null
    private val connectMutex = Mutex()
    private val playMutex = Mutex()

    private var lastDetails: StreamDetails? = null
    override val currentDetails: StreamDetails? get() = lastDetails
    private var lastSelection: StreamSelection? = null
    private var qualityHeightOverride: Int? = null

    /** The audio track picked in the player's menu for the current video; null follows the setting. */
    private var audioTrackOverride: String? = null
    private var audioOnly = false

    /** What holds for the current video only. */
    private var audioOnlyThisVideo = false
    private var speedThisVideo: Float? = null

    /** The stored speed setting as last read; [defaultSpeed] wins over it. */
    private var settingsSpeed = 1f
    private var skipThisVideo: Set<String> = emptySet()

    /** The definition's speed; until the app has read it, the stored setting counts. */
    private var defaultSpeed: Float? = null
    private var captionsEnabled = false

    /** The caption track the user picked; null follows the device language. */
    private var preferredCaption: CaptionChoice? = null

    /** Caps and debounces automatic retries for the current video. */
    private val recovery = PlaybackRecoveryPolicy()
    private var recoveryJob: Job? = null
    private var linkCheckJob: Job? = null

    /** Community segments for the current video and the ones already skipped in this run. */
    private var sponsorSegments: List<SponsorSegment> = emptyList()
    private val skippedSponsors = mutableSetOf<String>()

    /** Segments whose landing spot was already fetched ahead. */
    private val preparedSkips = mutableSetOf<String>()
    private var prepareSkipJob: Job? = null
    private var preparedNext: String? = null
    private val countedSkips = java.util.concurrent.ConcurrentLinkedQueue<Pair<Long, Long>>()
    private var sponsorJob: Job? = null
    private val sponsorCache = java.util.concurrent.ConcurrentHashMap<String, List<SponsorSegment>>()
    private val segmentLookups = com.morphix.data.youtube.InFlightCoalescer<String, List<SponsorSegment>>()

    /** True while the on-device model reads the current video's captions. */
    private var detectingSegments = false

    /** Follows the "Skip automatically" setting while a video plays. */
    private var autoSkipSegments = true
    private var lastError: String? = null
    private var lastFailure: PlaybackFailure? = null

    private val _departures = kotlinx.coroutines.flow.MutableSharedFlow<PlaybackInfo>(extraBufferCapacity = 16)
    override val departures: kotlinx.coroutines.flow.Flow<PlaybackInfo> = _departures

    /** Reports where [player] is in the video [last] describes, just before it is replaced or stopped. */
    private fun departed(last: PlaybackInfo, player: Player) {
        val id = last.videoId ?: return
        if (player.currentMediaItem?.mediaId != id || player.playbackState == Player.STATE_ENDED) return
        _departures.tryEmit(
            last.copy(
                positionMs = player.currentPosition.coerceAtLeast(0),
                isPlaying = false,
                isBuffering = false,
                isEnded = false,
            ),
        )
    }

    init {
        scope.launch { settingsRepository.settings.collect { autoSkipSegments = it.autoSkipSegments } }
        // A video can already be playing when either switch changes or the model download that the
        // switch started finishes. Without these two collectors the change only took effect on the
        // next start(), which made "Find segments on this phone" look broken while watching.
        scope.launch {
            settingsRepository.settings
                .map { it.sponsorBlock to it.detectSegments }
                .distinctUntilChanged()
                .collect { refreshSegments() }
        }
        scope.launch {
            segmentModel.state
                .collect { if (it is SegmentModelState.Ready) refreshSegments() }
        }
        scope.launch {
            while (isActive) {
                val c = controller
                if (c != null) {
                    maybeSkipSponsor(c)
                    prepareSkip(c)
                    updateState(c)
                }
                delay(c?.let(::untilNextLook) ?: LOOK_EVERY_MS)
            }
        }
        scope.launch {
            downloads.videos.collect { items ->
                val id = _playback.value.videoId ?: return@collect
                val saved = items.any { it.metadata.videoId == id && it.state == DownloadState.Completed }
                _playback.update { it.copy(isDownloaded = saved) }
            }
        }
    }

    override suspend fun play(
        videoId: String,
        startPositionMs: Long?,
        audioOnly: Boolean,
        details: com.morphix.core.model.StreamDetails?,
        endMs: Long?,
    ) {
        val start = startPosition(startPositionMs, endMs) { history.getPosition(videoId) }
        playMutex.withLock {
            // Audio-only is a mode: a new video keeps it until the user turns video back on.
            this.audioOnly = audioOnly || (this.audioOnly && !audioOnlyThisVideo)
            audioOnlyThisVideo = false
            speedThisVideo = null
            skipThisVideo = emptySet()
            qualityHeightOverride = null
            audioTrackOverride = null
            recoveryJob?.cancel()
            recovery.reset(videoId)
            start(videoId, start, details)
        }
    }

    /** A video with everything a player needs to start it. */
    private class Prepared(
        val item: MediaItem,
        val selection: StreamSelection,
        /** Segments it would open in, which are skipped before it starts. */
        val opening: List<SponsorSegment>,
        /** The link to check while it plays; null for a downloaded video. */
        val link: String?,
    )

    private suspend fun start(videoId: String, positionMs: Long, preloadedDetails: com.morphix.core.model.StreamDetails? = null) {
        val ready = prepare(videoId, positionMs, preloadedDetails) ?: return
        val live = ready.selection.isLive
        val c = awaitController()
        withContext(Dispatchers.Main.immediate) {
            departed(_playback.value, c)
            countedSkips.clear()
            // The start position travels with the item: the session sets items asynchronously,
            // and a separate seekTo sent before that finishes is lost (playback starts at 0).
            // A live stream starts at the newest part: a spot in it does not stay the same spot.
            if (live) c.setMediaItem(ready.item) else c.setMediaItem(ready.item, countSkips(ready.opening, positionMs.coerceAtLeast(0)))
            c.prepare()
            c.setPlaybackSpeed(if (live) 1f else usualSpeed())
            c.play()
        }
        checkLink(ready.link)
    }

    /** While the first minute plays, make sure the rest will too. */
    private fun checkLink(link: String?) {
        if (link != null) linkCheckJob = scope.launch { links.verify(link) }
    }

    /**
     * What Android's media controls continue after the app was closed: the video watched last that
     * is not finished, from where it was left. Null when there is none or it cannot play. From
     * here on it is the current video, so the app, history and segment skips follow it.
     */
    internal suspend fun resumeLast(): MediaSession.MediaItemsWithStartPosition? = withContext(Dispatchers.Main.immediate) {
        val last = history.continueWatching.first().firstOrNull() ?: return@withContext null
        val position = startPosition(null) { history.getPosition(last.videoId) }
        playMutex.withLock {
            recovery.reset(last.videoId)
            val ready = prepare(last.videoId, position, null) ?: return@withLock null
            countedSkips.clear()
            val from = countSkips(ready.opening, position.coerceAtLeast(0))
            // Not waited for: it connects to the session that is waiting for this answer.
            scope.launch { awaitController().setPlaybackSpeed(usualSpeed()) }
            checkLink(ready.link)
            MediaSession.MediaItemsWithStartPosition(listOf(ready.item), 0, from)
        }
    }

    /** The title and picture of what [resumeLast] would play, without asking YouTube. */
    internal suspend fun lastPlayed(): MediaSession.MediaItemsWithStartPosition? {
        val last = history.continueWatching.first().firstOrNull() ?: return null
        return MediaSession.MediaItemsWithStartPosition(listOf(MediaItemFactory.label(last)), 0, last.positionMs)
    }

    /** Finds out how to play a video and makes it the current one. Null, with the reason shown, when it cannot play. */
    private suspend fun prepare(
        videoId: String,
        positionMs: Long,
        preloadedDetails: com.morphix.core.model.StreamDetails?,
    ): Prepared? {
        linkCheckJob?.cancel()
        lastError = null
        lastFailure = null
        _playback.update { it.copy(isBuffering = true, errorMessage = null, failure = null) }

        val settings = settingsRepository.settings.first()
        val offline = downloads.offlineDetails(videoId)
        val details = try {
            preloadedDetails?.takeIf { it.video.id == videoId }
                ?: offline
                ?: videoSource.streamDetails(videoId)
        } catch (e: SourceException) {
            val failure = PlaybackFailure.from(e.error)
            diagnostics.record(videoId, failure)
            fail(failure)
            return null
        } catch (e: Exception) {
            val failure = PlaybackFailure(PlaybackFailure.Kind.Extraction, e.message)
            diagnostics.record(videoId, failure)
            fail(failure)
            return null
        }
        if (offline == null) links.remember(details)
        // Stream details carry the authoritative duration; feed rows read it from `videos`.
        runCatching { videoRepository.recordDuration(details.video) }

        val selection = selectStreams(details, settings, audioOnly, qualityHeightOverride, audioTrackOverride)
        if (selection.isEmpty) {
            val failure = PlaybackFailure(PlaybackFailure.Kind.NoStreams)
            diagnostics.record(videoId, failure)
            fail(failure)
            return null
        }

        lastDetails = details
        lastSelection = selection
        sponsorJob?.cancel()
        sponsorSegments = if (settings.sponsorBlock) sponsorCache[videoId].orEmpty() else emptyList()
        skippedSponsors.clear()
        preparedSkips.clear()
        prepareSkipJob?.cancel()
        settingsSpeed = settings.defaultSpeed
        detectingSegments = false
        // A restored setting (or a cleared files directory) can have detection on with no files.
        // Only a missing model is fetched here: after a failure the user retries from Settings, so a
        // 58 MB download is not restarted on every video.
        if (settings.detectSegments && segmentModel.state.value is SegmentModelState.Missing) segmentModel.download()
        if (settings.sponsorBlock || settings.detectSegments) {
            sponsorJob = scope.launch { loadSegments(videoId, details, settings) }
        }
        _playback.update {
            it.copy(
                canDownload = DownloadSelection.pick(details, canPlay = DeviceCodecs::canPlay) != null,
                isDownloaded = offline != null,
            )
        }
        val opening = if (selection.isLive) emptyList() else openingSkip(videoId, positionMs, settings)
        val item = MediaItemFactory.create(details, selection, captionsEnabled, preferredCaption)
        val link = if (offline == null) selection.video?.url ?: selection.audio?.url else null
        return Prepared(item, selection, opening, link)
    }

    private fun selectStreams(
        details: StreamDetails,
        settings: com.morphix.core.model.AppSettings,
        audioOnly: Boolean,
        maxHeight: Int? = null,
        audioTrackId: String? = null,
    ): StreamSelection = StreamSelector.select(
        details = details,
        quality = if (networkMonitor.isUnmetered()) settings.wifiQuality else settings.mobileQuality,
        displayHeightPx = displayHeightPx(),
        audioOnly = audioOnly,
        maxHeightOverride = maxHeight,
        audioTrackId = audioTrackId,
        audioLanguage = settings.audioLanguage,
    )

    override fun expect(videoId: String) {
        scope.launch {
            val settings = settingsRepository.settings.first()
            if (settings.sponsorBlock) runCatching { communitySegments(videoId) }
        }
    }

    /** SponsorBlock's segments, asked for once per video. */
    private suspend fun communitySegments(videoId: String): List<SponsorSegment> = segmentLookups.run(videoId) {
        sponsorCache[videoId] ?: sponsorBlock.segments(videoId).also {
            if (sponsorCache.size >= MAX_SPONSOR_CACHE) sponsorCache.clear()
            sponsorCache[videoId] = it
        }
    }

    override fun prepareNext(videoId: String) {
        scope.launch {
            if (preparedNext == videoId) return@launch
            preparedNext = videoId
            if (downloads.isSaved(videoId)) return@launch
            try {
                val settings = settingsRepository.settings.first()
                val details = videoSource.streamDetails(videoId)
                val selection = selectStreams(details, settings, audioOnly && !audioOnlyThisVideo)
                if (selection.isLive || selection.isEmpty) return@launch
                if (settings.sponsorBlock) communitySegments(videoId)
                val saved = startPosition(null) { history.getPosition(videoId) }
                val from = openingSkip(videoId, saved, settings).lastOrNull()?.endMs ?: saved
                prefetcher.load(selection, from, PREPARE_LENGTH_MS)
                android.util.Log.i("MorphixPrefetch", "next video ready: $videoId")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // It is fetched the usual way when it plays, and any error is shown then.
            }
        }
    }

    /**
     * Re-runs segment loading for the video that is playing after a setting changes or the model
     * becomes ready. The prediction for a video is cached, so a repeat run is cheap.
     */
    private fun refreshSegments() {
        val details = lastDetails ?: return
        if (controller?.isConnected != true) return
        sponsorJob?.cancel()
        sponsorJob = scope.launch {
            val settings = settingsRepository.settings.first()
            if (!settings.sponsorBlock && !settings.detectSegments) {
                if (lastDetails?.video?.id == details.video.id) {
                    sponsorSegments = emptyList()
                    detectingSegments = false
                }
                return@launch
            }
            if (settings.detectSegments && segmentModel.state.value is SegmentModelState.Missing) segmentModel.download()
            if (lastDetails?.video?.id != details.video.id) return@launch
            loadSegments(details.video.id, details, settings)
        }
    }

    /**
     * SponsorBlock first; then, for the categories it has nothing for, the on-device model reads
     * the captions. Partial results show on the timeline as each part of the video is read.
     */
    private suspend fun loadSegments(
        videoId: String,
        details: com.morphix.core.model.StreamDetails,
        settings: com.morphix.core.model.AppSettings
    ) {
        fun current() = lastDetails?.video?.id == videoId
        val community = if (settings.sponsorBlock) {
            communitySegments(videoId)
        } else {
            emptyList()
        }
        if (!current()) return
        sponsorSegments = community
        val missing = SponsorSegments.PredictedCategories - community.map { it.category }.toSet()
        if (!settings.detectSegments || missing.isEmpty() || !segmentModel.isReady) {
            android.util.Log.i(
                "MorphixSegments",
                "$videoId: detection skipped detect=${settings.detectSegments} " +
                    "missing=$missing modelReady=${segmentModel.isReady}",
            )
            return
        }
        if (details.streamKind != com.morphix.core.model.StreamKind.Video || details.captions.isEmpty()) {
            android.util.Log.i("MorphixSegments", "$videoId: no caption tracks for detection")
            return
        }
        detectingSegments = true
        try {
            val predicted = segmentPredictor.predict(
                videoId,
                details.captions,
                positionMs = { _playback.value.positionMs },
                onProgress = { partial ->
                    scope.launch { if (current()) sponsorSegments = SponsorSegments.merge(community, partial) }
                }
            )
            if (current() && predicted != null) sponsorSegments = SponsorSegments.merge(community, predicted)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Detection is optional: any failure (a bad model file, a native library error) is
            // logged and playback carries on with SponsorBlock's segments.
            android.util.Log.w("MorphixSegments", "detection failed for $videoId", e)
        } finally {
            if (current()) detectingSegments = false
        }
    }

    private fun skips(segment: SponsorSegment): Boolean = autoSkipSegments || segment.category in skipThisVideo

    private fun maybeSkipSponsor(player: Player) {
        val segments = sponsorSegments.filter { skips(it) }
        val position = player.currentPosition
        val chain = SponsorSegments.skipChain(segments, position, skippedSponsors)
        if (chain.isEmpty()) return
        player.seekTo(countSkips(chain, position))
    }

    /** Marks [chain] as skipped from [position] and returns where it lands; [position] when it is empty. */
    private fun countSkips(chain: List<SponsorSegment>, position: Long): Long = chain.fold(position) { from, segment ->
        skippedSponsors += segment.uuid
        SponsorSegments.skippedStretch(segment, from).also { countedSkips.add(it) }.second
    }

    /** The segments a video would open in at [positionMs], when they are known and skipped by themselves. */
    private fun openingSkip(videoId: String, positionMs: Long, settings: com.morphix.core.model.AppSettings): List<SponsorSegment> {
        if (!settings.sponsorBlock || !settings.autoSkipSegments) return emptyList()
        return SponsorSegments.skipChain(sponsorCache[videoId].orEmpty(), positionMs.coerceAtLeast(0), emptySet())
    }

    /** Fetches where the next automatic skip will land, so playback does not pause there. */
    private fun prepareSkip(player: Player) {
        val segments = sponsorSegments.filter { skips(it) }
        val position = player.currentPosition
        val next = SponsorSegments.nextSkip(segments, position, skippedSponsors) ?: return
        if (next.startMs - position > PREPARE_AHEAD_MS * player.playbackParameters.speed) return
        if (!preparedSkips.add(next.uuid)) return
        val selection = lastSelection ?: return
        val landing = SponsorSegments.skipChain(segments, next.startMs, skippedSponsors).lastOrNull()?.endMs ?: return
        if (landing <= player.bufferedPosition || landing >= player.duration - 1_000) return
        prepareSkipJob = scope.launch { prefetcher.load(selection, landing, PREPARE_LENGTH_MS) }
    }

    /** Twice a second, or sooner when a segment to skip starts before that. */
    private fun untilNextLook(player: Player): Long {
        if (!player.isPlaying) return LOOK_EVERY_MS
        val next = SponsorSegments.nextSkip(sponsorSegments.filter { skips(it) }, player.currentPosition, skippedSponsors)
            ?: return LOOK_EVERY_MS
        val left = (next.startMs - player.currentPosition) / player.playbackParameters.speed.coerceAtLeast(0.25f)
        return left.toLong().coerceIn(20L, LOOK_EVERY_MS)
    }

    override fun takeCountedSkips(): List<Pair<Long, Long>> {
        if (countedSkips.isEmpty()) return emptyList()
        val taken = mutableListOf<Pair<Long, Long>>()
        while (true) taken += countedSkips.poll() ?: return taken
    }

    private fun fail(failure: PlaybackFailure) {
        lastFailure = failure
        lastError = failure.userMessage
        _playback.update { it.copy(isBuffering = false, errorMessage = failure.userMessage, failure = failure) }
    }

    override fun togglePlayPause() {
        val c = controller?.takeIf { it.isConnected } ?: return resumeLost()
        scope.launch { if (c.isPlaying) c.pause() else c.playOrReplay() }
    }

    override fun play() {
        val c = controller?.takeIf { it.isConnected } ?: return resumeLost()
        scope.launch { c.playOrReplay() }
    }

    /** A finished video ignores play until it is moved off its end, so it starts over. */
    private fun MediaController.playOrReplay() {
        if (playbackState == Player.STATE_ENDED) seekToDefaultPosition()
        play()
    }

    /**
     * Play pressed after the playback service went away (Android stops it after a long pause): the
     * video starts again from its saved position instead of the dead player doing nothing.
     */
    private fun resumeLost() {
        val id = _playback.value.videoId ?: return
        scope.launch { play(id) }
    }

    override fun pause() = onController { it.pause() }

    override fun seekTo(positionMs: Long) = onController { it.seekTo(positionMs.coerceAtLeast(0)) }

    override fun seekBy(deltaMs: Long) = onController {
        // While the length is unknown there is no end to stop at.
        val end = it.duration.takeIf { length -> length > 0 } ?: Long.MAX_VALUE
        it.seekTo((it.currentPosition + deltaMs).coerceIn(0, end))
    }

    override fun seekToLive() = onController {
        it.seekToDefaultPosition()
        it.play()
    }

    override fun holdSpeed(speed: Float?) = onController { it.setPlaybackSpeed(speed?.coerceIn(0.25f, 3f) ?: usualSpeed()) }

    private fun usualSpeed(): Float = (speedThisVideo ?: defaultSpeed ?: settingsSpeed).coerceIn(0.25f, 3f)

    override fun skipSegments(category: String) {
        scope.launch { skipThisVideo = skipThisVideo + category }
    }

    override fun setDefaultSpeed(speed: Float) {
        scope.launch {
            if (defaultSpeed == speed) return@launch
            defaultSpeed = speed
            if (speedThisVideo == null && _playback.value.hasVideo) controller?.setPlaybackSpeed(speed.coerceIn(0.25f, 3f))
        }
    }

    override fun setSpeed(speed: Float) = onController {
        speedThisVideo = speed
        it.setPlaybackSpeed(speed.coerceIn(0.25f, 3f))
    }

    override suspend fun setAudioTrack(trackId: String?) {
        playMutex.withLock {
            audioTrackOverride = trackId
            recovery.reset()
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override suspend fun setQuality(height: Int?) {
        playMutex.withLock {
            qualityHeightOverride = height
            recovery.reset()
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override suspend fun setCaptionsEnabled(enabled: Boolean) {
        playMutex.withLock {
            captionsEnabled = enabled
            recovery.reset()
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override suspend fun selectCaption(url: String?) {
        playMutex.withLock {
            captionsEnabled = url != null
            recovery.reset()
            lastDetails?.captions?.firstOrNull { it.url == url }?.let {
                preferredCaption = CaptionChoice(it.languageCode, it.isAutoGenerated)
            }
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override fun setLooping(looping: Boolean) = onController {
        it.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    override suspend fun setAudioOnly(enabled: Boolean, thisVideoOnly: Boolean) {
        playMutex.withLock {
            // Already on for every video: one video's wish does not end that.
            audioOnlyThisVideo = enabled && thisVideoOnly && (!audioOnly || audioOnlyThisVideo)
            if (audioOnly == enabled) return@withLock
            audioOnly = enabled
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override fun toggleDownload() {
        val id = _playback.value.videoId ?: return
        val details = lastDetails
        scope.launch {
            if (downloads.isSaved(id)) downloads.remove(id) else downloads.save(id, details)
        }
    }

    override fun stop() {
        val last = _playback.value
        onController {
            departed(last, it)
            it.stop()
            it.clearMediaItems()
        }
        recoveryJob?.cancel()
        linkCheckJob?.cancel()
        sponsorJob?.cancel()
        sponsorSegments = emptyList()
        skippedSponsors.clear()
        detectingSegments = false
        recovery.reset()
        audioOnly = false
        audioOnlyThisVideo = false
        speedThisVideo = null
        skipThisVideo = emptySet()
        lastDetails = null
        lastSelection = null
        lastError = null
        lastFailure = null
        _playback.value = PlaybackInfo()
    }

    private fun onController(block: (MediaController) -> Unit) {
        scope.launch {
            val c = controller ?: return@launch
            block(c)
        }
    }

    private suspend fun awaitController(): MediaController {
        controller?.takeIf { it.isConnected }?.let { return it }
        return connectMutex.withLock {
            controller?.takeIf { it.isConnected }?.let { return it }
            val c = withContext(Dispatchers.Main.immediate) {
                val future = MediaController.Builder(context, sessionToken())
                    .setListener(object : MediaController.Listener {
                        override fun onDisconnected(controller: MediaController) = lost(controller)
                    })
                    .buildAsync()
                withContext(Dispatchers.IO) { future.get() }
            }
            attach(c)
            controller = c
            c
        }
    }

    private fun sessionToken(): SessionToken = SessionToken(
        context,
        ComponentName(context, MorphixPlaybackService::class.java),
    )

    /**
     * The service released its player (Android stops a paused media service after a while). The
     * last known video and position stay on screen and in history; the next play reconnects and
     * resumes from the saved position. A disconnected controller reports position 0, so it must not
     * be read again.
     */
    private fun lost(c: MediaController) {
        if (controller !== c) return
        controller = null
        _player.value = null
        _playback.update { it.copy(isPlaying = false, isBuffering = false, isReady = false) }
        runCatching { c.release() }
    }

    private fun attach(c: MediaController) {
        _player.value = c
        c.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                updateState(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                // A refused or dropped stream is often transient: re-resolve it a few times with a
                // short pause. Format and decoder failures stop at once; retrying cannot help.
                val failure = failureFor(error)
                val id = _playback.value.videoId
                if (id == null) {
                    diagnostics.record(null, failure)
                    fail(failure)
                    return
                }
                diagnostics.record(id, failure)
                when (val decision = recovery.onFailure(id, failure)) {
                    is PlaybackRecoveryPolicy.Decision.Stop -> fail(decision.failure)

                    is PlaybackRecoveryPolicy.Decision.Retry -> {
                        lastError = null
                        lastFailure = null
                        _playback.update {
                            it.copy(isBuffering = true, errorMessage = "Reconnecting…", failure = null)
                        }
                        recoveryJob?.cancel()
                        recoveryJob = scope.launch {
                            delay(decision.waitMs)
                            // Never from the remembered details: those hold the refused link.
                            val details = if (failure.kind == PlaybackFailure.Kind.RefusedStream) {
                                runCatching { videoSource.freshStreamDetails(id) }.getOrNull()
                            } else {
                                null
                            }
                            playMutex.withLock { start(id, _playback.value.positionMs, details) }
                        }
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && c.playerError == null) {
                    lastError = null
                    lastFailure = null
                    recovery.reset(c.currentMediaItem?.mediaId)
                }
            }
        })
        updateState(c)
    }

    private fun updateState(player: Player) {
        // A controller that lost its service reads as an empty player at 0: keep the last state.
        if (player is MediaController && !player.isConnected) return
        val duration = player.duration.let { if (it > 0 && it != C.TIME_UNSET) it else 0L }
        val metadata = player.mediaMetadata
        val lastVideo = lastDetails?.video
        val metadataExtras = metadata.extras
        val heights = metadataExtras
            ?.getIntArray(MediaItemFactory.KEY_QUALITY_HEIGHTS)
            ?.toList()
            .orEmpty()
            .ifEmpty {
                (lastDetails?.videoOnlyStreams.orEmpty() + lastDetails?.videoStreams.orEmpty())
                    .map { it.height }
                    .filter { it > 0 }
                    .distinct()
                    .sortedDescending()
            }
        val live = if (metadataExtras?.getBoolean(MediaItemFactory.KEY_LIVE, false) == true) livePlayback(player) else null
        val hasCaptions = metadataExtras?.getBoolean(MediaItemFactory.KEY_HAS_CAPTIONS, false)
            ?: lastDetails?.captions?.isNotEmpty()
            ?: false

        _playback.value = PlaybackInfo(
            videoId = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: lastVideo?.id,
            title = metadata.title?.toString() ?: lastVideo?.title,
            channelId = lastVideo?.channelId,
            isShort = metadataExtras?.getBoolean(MediaItemFactory.KEY_SHORT, false) == true,
            channelName = metadata.artist?.toString() ?: lastVideo?.channelName,
            thumbnailUrl = metadata.artworkUri?.toString() ?: lastVideo?.thumbnailUrl,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            isReady = player.playbackState == Player.STATE_READY,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = if (live == null) duration else 0L,
            bufferedMs = player.bufferedPosition.coerceAtLeast(0),
            speed = player.playbackParameters.speed,
            videoWidth = player.videoSize.width,
            videoHeight = player.videoSize.height,
            selectedQualityHeight = lastSelection?.video?.height,
            availableQualityHeights = heights,
            hasCaptions = hasCaptions,
            captionsEnabled = captionsEnabled,
            captionTracks = lastDetails?.captions.orEmpty(),
            selectedCaptionUrl = if (captionsEnabled) {
                lastDetails?.captions?.let { MediaItemFactory.pickCaption(it, preferredCaption)?.url }
            } else {
                null
            },
            isLooping = player.repeatMode == Player.REPEAT_MODE_ONE,
            isEnded = player.playbackState == Player.STATE_ENDED,
            errorMessage = lastError,
            failure = lastFailure,
            audioOnly = audioOnly,
            canDownload = lastDetails?.let {
                DownloadSelection.pick(it, canPlay = DeviceCodecs::canPlay) != null
            } == true,
            isDownloaded = lastDetails?.video?.id?.let { downloads.isSaved(it) } == true,
            segments = sponsorSegments,
            detectingSegments = detectingSegments,
            audioTracks = lastDetails?.let { StreamSelector.audioTracks(it.audioStreams) }.orEmpty(),
            selectedAudioTrackId = lastSelection?.audio?.audioTrackId,
            live = live,
            skipOffer = SponsorSegments.at(sponsorSegments, player.currentPosition)
                ?.takeIf { !skips(it) || it.uuid in skippedSponsors },
        )
    }

    private fun livePlayback(player: Player): com.morphix.core.model.LivePlayback {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return com.morphix.core.model.LivePlayback()
        val window = timeline.getWindow(player.currentMediaItemIndex, androidx.media3.common.Timeline.Window())
        return com.morphix.core.model.LivePlayback(
            windowMs = window.durationMs.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0L,
            behindMs = window.defaultPositionMs.takeIf { it != C.TIME_UNSET }
                ?.let { (it - player.currentPosition).coerceAtLeast(0) } ?: 0L
        )
    }

    private fun displayHeightPx(): Int {
        val metrics = context.resources.displayMetrics
        // Cap by the shorter screen side: a 1440x3168 phone should not pull 4K video.
        return minOf(metrics.widthPixels, metrics.heightPixels).coerceIn(240, 2160)
    }

    private fun failureFor(error: PlaybackException): PlaybackFailure {
        val kind = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            -> PlaybackFailure.Kind.Network

            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> PlaybackFailure.Kind.RefusedStream

            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            -> PlaybackFailure.Kind.Decoder

            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            -> PlaybackFailure.Kind.UnsupportedFormat

            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> PlaybackFailure.Kind.Network

            else -> PlaybackFailure.Kind.Unknown
        }
        return PlaybackFailure(kind, "code ${error.errorCode}: ${error.message}")
    }

    private companion object {
        const val MAX_SPONSOR_CACHE = 50
        const val LOOK_EVERY_MS = 500L

        /** A skip's landing spot is fetched this long before the skip. */
        const val PREPARE_AHEAD_MS = 20_000L

        /** How much is fetched ahead: what the player wants before it starts, and a little more. */
        const val PREPARE_LENGTH_MS = 6_000L
    }
}
