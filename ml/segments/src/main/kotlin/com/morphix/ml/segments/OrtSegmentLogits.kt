package com.morphix.ml.segments

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The exported model in ONNX Runtime. One session, reused; close it when idle. */
class OrtSegmentLogits(modelPath: String, threads: Int = 2) :
    SegmentLogits,
    Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelPath,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
    )

    override fun run(windows: List<Window>): List<Array<Array<FloatArray>>> {
        val batch = windows.size
        val length = windows.maxOf { it.size }
        val ids = longs(batch * length)
        val mask = longs(batch * length)
        for (w in windows) {
            for (i in 0 until length) {
                ids.put(if (i < w.size) w.ids[i] else SegmentTokenizer.PAD_ID)
                mask.put(if (i < w.size) 1L else 0L)
            }
        }
        ids.rewind()
        mask.rewind()
        val shape = longArrayOf(batch.toLong(), length.toLong())
        OnnxTensor.createTensor(env, ids, shape).use { idTensor ->
            OnnxTensor.createTensor(env, mask, shape).use { maskTensor ->
                session.run(mapOf("input_ids" to idTensor, "attention_mask" to maskTensor)).use { result ->
                    val output = result[0] as OnnxTensor
                    val dims = output.info.shape
                    check(dims.size == 4 && dims[2] == 3L && dims[3] == SegmentModelSpec.LABELS.toLong()) {
                        "unexpected output shape ${dims.toList()}"
                    }
                    val floats = output.floatBuffer
                    return windows.map { w ->
                        val logits = Array(w.size) { Array(3) { FloatArray(SegmentModelSpec.LABELS) } }
                        for (t in 0 until w.size) {
                            for (c in 0 until 3) {
                                for (l in 0 until SegmentModelSpec.LABELS) {
                                    logits[t][c][l] =
                                        floats.get()
                                }
                            }
                        }
                        floats.position(floats.position() + (length - w.size) * 3 * SegmentModelSpec.LABELS)
                        logits
                    }
                }
            }
        }
    }

    private fun longs(count: Int) = ByteBuffer.allocateDirect(count * 8).order(ByteOrder.nativeOrder()).asLongBuffer()

    override fun close() = session.close()
}
