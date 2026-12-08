package com.morphix.media

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.morphix.core.model.CaptionTrack
import com.morphix.core.model.SponsorSegment
import com.morphix.ml.segments.OrtSegmentLogits
import com.morphix.ml.segments.SegmentDetector
import com.morphix.ml.segments.SegmentTokenizer
import com.morphix.ml.segments.Transcript
import com.morphix.ml.segments.parseWebVtt
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Finds sponsor reads, self-promotion and interaction reminders in a video's English captions with
 * the downloaded model. Runs on the device only; results are cached per video and model version.
 */
@Singleton
class SegmentPredictor @Inject constructor(
    @ApplicationContext context: Context,
    private val store: SegmentModelStore,
    private val okHttpClient: OkHttpClient
) {
    /**
     * Predictions are cached per pipeline version as well as model version. Bumping this is how a
     * decoder change invalidates results that an older build wrote (including empty ones).
     */
    private val cacheDir = File(context.cacheDir, "segment-predictions/${SegmentModelStore.VERSION}-p$PREDICTION_VERSION")
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tokenizer: SegmentTokenizer? = null
    private var session: OrtSegmentLogits? = null
    private var idleClose: Job? = null

    /**
     * Segments for [videoId], or null when it cannot be read (no model, no English captions).
     * [positionMs] steers which part of the video is read first; [onProgress] gets partial results.
     */
    suspend fun predict(
        videoId: String,
        captions: List<CaptionTrack>,
        positionMs: () -> Long,
        onProgress: (List<SponsorSegment>) -> Unit
    ): List<SponsorSegment>? = withContext(Dispatchers.Default) {
        if (!store.isReady) return@withContext null
        cached(videoId)?.let {
            Log.i(TAG, "$videoId: ${it.size} segments (cached)")
            return@withContext it
        }
        val track = englishTrack(captions) ?: run {
            Log.i(TAG, "$videoId: no English captions")
            return@withContext null
        }
        val cues = withContext(Dispatchers.IO) { fetchVtt(track) }?.let(::parseWebVtt)
        if (cues.isNullOrEmpty()) {
            Log.i(TAG, "$videoId: captions could not be read")
            return@withContext null
        }
        val job = currentCoroutineContext()[Job]
        mutex.withLock {
            idleClose?.cancel()
            val started = SystemClock.elapsedRealtime()
            val detector = SegmentDetector(tokenizer ?: SegmentTokenizer.fromJson(store.tokenizerFile.readText()).also { tokenizer = it })
            val model = session ?: OrtSegmentLogits(store.modelFile.path, threads()).also { session = it }
            val loaded = SystemClock.elapsedRealtime()
            val transcript = Transcript.of(cues)
            var windows = 0
            val found = detector.detect(
                transcript,
                model,
                order = { all ->
                    windows = all.size
                    val at = positionMs()
                    // What is about to play first, then the rest in order, then what is behind.
                    val (ahead, behind) = all.partition { it.endMs >= at }
                    ahead.sortedBy { it.startMs } + behind.sortedByDescending { it.startMs }
                },
                onProgress = { partial ->
                    job?.ensureActive()
                    onProgress(partial.map { it.toSegment() })
                }
            ).map { it.toSegment() }
            Log.i(
                TAG,
                "$videoId: ${found.size} segments from ${cues.size} cues in $windows windows; " +
                    "load ${loaded - started} ms, run ${SystemClock.elapsedRealtime() - loaded} ms, " +
                    found.joinToString { "${it.category} ${it.startMs / 1000}-${it.endMs / 1000}s" }
            )
            store(videoId, found)
            idleClose = scope.launch {
                delay(IDLE_CLOSE_MS)
                mutex.withLock {
                    session?.close()
                    session = null
                    tokenizer = null
                }
            }
            found
        }
    }

    private fun com.morphix.ml.segments.PredictedSegment.toSegment() =
        SponsorSegment(uuid = "ml-$category-$startMs", startMs = startMs, endMs = endMs, category = category, predicted = true)

    private fun threads() = Runtime.getRuntime().availableProcessors().let { if (it >= 8) 4 else 2 }

    private fun englishTrack(captions: List<CaptionTrack>): CaptionTrack? = captions
        .filter { it.languageCode.substringBefore('-').substringBefore('_').equals("en", ignoreCase = true) }
        // A translated track (`tlang=`) is English text engine-translated from another language;
        // the model was trained on English speech, so prefer a genuine English track.
        .filter { it.url.toHttpUrlOrNull()?.queryParameter("tlang") == null }
        .sortedBy { it.isAutoGenerated }
        .firstOrNull()

    private fun fetchVtt(track: CaptionTrack): String? {
        val url = track.url.toHttpUrlOrNull()?.newBuilder()
            ?.removeAllQueryParameters("fmt")
            ?.removeAllQueryParameters("tlang")
            ?.addQueryParameter("fmt", "vtt")
            ?.build()
            ?: return null
        return runCatching {
            okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                response.body?.string()?.takeIf { response.isSuccessful && it.startsWith("WEBVTT") }
            }
        }.getOrNull()
    }

    /** The cache is one `category start end` line per segment; an empty file means none found. */
    private fun cached(videoId: String): List<SponsorSegment>? = runCatching {
        val file = File(cacheDir, "$videoId.txt")
        if (!file.isFile) return null
        file.readLines().filter { it.isNotBlank() }.map { line ->
            val (category, start, end) = line.split(' ')
            SponsorSegment("ml-$category-$start", start.toLong(), end.toLong(), category, predicted = true)
        }
    }.getOrNull()

    private fun store(videoId: String, segments: List<SponsorSegment>) {
        runCatching {
            cacheDir.mkdirs()
            File(cacheDir, "$videoId.txt").writeText(segments.joinToString("\n") { "${it.category} ${it.startMs} ${it.endMs}" })
        }
    }

    private companion object {
        const val TAG = "MorphixSegments"

        /** Bump when decoding changes so cached (possibly empty) results are recomputed. */
        const val PREDICTION_VERSION = 2
        const val IDLE_CLOSE_MS = 3 * 60_000L
    }
}
