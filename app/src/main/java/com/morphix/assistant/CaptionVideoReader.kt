package com.morphix.assistant

import com.morphix.agent.PlayingVideo
import com.morphix.agent.SpokenVideo
import com.morphix.agent.VideoReader
import com.morphix.data.youtube.VideoSource
import com.morphix.media.CaptionReader
import com.morphix.media.PlaybackController
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Reads videos for the Assistant from their captions. The last few are kept in memory, so another
 * question about the same video asks YouTube for nothing.
 */
@Singleton
class CaptionVideoReader @Inject constructor(
    private val videoSource: VideoSource,
    private val captions: CaptionReader,
    private val playback: PlaybackController,
) : VideoReader {
    private val recent = object : LinkedHashMap<String, SpokenVideo>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpokenVideo>) = size > KEPT
    }

    override fun playing(): PlayingVideo? =
        playback.playback.value.let { now -> now.videoId?.let { PlayingVideo(it, now.positionMs, now.title) } }

    override suspend fun read(videoId: String): SpokenVideo? {
        synchronized(recent) { recent[videoId] }?.let { return it }
        val details = playback.currentDetails?.takeIf { it.video.id == videoId } ?: try {
            videoSource.streamDetails(videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val text = captions.read(details.captions)
        val video = SpokenVideo(
            id = videoId,
            title = details.video.title,
            channel = details.video.channelName,
            durationSec = details.video.durationSec?.takeIf { it > 0 },
            description = details.description,
            chapters = details.chapters.map { SpokenVideo.Line(it.startMs, it.title) },
            language = text?.languageCode,
            lines = text?.lines.orEmpty().map { SpokenVideo.Line(it.startMs, it.text) },
        )
        // Captions that could not be fetched may come next time.
        if (text != null || details.captions.isEmpty()) synchronized(recent) { recent[videoId] = video }
        return video
    }

    private companion object {
        const val KEPT = 6
    }
}
