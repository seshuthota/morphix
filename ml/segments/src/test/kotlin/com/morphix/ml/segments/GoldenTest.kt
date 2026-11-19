package com.morphix.ml.segments

import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** Checks the Kotlin pipeline against the exported bundle's goldens (skipped when it is absent). */
class GoldenTest {
    private val bundle = File(System.getProperty("morphix.segmentsBundle").orEmpty())

    private fun cases(name: String) = Json.parseToJsonElement(File(bundle, name).readText()).jsonObject.getValue("cases").jsonArray.map {
        it.jsonObject
    }

    private fun tokenizer(): SegmentTokenizer {
        assumeTrue(File(bundle, "tokenizer.json").isFile, "model bundle not on this machine")
        return SegmentTokenizer.fromJson(File(bundle, "tokenizer.json").readText())
    }

    @Test
    fun `normalization and tokens match the Python tokenizer`() {
        val tokenizer = tokenizer()
        for (case in cases("tokenizer_goldens.json")) {
            val normalized = normalizeCaption(case.str("input"))
            assertEquals(case.str("normalized"), normalized)
            val tokens = tokenizer.encode(normalized)
            assertEquals(case.getValue("input_ids").jsonArray.map { it.jsonPrimitive.long }, tokens.map { it.id }, normalized)
            val offsets = case.getValue("offset_mapping").jsonArray.map { pair -> pair.jsonArray.map { it.jsonPrimitive.int } }
            assertEquals(offsets, tokens.map { listOf(it.startCodePoint, it.endCodePoint) }, normalized)
        }
    }

    @Test
    fun `the model finds the expected spans`() {
        val tokenizer = tokenizer()
        val model = File(bundle, "production_multi_head.int8.onnx")
        assumeTrue(model.isFile)
        OrtSegmentLogits(model.path).use { logits ->
            val detector = SegmentDetector(tokenizer)
            for (case in cases("inference_goldens.json")) {
                val duration = case.getValue("duration_ms").jsonPrimitive.long
                val found = detector.detect(Transcript.of(listOf(Cue(0, duration, case.str("text")))), logits)
                val expected = case.getValue("spans").jsonArray.map { it.jsonObject }
                assertEquals(expected.size, found.size, "$found")
                expected.zip(found).forEach { (want, got) ->
                    assertEquals(want.str("category"), got.category)
                    assertTrue(abs(want.getValue("start_ms").jsonPrimitive.long - got.startMs) <= 300, "start $got vs $want")
                    assertTrue(abs(want.getValue("end_ms").jsonPrimitive.long - got.endMs) <= 300, "end $got vs $want")
                    assertTrue(abs(want.getValue("confidence").jsonPrimitive.double - got.confidence) <= 0.01, "confidence $got vs $want")
                }
            }
        }
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
}
