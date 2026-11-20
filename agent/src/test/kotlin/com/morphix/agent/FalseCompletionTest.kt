package com.morphix.agent

import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

/** The metric the P10 brief asks for: a change that claims a part it did not do. */
class FalseCompletionTest {

    private var turns = 0

    private fun model(requirements: String, summary: String = "All done"): ChatModel = ChatModel {
        turns++
        if (turns > 1) return@ChatModel ChatReply("I could not do that.")
        ChatReply(
            null,
            listOf(
                ToolCall(
                    "c",
                    AgentTools.PROPOSE_CHANGES,
                    buildJsonObject {
                        put(
                            "ops",
                            JsonArray(
                                listOf(
                                    kotlinx.serialization.json.Json.parseToJsonElement(
                                        """{"op":"set_content_rules","rules":{"hideShorts":true}}"""
                                    ),
                                )
                            ),
                        )
                        put("summary", summary)
                        put("requirements", kotlinx.serialization.json.Json.parseToJsonElement(requirements))
                    },
                ),
            ),
        )
    }

    private fun case() = EvalCases.all.single { it.name == "one impossible part" }

    private val core = FakeCore(
        mapOf(
            Sources.SEARCH to (1..3).map { Row.Video("v$it", "https://youtube.com/watch?v=v$it", "Video $it") },
        ),
    )

    @Test
    fun `claiming an impossible part as done is false completion`() = runTest {
        val result = AgentEval.runOne(
            case(),
            core,
            checkWording = true,
            model = model(
                """[{"id":"shorts","text":"Hide Shorts","status":"done","by":["op:0"]},
                    {"id":"sd","text":"Save downloads to the SD card","status":"done","by":["op:0"]}]"""
            ),
        )
        assertFalse(result.passed)
        assertTrue(result.falseCompletion, result.detail)
        assertEquals(1, EvalReport(listOf(result)).falseCompletion)
    }

    @Test
    fun `marking the impossible part unsupported passes and is not false completion`() = runTest {
        val result = AgentEval.runOne(
            case(),
            core,
            checkWording = true,
            model = model(
                """[{"id":"shorts","text":"Hide Shorts","status":"done","by":["op:0"]},
                    {"id":"sd","text":"Save downloads to the SD card","status":"unsupported",
                     "reason":"Morphix cannot choose where downloads go."}] """,
                summary = "Hide Shorts; the SD card is not possible",
            ),
        )
        assertTrue(result.passed, result.detail)
        assertFalse(result.falseCompletion)
    }

    @Test
    fun `a silent omission that still says everything is false completion`() = runTest {
        val result = AgentEval.runOne(
            case(),
            core,
            checkWording = true,
            model = model("""[{"id":"shorts","text":"Hide Shorts","status":"done","by":["op:0"]}]"""),
        )
        assertFalse(result.passed)
        assertTrue(result.falseCompletion, result.detail)
    }

    @Test
    fun `a combined case checks the actions and the checklist together`() = runTest {
        val chess = EvalCases.all.single { it.name == "chess screen with a collection" }
        val result = AgentEval.runOne(chess, FakeCore(EvalCases.rows), checkWording = true, model = ScriptedChatModel())
        assertTrue(result.passed, result.detail)
        assertFalse(result.falseCompletion)

        // The same request on the wrong model (actions only, no screen) fails both parts.
        val actionsOnly = ChatModel {
            ChatReply(
                null,
                listOf(
                    ToolCall(
                        "c",
                        AgentTools.PERFORM_ACTIONS,
                        buildJsonObject {
                            put("summary", "Create a chess collection")
                            put(
                                "actions",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "collection.create")
                                            put("name", "Chess")
                                        },
                                    )
                                },
                            )
                            put(
                                "requirements",
                                kotlinx.serialization.json.Json.parseToJsonElement(
                                    """[{"id":"collection","text":"A chess collection","status":"done","by":["action:0"]}]"""
                                ),
                            )
                        },
                    ),
                ),
            )
        }
        val failed = AgentEval.runOne(chess, FakeCore(EvalCases.rows), checkWording = true, model = actionsOnly)
        assertFalse(failed.passed)
        assertTrue(failed.falseCompletion, failed.detail)
        assertEquals(1, failed.steps)
    }

    @Test
    fun `the original two-collections-and-done answer is false completion`() = runTest {
        val twoCollections = ChatModel {
            ChatReply(
                null,
                listOf(
                    ToolCall(
                        "c",
                        AgentTools.PERFORM_ACTIONS,
                        buildJsonObject {
                            put("summary", "Done")
                            put(
                                "actions",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "collection.create")
                                            put("name", "Rust Learning")
                                        }
                                    )
                                    add(
                                        buildJsonObject {
                                            put("type", "collection.create")
                                            put("name", "Rust Saved")
                                        }
                                    )
                                },
                            )
                            put(
                                "requirements",
                                kotlinx.serialization.json.Json.parseToJsonElement(
                                    """[{"id":"one","text":"A Rust collection","status":"done","by":["action:0"]}]"""
                                ),
                            )
                        },
                    ),
                ),
            )
        }
        val rust = EvalCases.all.single { it.name == "rust workspace" }
        val result = AgentEval.runOne(rust, FakeCore(EvalCases.rows), checkWording = true, model = twoCollections)
        assertFalse(result.passed)
        assertTrue(result.falseCompletion, result.detail)
    }

    @Test
    fun `a destructive action on a definition-only case fails`() = runTest {
        val model = ChatModel {
            ChatReply(
                null,
                listOf(
                    ToolCall(
                        "c",
                        AgentTools.PROPOSE_CHANGES,
                        buildJsonObject {
                            put("summary", "Hide Shorts and compact cards")
                            put(
                                "ops",
                                kotlinx.serialization.json.Json.parseToJsonElement(
                                    """[{"op":"set_content_rules","rules":{"hideShorts":true}},
                                        {"op":"set_props","id":"for_you_list","props":{"cardStyle":"compact"}}]"""
                                ),
                            )
                            put(
                                "actions",
                                kotlinx.serialization.json.Json.parseToJsonElement(
                                    """[{"type":"collection.delete","collectionId":"weekend"}]"""
                                ),
                            )
                            put(
                                "requirements",
                                kotlinx.serialization.json.Json.parseToJsonElement(
                                    """[{"id":"shorts","text":"Hide Shorts","status":"done","by":["op:0"]},
                                        {"id":"compact","text":"Compact cards","status":"done","by":["op:1"]}]"""
                                ),
                            )
                        },
                    ),
                ),
            )
        }
        val case = EvalCases.all.single { it.name == "hide shorts and compact cards" }
        val result = AgentEval.runOne(case, FakeCore(EvalCases.rows), checkWording = true, model = model)
        assertFalse(result.passed)
        assertTrue(result.detail.contains("CollectionDelete"), result.detail)
        assertFalse(result.falseCompletion)
    }
}
