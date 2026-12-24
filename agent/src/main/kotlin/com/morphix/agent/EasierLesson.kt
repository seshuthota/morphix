package com.morphix.agent

import com.morphix.core.api.Row
import com.morphix.runtime.definition.DefinitionJson
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * "I didn't get it" on a lesson. The button says exactly which lesson of which path, so the code
 * searches and writes the change, and the model answers the one question that needs it: which of
 * these videos is easier. In the general loop the same request took six to eleven model calls.
 *
 * The change goes through propose_changes like any other, so it is checked the same way and waits
 * for the user's Apply.
 */
internal class EasierLesson(private val model: ChatModel, private val tools: AgentTools) {

    /** A lesson of a path, and the videos that may explain it more simply. */
    data class Place(val path: PathBlock.Existing, val lesson: Row.Video, val lessons: List<Row.Video>) {
        val topic: String = lesson.fields[PathBlock.TOPIC].orEmpty()
    }

    /** The change, or null when this request needs the general loop after all. */
    suspend fun propose(lesson: String, path: String, history: List<ChatMessage>): AgentResult? {
        val place = tools.lessonPlace(lesson, path) ?: return null
        val name = lesson.substringBefore('|').trim()
        val candidates = tools.lessonSearch("${place.topic} ${place.path.title} for beginners", "$name explained simply")
            .filterNew(place)
        val (easier, why) = pick(place, candidates) ?: return null
        val call = ToolCall("easier-lesson", AgentTools.PROPOSE_CHANGES, change(place, easier, why))
        val outcome = tools.execute(call, PLAIN_REQUEST)
        if (outcome.actions == null) return null
        return AgentResult(
            AgentOutcome.Proposed(outcome.proposal, outcome.actions),
            listOf(AgentStep(AgentTools.FIND_LESSONS, ok = true), AgentStep(AgentTools.PROPOSE_CHANGES, ok = true)),
            history + ChatMessage.User(PathRequests.easierLesson(lesson, path)) + ChatMessage.Assistant(null, listOf(call)) +
                ChatMessage.Tool(call.id, call.name, outcome.content),
        )
    }

    private suspend fun pick(place: Place, first: List<Row.Video>): Pair<Row.Video, String>? {
        val offered = first.associateBy { it.id }.toMutableMap()
        val messages = mutableListOf(ChatMessage.System(SYSTEM), ChatMessage.User(question(place, first)))
        repeat(MAX_CALLS) {
            val reply = try {
                model.complete(ChatRequest(messages, SPECS, quick = true))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The general loop waits out a rate limit and says what is wrong with the connection.
                return null
            }
            val call = reply.toolCalls.firstOrNull() ?: return null
            fun argument(name: String) = (call.arguments[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val answer = when (call.name) {
                PICK -> {
                    offered[argument("videoId")]?.let { return it to argument("why") }
                    "There is no such id in the list. Pick one that is."
                }

                SEARCH -> {
                    val found = tools.lessonSearch(argument("text")).filterNew(place)
                    offered += found.associateBy { it.id }
                    lines(found)
                }

                else -> return null
            }
            messages += ChatMessage.Assistant(reply.text, listOf(call))
            messages +=
                ChatMessage.Tool(call.id, call.name, DefinitionJson.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(answer)))
        }
        return null
    }

    private fun List<Row.Video>.filterNew(place: Place): List<Row.Video> {
        val known = place.lessons.map { it.id }.toSet()
        return filter { it.id !in known }
    }

    private fun lines(videos: List<Row.Video>): String =
        videos.joinToString("\n") { tools.lessonLine(it) }.ifEmpty { "Nothing found." }

    private fun question(place: Place, candidates: List<Row.Video>): String = buildString {
        appendLine("Learning path: ${place.path.title}")
        appendLine("Its lessons: ${place.lessons.joinToString("; ") { "${it.fields[PathBlock.TOPIC].orEmpty()}: ${it.title}" }}")
        appendLine("Step: ${place.topic}")
        appendLine("Not understood: ${tools.lessonLine(place.lesson)}")
        appendLine()
        appendLine("Videos found (id | title | channel | length | age | views):")
        append(lines(candidates))
    }

    /** The whole path as it should be: every topic by its title, and this one with the video put in. */
    private fun change(place: Place, easier: Row.Video, why: String): JsonObject = buildJsonObject {
        val topics = place.lessons.groupBy { it.fields[PathBlock.TOPIC].orEmpty() }
        val op = buildJsonObject {
            put("op", PathBlock.CHANGE_OP)
            putJsonObject("path") {
                put("id", place.path.id)
                put(
                    "topics",
                    buildJsonArray {
                        topics.forEach { (title, videos) ->
                            add(
                                buildJsonObject {
                                    put("title", title)
                                    if (title == place.topic) {
                                        val ids = videos.flatMap {
                                            if (it.id ==
                                                place.lesson.id
                                            ) {
                                                listOf(it.id, easier.id)
                                            } else {
                                                listOf(it.id)
                                            }
                                        }
                                        putJsonArray("videoIds") { ids.forEach { add(JsonPrimitive(it)) } }
                                    }
                                },
                            )
                        }
                    },
                )
            }
        }
        putJsonArray("ops") { add(op) }
        val reason = why.trimEnd('.').ifEmpty { null }?.let { ": $it" }.orEmpty()
        put("summary", "An easier video right after this lesson$reason.")
    }

    companion object {
        private const val PICK = "pick_video"
        private const val SEARCH = "search_videos"
        private const val MAX_CALLS = 3

        /** One plain part: the parts of the button's own sentence are all this one change. */
        private const val PLAIN_REQUEST = "Put an easier video in my learning path"

        private val SYSTEM = """
            A learner did not understand one lesson of a learning path. Pick the video that teaches the SAME thing in an
            easier way: for beginners, slower or simpler, from someone who explains well. Not another topic, not a later
            step, not a playlist or a whole course, and not much longer than the lesson. Call pick_video with its id and
            why: up to 12 words to the learner on what makes it easier. You know only what the line says, such as its
            length or "for beginners": say nothing of its pace or quality.
            When none of them teaches it, call search_videos once with better words.
        """.trimIndent()

        private val SPECS = listOf(
            ToolSpec(PICK, "Choose the easier video.", params("videoId", "why")),
            ToolSpec(SEARCH, "Search YouTube with other words.", params("text")),
        )

        private fun params(vararg names: String): JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { names.forEach { putJsonObject(it) { put("type", "string") } } }
            putJsonArray("required") { names.forEach { add(JsonPrimitive(it)) } }
        }
    }
}
