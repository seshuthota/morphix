package com.morphix.media

import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.dash.DashSegmentIndex
import androidx.media3.exoplayer.dash.DashUtil
import androidx.media3.exoplayer.dash.DashWrappingSegmentIndex
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.dash.manifest.Representation
import java.io.ByteArrayInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible

/**
 * Puts a stretch of a stream into [StreamCache] before the player gets there: where a skip will
 * land, or the start of the next video. The player then reads it from disk instead of pausing for
 * the network. It asks for exactly the pieces the player would, so nothing is fetched twice.
 */
@UnstableApi
@Singleton
class StreamPrefetcher internal constructor(private val source: () -> DataSource) {
    @Inject
    constructor(cache: StreamCache) : this({ cache.dataSourceFactory.createDataSource() })

    /** Best effort: a track without a segment index, or a failed request, is left to the player. */
    suspend fun load(selection: StreamSelection, fromMs: Long, lengthMs: Long) = coroutineScope {
        val tracks = listOfNotNull(
            selection.video?.let { Triple(C.TRACK_TYPE_VIDEO, it.url, it.manifestXml) },
            selection.audio?.let { Triple(C.TRACK_TYPE_AUDIO, it.url, it.manifestXml) },
        )
        tracks.map { (type, url, manifest) ->
            async {
                if (manifest.isNullOrBlank()) return@async
                try {
                    runInterruptible(Dispatchers.IO) { loadTrack(type, url, manifest, fromMs * 1_000, lengthMs * 1_000) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.i(TAG, "prefetch left to the player: ${e.javaClass.simpleName}")
                }
            }
        }.awaitAll()
        Unit
    }

    private fun loadTrack(trackType: Int, url: String, manifestXml: String, fromUs: Long, lengthUs: Long) {
        val manifest = DashManifestParser().parse(url.toUri(), ByteArrayInputStream(manifestXml.toByteArray()))
        val track = manifest.getPeriod(0).adaptationSets.first().representations.first()
        val index = track.index
            ?: DashWrappingSegmentIndex(DashUtil.loadChunkIndex(source(), trackType, track) ?: return, 0L)
        segmentsFor(index, manifest.getPeriodDurationUs(0), fromUs, lengthUs).forEach { number ->
            read(DashUtil.buildDataSpec(track, track.baseUrl(), index.getSegmentUrl(number), 0, emptyMap()))
        }
    }

    private fun Representation.baseUrl(): String = baseUrls.first().url

    private fun read(spec: DataSpec) {
        val data = source()
        try {
            data.open(spec)
            val buffer = ByteArray(BUFFER_BYTES)
            while (data.read(buffer, 0, buffer.size) != C.RESULT_END_OF_INPUT) {
                if (Thread.interrupted()) throw InterruptedException()
            }
        } finally {
            data.close()
        }
    }

    internal companion object {
        private const val TAG = "MorphixPrefetch"
        private const val BUFFER_BYTES = 64 * 1024

        /** The numbers of the segments that hold [fromUs] and the [lengthUs] after it. */
        fun segmentsFor(index: DashSegmentIndex, durationUs: Long, fromUs: Long, lengthUs: Long): LongRange {
            val count = index.getSegmentCount(durationUs)
            if (count <= 0) return LongRange.EMPTY
            val last = index.firstSegmentNum + count - 1
            val from = index.getSegmentNum(fromUs, durationUs).coerceIn(index.firstSegmentNum, last)
            val to = index.getSegmentNum(fromUs + lengthUs, durationUs).coerceIn(from, last)
            return from..to
        }
    }
}
