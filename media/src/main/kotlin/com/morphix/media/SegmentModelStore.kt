package com.morphix.media

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/** Where the on-device segment model is: absent, arriving, or ready to use. */
sealed interface SegmentModelState {
    data object Missing : SegmentModelState

    data class Downloading(val fraction: Float) : SegmentModelState

    data object Ready : SegmentModelState

    data class Failed(val message: String) : SegmentModelState
}

/**
 * Downloads the sponsor / self-promo / interaction model and its tokenizer from the model's
 * Hugging Face repository at a fixed revision, checks both against known SHA-256 hashes, and keeps
 * them in app storage. Nothing is used until both files match.
 */
@Singleton
class SegmentModelStore @Inject constructor(
    @ApplicationContext context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val dir = File(context.filesDir, "segment-model/$VERSION")
    val modelFile = File(dir, "model.onnx")
    val tokenizerFile = File(dir, "tokenizer.json")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow(if (present()) SegmentModelState.Ready else SegmentModelState.Missing)
    val state: StateFlow<SegmentModelState> = _state.asStateFlow()

    val isReady: Boolean get() = _state.value == SegmentModelState.Ready

    private fun present() = modelFile.length() == MODEL_BYTES && tokenizerFile.length() == TOKENIZER_BYTES

    fun download() {
        if (job?.isActive == true || isReady) return
        job = scope.launch {
            _state.value = SegmentModelState.Downloading(0f)
            val result = runCatching {
                dir.mkdirs()
                fetch("$BASE/runtime/tokenizer.json", tokenizerFile, TOKENIZER_SHA256, 0, TOKENIZER_BYTES)
                fetch("$BASE/runtime/rank4/production_multi_head.int8.onnx", modelFile, MODEL_SHA256, TOKENIZER_BYTES, MODEL_BYTES)
            }
            _state.value = result.fold(
                onSuccess = { SegmentModelState.Ready },
                onFailure = {
                    Log.w(TAG, "segment model download failed", it)
                    SegmentModelState.Failed(it.message ?: "Download failed")
                }
            )
        }
    }

    fun delete() {
        job?.cancel()
        dir.deleteRecursively()
        _state.value = SegmentModelState.Missing
    }

    private suspend fun fetch(url: String, target: File, sha256: String, before: Long, bytes: Long) {
        if (target.length() == bytes) return
        val part = File(target.path + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = checkNotNull(response.body)
            part.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var reported = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        kotlin.coroutines.coroutineContext.ensureActive()
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        done += read
                        if (done - reported > 512 * 1024) {
                            reported = done
                            _state.value = SegmentModelState.Downloading((before + done).toFloat() / TOTAL_BYTES)
                        }
                    }
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256) {
            part.delete()
            error("The downloaded file did not match its checksum")
        }
        check(part.renameTo(target)) { "Could not save the model" }
    }

    companion object {
        private const val TAG = "MorphixSegments"

        /** Bumping this downloads the new model next to the old one, then the old folder can go. */
        const val VERSION = "curated-category-encoder-ensemble-20261004"
        private const val BASE =
            "https://huggingface.co/CuriousDragon/flow-smart-segments-20261004/resolve/8fcf7c9a2faaacd3b7d8a5e8b5ddc87247ce1b9f"
        private const val MODEL_SHA256 = "4ff3d44f921de64b370745b1c9961d6ab1ab9aee8c703f39b6d6e22b1fdd7d34"
        private const val TOKENIZER_SHA256 = "6c8aaa9a542084f2457eab775d4eeb51f92a70c0fd9de28d5edb0ddec3c08d30"
        const val MODEL_BYTES = 58_094_761L
        const val TOKENIZER_BYTES = 3_583_228L
        const val TOTAL_BYTES = MODEL_BYTES + TOKENIZER_BYTES
    }
}
