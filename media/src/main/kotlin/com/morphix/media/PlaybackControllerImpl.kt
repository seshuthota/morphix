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
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoQuality
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.VideoSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    private var lastError: String? = null

    init {
        scope.launch {
            while (isActive) {
                controller?.let { updateState(it) }
                delay(500)
            }
        }
    }

    override suspend fun play(
        videoId: String,
        startPositionMs: Long,
        audioOnly: Boolean,
        details: com.morphix.core.model.StreamDetails?,
    ) {
        playMutex.withLock {
            this.audioOnly = audioOnly
            qualityHeightOverride = null
            start(videoId, startPositionMs, details)
        }
    }

    private suspend fun start(
        videoId: String,
        positionMs: Long,
        preloadedDetails: com.morphix.core.model.StreamDetails? = null,
    ) {
        lastError = null
        _playback.update { it.copy(isBuffering = true, errorMessage = null) }

        val settings = settingsRepository.settings.first()
        val details = try {
            preloadedDetails?.takeIf { it.video.id == videoId }
                ?: videoSource.streamDetails(videoId)
        } catch (e: SourceException) {
            fail(describe(e.error))
            return
        } catch (e: Exception) {
            fail("Could not load this video.")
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
            maxHeightOverride = qualityHeightOverride,
        )
        if (selection.isEmpty) {
            fail("No playable streams for this video.")
            return
        }

        lastDetails = details
        lastSelection = selection
        val item = MediaItemFactory.create(details, selection, captionsEnabled)
        val c = awaitController()
        withContext(Dispatchers.Main.immediate) {
            c.setMediaItem(item)
            c.prepare()
            if (positionMs > 0) c.seekTo(positionMs)
            c.setPlaybackSpeed(settings.defaultSpeed.coerceIn(0.25f, 3f))
            c.play()
        }
    }

    private fun fail(message: String) {
        lastError = message
        _playback.update { it.copy(isBuffering = false, errorMessage = message) }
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
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override suspend fun setCaptionsEnabled(enabled: Boolean) {
        playMutex.withLock {
            captionsEnabled = enabled
            val id = _playback.value.videoId ?: return@withLock
            start(id, _playback.value.positionMs)
        }
    }

    override fun stop() {
        onController {
            it.stop()
            it.clearMediaItems()
        }
        lastDetails = null
        lastSelection = null
        lastError = null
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
            c        }
    }

    private fun sessionToken(): SessionToken = SessionToken(
        context,
        ComponentName(context, MorphixPlaybackService::class.java),
    )

    private fun attach(c: MediaController) {
        _player.value = c
        c.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                updateState(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                lastError = describePlaybackError(error)
                updateState(c)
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
            isEnded = player.playbackState == Player.STATE_ENDED,
            errorMessage = lastError,
        )
    }

    private fun displayHeightPx(): Int {
        val metrics = context.resources.displayMetrics
        // Cap by the shorter screen side: a 1440x3168 phone should not pull 4K video.
        return minOf(metrics.widthPixels, metrics.heightPixels).coerceIn(240, 2160)
    }

    private fun describe(error: SourceError): String = when (error) {
        SourceError.Network -> "You're offline. Check your connection and try again."
        SourceError.ContentUnavailable -> "This video is unavailable."
        SourceError.AgeRestricted -> "This video is age restricted."
        SourceError.GeoBlocked -> "This video is not available in your country."
        SourceError.Captcha -> "YouTube is asking for verification. Try again later."
        is SourceError.ParsingFailed -> "YouTube changed something. An extractor update is needed."
        is SourceError.Unknown -> "Could not load this video."
    }

    private fun describePlaybackError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        -> "Network error while loading the video."

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "YouTube refused this stream (HTTP error)."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        -> "This video format can't be decoded on this device."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        -> "Unsupported stream format."
        PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> "The live stream fell behind."
        else -> "Playback failed (code ${error.errorCode})."
    }
}
