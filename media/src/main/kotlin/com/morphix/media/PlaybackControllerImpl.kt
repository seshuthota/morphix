package com.morphix.media

import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.morphix.core.model.AudioStreamOption
import com.morphix.core.model.DownloadMetadata
import com.morphix.core.model.PlaybackFailure
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.SourceException
import com.morphix.core.model.SponsorSegment
import com.morphix.core.model.SponsorSegments
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoQuality
import com.morphix.core.model.VideoStreamOption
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
import kotlinx.coroutines.flow.first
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
    private val settingsRepository: SettingsRepository,
    private val videoRepository: com.morphix.data.local.VideoRepository,
    private val networkMonitor: NetworkMonitor,
    private val diagnostics: PlaybackDiagnostics,
    private val downloads: MediaDownloadStore,
    private val sponsorBlock: SponsorBlockClient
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
    private var lastSelection: StreamSelection? = null
    private var qualityHeightOverride: Int? = null
    private var audioOnly = false
    private var captionsEnabled = false

    /** The caption track the user picked; null follows the device language. */
    private var preferredCaption: CaptionChoice? = null

    /** Caps and debounces automatic retries for the current video. */
    private val recovery = PlaybackRecoveryPolicy()
    private var recoveryJob: Job? = null

    /** Community segments for the current video and the ones already skipped in this run. */
    private var sponsorSegments: List<SponsorSegment> = emptyList()
    private val skippedSponsors = mutableSetOf<String>()
    private var sponsorJob: Job? = null
    private val sponsorCache = mutableMapOf<String, List<SponsorSegment>>()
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
                isEnded = false
            )
        )
    }

    init {
        scope.launch {
            while (isActive) {
                controller?.let {
                    maybeSkipSponsor(it)
                    updateState(it)
                }
                delay(500)
            }
        }
        scope.launch {
            downloads.items.collect { items ->
                val id = _playback.value.videoId ?: return@collect
                val saved = items.any { it.metadata.videoId == id && it.state == DownloadState.Completed }
                _playback.update { it.copy(isDownloaded = saved) }
            }
        }
    }

    override suspend fun play(videoId: String, startPositionMs: Long, audioOnly: Boolean, details: com.morphix.core.model.StreamDetails?) {
        playMutex.withLock {
            // Audio-only is a mode: a new video keeps it until the user turns video back on.
            this.audioOnly = audioOnly || this.audioOnly
            qualityHeightOverride = null
            recoveryJob?.cancel()
            recovery.reset(videoId)
            start(videoId, startPositionMs, details)
        }
    }

    private suspend fun start(videoId: String, positionMs: Long, preloadedDetails: com.morphix.core.model.StreamDetails? = null) {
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
            return
        } catch (e: Exception) {
            val failure = PlaybackFailure(PlaybackFailure.Kind.Extraction, e.message)
            diagnostics.record(videoId, failure)
            fail(failure)
            return
        }
        // Stream details carry the authoritative duration; feed rows read it from `videos`.
        runCatching { videoRepository.recordDuration(details.video) }

        val quality = if (networkMonitor.isUnmetered()) settings.wifiQuality else settings.mobileQuality
        val selection = StreamSelector.select(
            details = details,
            quality = quality,
            displayHeightPx = displayHeightPx(),
            audioOnly = audioOnly,
            maxHeightOverride = qualityHeightOverride
        )
        if (selection.isEmpty) {
            val failure = PlaybackFailure(PlaybackFailure.Kind.NoStreams)
            diagnostics.record(videoId, failure)
            fail(failure)
            return
        }

        lastDetails = details
        lastSelection = selection
        sponsorJob?.cancel()
        sponsorSegments = sponsorCache[videoId].orEmpty()
        skippedSponsors.clear()
        if (settings.sponsorBlock && videoId !in sponsorCache) {
            sponsorJob = scope.launch {
                val fetched = sponsorBlock.segments(videoId)
                if (sponsorCache.size >= MAX_SPONSOR_CACHE) sponsorCache.clear()
                sponsorCache[videoId] = fetched
                if (_playback.value.videoId == videoId) sponsorSegments = fetched
            }
        }
        _playback.update {
            it.copy(
                canDownload = selection.video != null || selection.audio != null,
                isDownloaded = offline != null
            )
        }
        val item = MediaItemFactory.create(details, selection, captionsEnabled, preferredCaption)
        val c = awaitController()
        withContext(Dispatchers.Main.immediate) {
            departed(_playback.value, c)
            // The start position travels with the item: the session sets items asynchronously,
            // and a separate seekTo sent before that finishes is lost (playback starts at 0).
            c.setMediaItem(item, positionMs.coerceAtLeast(0))
            c.prepare()
            c.setPlaybackSpeed(settings.defaultSpeed.coerceIn(0.25f, 3f))
            c.play()
        }
    }

    private fun maybeSkipSponsor(player: Player) {
        val segment = SponsorSegments.skipAt(sponsorSegments, player.currentPosition, skippedSponsors) ?: return
        skippedSponsors += segment.uuid
        player.seekTo(SponsorSegments.targetFor(segment))
    }

    private fun fail(failure: PlaybackFailure) {
        lastFailure = failure
        lastError = failure.userMessage
        _playback.update { it.copy(isBuffering = false, errorMessage = failure.userMessage, failure = failure) }
    }

    override fun togglePlayPause() = onController { if (it.isPlaying) it.pause() else it.play() }

    override fun play() = onController { it.play() }

    override fun pause() = onController { it.pause() }

    override fun seekTo(positionMs: Long) = onController { it.seekTo(positionMs.coerceAtLeast(0)) }

    override fun seekBy(deltaMs: Long) = onController {
        it.seekTo((it.currentPosition + deltaMs).coerceIn(0, it.duration.coerceAtLeast(0)))
    }

    override fun setSpeed(speed: Float) = onController {
        it.setPlaybackSpeed(speed.coerceIn(0.25f, 3f))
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

    override suspend fun setAudioOnly(enabled: Boolean) {
        playMutex.withLock {
            if (audioOnly == enabled) return@withLock
            audioOnly = enabled
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override fun toggleDownload() {
        val id = _playback.value.videoId ?: return
        if (downloads.find(id) != null) {
            downloads.remove(id)
            return
        }
        val details = lastDetails ?: return
        val pair = details.downloadPair() ?: return
        if (pair.audio == null) {
            val video = pair.video
            downloads.enqueue(
                downloadOf(
                    id,
                    details,
                    video.url,
                    video.mimeType,
                    video.width,
                    video.height,
                    video.itag,
                    video.qualityLabel
                )
            )
            return
        }
        val video = pair.video
        val audio = pair.audio
        downloads.enqueue(
            downloadOf(
                id, details, video.url, video.mimeType, video.width, video.height, video.itag,
                video.qualityLabel, role = "video"
            )
        )
        downloads.enqueue(
            downloadOf(
                id, details, audio.url, audio.mimeType, 0, 0, audio.itag,
                if (audioOnly) "Audio only" else "", role = "audio"
            )
        )
    }

    private data class DownloadPair(val video: VideoStreamOption, val audio: AudioStreamOption?)

    /**
     * The best progressive pair to save. The playing stream may be a generated DASH manifest, which
     * cannot be saved as one file, so this looks at the progressive list instead: a muxed stream when
     * there is one, else the highest video-only track plus the best audio.
     */
    private fun StreamDetails.downloadPair(): DownloadPair? {
        val muxed = videoStreams.filter { !it.isVideoOnly }.maxByOrNull { it.height }
        if (muxed != null) return DownloadPair(muxed, null)
        val video = videoOnlyStreams.maxByOrNull { it.height } ?: videoStreams.maxByOrNull { it.height } ?: return null
        val audio = audioStreams.maxByOrNull { it.averageBitrate ?: 0 } ?: return null
        return DownloadPair(video, audio)
    }

    private fun downloadOf(
        videoId: String,
        details: StreamDetails,
        url: String,
        mimeType: String,
        width: Int,
        height: Int,
        itag: Int,
        quality: String,
        role: String = "muxed"
    ) = DownloadMetadata(
        videoId = videoId,
        title = details.video.title,
        channelId = details.video.channelId,
        channelName = details.video.channelName,
        channelUrl = details.video.channelUrl,
        thumbnailUrl = details.video.thumbnailUrl,
        durationMs = (details.video.durationSec ?: 0) * 1000,
        url = url,
        mimeType = mimeType,
        width = width,
        height = height,
        itag = itag,
        qualityLabel = quality,
        role = role
    )

    override fun stop() {
        val last = _playback.value
        onController {
            departed(last, it)
            it.stop()
            it.clearMediaItems()
        }
        recoveryJob?.cancel()
        sponsorJob?.cancel()
        sponsorSegments = emptyList()
        skippedSponsors.clear()
        recovery.reset()
        audioOnly = false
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
        controller?.let { return it }
        return connectMutex.withLock {
            controller?.let { return it }
            val c = withContext(Dispatchers.Main.immediate) {
                val future = MediaController.Builder(context, sessionToken()).buildAsync()
                withContext(Dispatchers.IO) { future.get() }
            }
            attach(c)
            controller = c
            c
        }
    }

    private fun sessionToken(): SessionToken = SessionToken(
        context,
        ComponentName(context, MorphixPlaybackService::class.java)
    )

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
                            playMutex.withLock { start(id, _playback.value.positionMs) }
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
        val hasCaptions = metadataExtras?.getBoolean(MediaItemFactory.KEY_HAS_CAPTIONS, false)
            ?: lastDetails?.captions?.isNotEmpty()
            ?: false

        _playback.value = PlaybackInfo(
            videoId = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: lastVideo?.id,
            title = metadata.title?.toString() ?: lastVideo?.title,
            channelId = lastVideo?.channelId,
            channelName = metadata.artist?.toString() ?: lastVideo?.channelName,
            thumbnailUrl = metadata.artworkUri?.toString() ?: lastVideo?.thumbnailUrl,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            isReady = player.playbackState == Player.STATE_READY,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = duration,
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
            canDownload = lastDetails?.downloadPair() != null,
            isDownloaded = lastDetails?.video?.id?.let { downloads.find(it) } != null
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
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            -> PlaybackFailure.Kind.Network

            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> PlaybackFailure.Kind.RefusedStream

            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
            -> PlaybackFailure.Kind.Decoder

            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
            -> PlaybackFailure.Kind.UnsupportedFormat

            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> PlaybackFailure.Kind.Network

            else -> PlaybackFailure.Kind.Unknown
        }
        return PlaybackFailure(kind, "code ${error.errorCode}: ${error.message}")
    }

    private companion object {
        const val MAX_SPONSOR_CACHE = 50
    }
}
