package com.morphix.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A stand-in for a language model: fixed keyword rules that answer with the same tool calls a real
 * model would make. It understands a short list of requests and nothing else. It exists so the
 * whole path (tools, validation, error feedback, change card, apply, undo) can be built and tested
 * before any provider is connected. It is **not** AI and the UI must say so.
 *
 * Each request plays out over several turns, like a real model: read the definition, propose a
 * patch, and react to a validation error. The "compact" request deliberately gets its first patch
 * wrong so the error-feedback path is exercised on every run.
 */
class ScriptedChatModel : ChatModel {

    override suspend fun complete(request: ChatRequest): ChatReply {
        val userIndex = request.messages.indexOfLast { it is ChatMessage.User }
        if (userIndex < 0) return ChatReply(HELP)
        val text = (request.messages[userIndex] as ChatMessage.User).text.lowercase()
        val results = request.messages.drop(userIndex + 1).filterIsInstance<ChatMessage.Tool>()
        val turn = Turn(text, results)
        return intents.firstNotNullOfOrNull { it(turn) } ?: ChatReply(HELP)
    }

    /** What the script can see: the request and the tool results so far in this request. */
    private class Turn(val text: String, val results: List<ChatMessage.Tool>) {
        fun has(vararg words: String) = words.any { it in text }

        /** The first tool result parsed as JSON (the read step). */
        val read: JsonElement? get() = results.firstOrNull()?.let { runCatching { Json.parseToJsonElement(it.content) }.getOrNull() }

        /** How many proposals have already been rejected. */
        val rejected: Int get() = results.count { it.name == AgentTools.PROPOSE_CHANGES }

        val lastError: JsonObject?
            get() = results.lastOrNull { it.name == AgentTools.PROPOSE_CHANGES }
                ?.let { runCatching { Json.parseToJsonElement(it.content) as? JsonObject }.getOrNull() }
                ?.let { (it["errors"] as? JsonArray)?.firstOrNull() as? JsonObject }

        fun call(name: String, arguments: JsonObject) =
            ChatReply(null, listOf(ToolCall("call_${results.size + 1}", name, arguments)))

        val lastActionError: String?
            get() = results.lastOrNull { it.name == AgentTools.PROPOSE_CHANGES }
                ?.let { runCatching { Json.parseToJsonElement(it.content) as? JsonObject }.getOrNull() }
                ?.let { (it["errors"] as? JsonArray)?.firstOrNull() as? JsonObject }
                ?.let { (it["message"] as? JsonPrimitive)?.content }

        fun search(text: String) = call(
            AgentTools.PREVIEW_QUERY,
            buildJsonObject {
                put(
                    "query",
                    buildJsonObject {
                        put("source", "search")
                        put("params", buildJsonObject { put("text", text) })
                    }
                )
                put("sample", 5)
            },
        )

        /** The row ids of a preview_query result. */
        fun sampleIds(result: ChatMessage.Tool): List<String> =
            ((runCatching { Json.parseToJsonElement(result.content) }.getOrNull() as? JsonObject)?.get("sample") as? JsonArray)
                .orEmpty()
                .mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.content }

        fun perform(summary: String, vararg actions: JsonObject) = call(
            AgentTools.PROPOSE_CHANGES,
            buildJsonObject {
                put("actions", JsonArray(actions.toList()))
                put("summary", summary)
            },
        )

        fun read(scope: String) = call(AgentTools.GET_DEFINITION, buildJsonObject { put("scope", scope) })

        fun propose(summary: String, vararg ops: JsonObject) = call(
            AgentTools.PROPOSE_CHANGES,
            buildJsonObject {
                put("ops", JsonArray(ops.toList()))
                put("summary", summary)
            },
        )

        /** One part of a proposal: kept and checked, but not shown until a call with a summary. */
        fun addPart(part: String, ops: List<JsonObject> = emptyList(), actions: List<JsonObject> = emptyList()) = call(
            AgentTools.PROPOSE_CHANGES,
            buildJsonObject {
                put("part", part)
                if (ops.isNotEmpty()) put("ops", JsonArray(ops))
                if (actions.isNotEmpty()) put("actions", JsonArray(actions))
            },
        )

        /** After a rejected proposal: explain it instead of looping. */
        fun explainRejection(): ChatReply {
            val error = lastError
            return when ((error?.get("code") as? JsonPrimitive)?.content) {
                "no_change" -> ChatReply("It is already set up that way, so there is nothing to change.")

                else -> ChatReply(
                    "I could not make that change here: " +
                        ((error?.get("message") as? JsonPrimitive)?.content ?: "the patch was rejected."),
                )
            }
        }
    }

    /**
     * The usual three turns: read [scope], propose what [ops] builds from it, explain a rejection.
     * [ops] returns null to answer in words instead (a question, or "no such tab").
     */
    private fun readThenPropose(
        turn: Turn,
        scope: String,
        ops: (read: JsonElement?) -> Pair<String, List<JsonObject>>?,
        otherwise: String = HELP,
    ): ChatReply = when {
        turn.results.isEmpty() -> turn.read(scope)

        turn.rejected == 0 -> ops(turn.read)?.let { (summary, list) -> turn.propose(summary, *list.toTypedArray()) }
            ?: ChatReply(otherwise)

        else -> turn.explainRejection()
    }

    private val intents: List<(Turn) -> ChatReply?> = listOf(
        // Things the app has no capability for: say so, do not improvise.
        { turn ->
            when {
                turn.has("download", "offline") ->
                    ChatReply(
                        "Morphix cannot download videos, so I can't add that. I can change how screens, the theme and playback behave."
                    )

                turn.has(" ads", "advert", "sponsor") ->
                    ChatReply("There is no ad or sponsor control in the app, so I can't change that.")

                turn.has("upload", "post a comment", "like the video", "live chat") ->
                    ChatReply("Morphix is not signed in to YouTube, so it cannot upload, comment or like.")

                else -> null
            }
        },

        // A screen and a filled collection in one proposal, built in two parts like a real model
        // would build a workspace: the collection, then the screen, then the summary and checklist.
        { turn ->
            if (!turn.has("chess") || !turn.has("screen") || !turn.has("collection")) return@listOf null
            val proposals = turn.results.filter { it.name == AgentTools.PROPOSE_CHANGES }
            if (proposals.any { it.content.startsWith("{\"ok\":false") }) return@listOf turn.explainRejection()
            if (turn.results.isEmpty()) return@listOf turn.search("chess openings")
            val ids = turn.results.firstNotNullOfOrNull { result -> turn.sampleIds(result).takeIf { it.isNotEmpty() } }.orEmpty()
            if (ids.isEmpty()) return@listOf ChatReply("I found no chess videos, so there is nothing to put on the screen.")
            val source = op(
                "set_data_source",
                "name" to JsonPrimitive("chessResults"),
                "query" to buildJsonObject {
                    put("source", "search")
                    put("params", buildJsonObject { put("text", "chess openings") })
                    put("limit", 20)
                },
            )
            val screen = op(
                "add_screen",
                "screen" to buildJsonObject {
                    put("id", "chess_library")
                    put("title", "Chess")
                    put(
                        "root",
                        buildJsonObject {
                            put("type", "container")
                            put("id", "chess_root")
                            put("kind", "column")
                            put(
                                "children",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "component")
                                            put("id", "chess_list")
                                            put("component", "VideoList")
                                            put("props", buildJsonObject { put("layout", "list") })
                                            put("data", "chessResults")
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            val create = action("collection.create", "id" to "chess-library", "name" to "Chess library")
            // Older kept calls are not resent; the newest result lists every kept part.
            val kept = proposals.lastOrNull()
                ?.let { runCatching { Json.parseToJsonElement(it.content) as? JsonObject }.getOrNull() }
                ?.let { (it["kept"] as? JsonArray)?.size } ?: 0
            when (kept) {
                0 -> turn.addPart(
                    "collection",
                    actions = listOf(create) + ids.map { action("collection.addItem", "collectionId" to "chess-library", "videoId" to it) },
                )

                1 -> turn.addPart("screen", ops = listOf(source, screen))

                // The checklist links each part by its id; no op or action index is needed.
                else -> turn.call(
                    AgentTools.PROPOSE_CHANGES,
                    buildJsonObject {
                        put("summary", "Add a Chess screen and a Chess library collection with ${ids.size} videos")
                        put(
                            "requirements",
                            buildJsonArray {
                                add(requirement("screen", "A Chess screen"))
                                add(requirement("collection", "A Chess library collection"))
                            },
                        )
                    },
                )
            }
        },

        // Collections are user data: they are actions in propose_changes, never a patch op.
        { turn ->
            if (!turn.has("collection") && ADD_TO_COLLECTION.find(turn.text) == null) return@listOf null
            if (turn.results.any { it.name == AgentTools.PROPOSE_CHANGES }) {
                return@listOf ChatReply("I could not do that: " + (turn.lastActionError ?: "the actions were rejected."))
            }
            NAMED_COLLECTION.find(turn.text)?.let { match ->
                val name = match.groupValues[1].trim().replaceFirstChar { it.uppercase() }
                return@listOf turn.perform("Create the collection \"$name\"", action("collection.create", "name" to name))
            }
            COLLECTION_OF.find(turn.text)?.let { match ->
                val topic = match.groupValues[1].trim()
                if (turn.results.isEmpty()) return@listOf turn.search(topic)
                val ids = turn.sampleIds(turn.results.first())
                if (ids.isEmpty()) return@listOf ChatReply("I found no videos for \"$topic\", so I did not create a collection.")
                val name = topic.replaceFirstChar { it.uppercase() }
                val id = "scripted-" + topic.replace(Regex("[^a-z0-9]+"), "-")
                return@listOf turn.perform(
                    "Create \"$name\" with ${ids.size} videos",
                    action("collection.create", "id" to id, "name" to name),
                    *ids.map { action("collection.addItem", "collectionId" to id, "videoId" to it) }.toTypedArray(),
                )
            }
            ADD_TO_COLLECTION.find(turn.text)?.let { match ->
                val topic = match.groupValues[1].trim()
                val wanted = match.groupValues[2].trim()
                when (turn.results.size) {
                    0 -> return@listOf turn.call(AgentTools.LIST_USER_DATA, buildJsonObject { put("kind", "collections") })
                    1 -> return@listOf turn.search(topic)
                }
                val collections = (turn.read as? JsonObject)?.get("collections") as? JsonArray
                val target = collections?.filterIsInstance<JsonObject>()
                    ?.firstOrNull { (it["name"] as? JsonPrimitive)?.content.equals(wanted, ignoreCase = true) }
                    ?: return@listOf ChatReply("You have no collection called \"$wanted\".")
                val id = (target["id"] as JsonPrimitive).content
                val ids = turn.sampleIds(turn.results[1])
                if (ids.isEmpty()) return@listOf ChatReply("I found no videos for \"$topic\".")
                return@listOf turn.perform(
                    "Add ${ids.size} $topic videos to \"${(target["name"] as JsonPrimitive).content}\"",
                    *ids.map { action("collection.addItem", "collectionId" to id, "videoId" to it) }.toTypedArray(),
                )
            }
            null
        },

        // Shorts: hide, show, or ask when the request does not say which.
        { turn ->
            if (!turn.has("short")) return@listOf null
            val hide = turn.has("hide", "remove", "no ", "without", "don't", "dont", "stop", "block", "get rid")
            val show = turn.has("show", "bring", "allow", "unhide", "restore")
            if (!hide && !show) return@listOf ChatReply("Do you want Shorts hidden, or shown again?")
            readThenPropose(turn, "contentRules", { _ ->
                val summary = if (hide) "Hide Shorts in the feed, search, channels and related videos" else "Show Shorts again"
                summary to listOf(op("set_content_rules", "rules" to buildJsonObject { put("hideShorts", hide) }))
            })
        },

        // Card size. "compact" gets one wrong attempt first, then corrects itself from the error.
        { turn ->
            val style = when {
                turn.has("compact", "dense", "smaller", "small card") -> "compact"
                turn.has("large card", "bigger", "big card", "larger") -> "large"
                turn.has("normal card", "standard card", "default card") -> "standard"
                else -> return@listOf null
            }
            fun setStyle(value: String) = turn.propose(
                "Show the Home feed as $style cards",
                op("set_props", "id" to JsonPrimitive("for_you_list"), "props" to buildJsonObject { put("cardStyle", value) }),
            )
            when {
                turn.results.isEmpty() -> turn.read("screen:home")
                turn.rejected == 0 -> setStyle(if (style == "compact") "tiny" else style)
                turn.rejected == 1 && style == "compact" && turn.lastError.code() == "invalid_enum" -> setStyle("compact")
                else -> turn.explainRejection()
            }
        },

        // Section order on Home.
        { turn ->
            val first = turn.has("first", "top", "above")
            val section = when {
                !first -> return@listOf null
                turn.has("continue watching") && !turn.has("for you", "feed") -> "continue_section" to "Continue watching"
                turn.has("for you", "feed", "recommend") -> "for_you_section" to "For you"
                else -> return@listOf null
            }
            readThenPropose(turn, "screen:home", { _ ->
                "Put ${section.second} first on Home" to listOf(
                    op("move", "id" to JsonPrimitive(section.first), "parentId" to JsonPrimitive("home_tab"), "index" to JsonPrimitive(0)),
                )
            })
        },

        // Playback speed.
        { turn ->
            if (!turn.has("speed") && !SPEED.containsMatchIn(turn.text)) return@listOf null
            val speed = SPEED.find(turn.text)?.groupValues?.get(1)?.toFloatOrNull()
                ?: NUMBER.find(turn.text)?.value?.toFloatOrNull()
                ?: return@listOf ChatReply("Which speed should videos start at? For example 1.25x or 1.5x.")
            readThenPropose(turn, "videoScreen", { _ ->
                "Start videos at ${speed}x" to listOf(
                    op(
                        "set_video_screen",
                        "videoScreen" to buildJsonObject {
                            put("player", buildJsonObject { put("defaultSpeed", speed) })
                        }
                    ),
                )
            })
        },

        // Video screen sections.
        { turn ->
            val focus = turn.has("distraction", "focus", "slim", "minimal")
            val comments = turn.has("comment")
            val related = turn.has("related", "recommend", "suggest")
            if (!focus && !comments && !related) return@listOf null
            val show = turn.has("show", "bring", "restore") && !turn.has("hide", "remove", "no ", "without", "don't")
            readThenPropose(turn, "videoScreen", { read ->
                val current = ((read as? JsonObject)?.get("sections") as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content }
                    ?: DEFAULT_SECTIONS
                val named = buildList {
                    if (comments || focus) add("comments")
                    if (related || focus) add("related")
                }
                // Keep the canonical order when adding sections back.
                val sections = if (show) DEFAULT_SECTIONS.filter { it in current || it in named } else current - named.toSet()
                val verb = if (show) "Show" else "Hide"
                "$verb ${named.joinToString(" and ")} on the video screen" to listOf(
                    op(
                        "set_video_screen",
                        "videoScreen" to buildJsonObject {
                            put("sections", buildJsonArray { sections.forEach { add(JsonPrimitive(it)) } })
                        }
                    ),
                )
            })
        },

        // Remove a tab named in the request.
        { turn ->
            if (!turn.has("tab") || !turn.has("remove", "hide", "delete", "get rid")) return@listOf null
            var listed = "the tabs"
            readThenPropose(
                turn,
                "navigation",
                { read ->
                    val navigation = read as? JsonObject
                    val tabs = (navigation?.get("tabs") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
                    listed = tabs.joinToString { it.text("label") ?: it.text("id").orEmpty() }
                    val target = tabs.firstOrNull { tab ->
                        listOfNotNull(tab.text("label"), tab.text("id")).any { it.lowercase() in turn.text }
                    } ?: return@readThenPropose null
                    val remaining = tabs - target
                    if (remaining.isEmpty()) return@readThenPropose null
                    val change = buildJsonObject {
                        put("tabs", JsonArray(remaining))
                        // The app must still open on a screen that is a tab.
                        val start = navigation?.text("startScreen")
                        if (start == null || start == target.text("screen")) {
                            put("startScreen", remaining.first().text("screen").orEmpty())
                        }
                    }
                    "Remove the ${target.text("label") ?: target.text("id")} tab" to listOf(op("set_navigation", "navigation" to change))
                },
                otherwise = "",
            ).let { reply ->
                if (reply.text == "") ChatReply("I could not tell which tab you mean. The tabs are: $listed.") else reply
            }
        },

        // Theme: mode, colour and corners, whichever the request names.
        { turn ->
            val colour = COLOURS.entries.firstOrNull { it.key in turn.text }
            val mode = when {
                turn.has("dark") -> "dark"
                turn.has("light") -> "light"
                turn.has("system theme", "follow the system", "follow system") -> "system"
                else -> null
            }
            val corners = when {
                turn.has("square", "sharp") -> "none"
                turn.has("round") -> "large"
                else -> null
            }
            val font = when {
                turn.has("serif") && !turn.has("sans") -> "serif"
                turn.has("monospace", "mono font", "typewriter") -> "mono"
                turn.has("sans", "normal font", "default font") -> "sans"
                else -> null
            }
            val style = listOf("vibrant", "expressive", "neutral", "monochrome").firstOrNull { it in turn.text }
            val black = when {
                turn.has("true black", "pure black", "amoled", "oled") -> true
                else -> null
            }
            val cards = when {
                turn.has("outlined card", "outline the card", "card outline", "cards an outline", "border around") -> "outlined"
                turn.has("tinted card", "tonal card", "card background", "cards a background") -> "tonal"
                turn.has("flat card", "plain card") -> "flat"
                else -> null
            }
            val named = colour != null || mode != null || corners != null || font != null || style != null || black != null || cards != null
            val about = turn.has("theme", "colour", "color", "corner", "mode", "font", "typeface") || named
            if (!about) return@listOf null
            if (!named) {
                return@listOf ChatReply(
                    "What should the theme look like? You can name a mode (dark, light), a colour (teal, blue, red, purple, green, orange), a colour style (vibrant, neutral, monochrome), corners (rounded, square), a font (serif, mono), true black, or outlined or tinted cards."
                )
            }
            readThenPropose(turn, "theme", { _ ->
                val theme = buildJsonObject {
                    // True black only shows in dark mode, so asking for it implies dark.
                    (mode ?: if (black == true) "dark" else null)?.let { put("mode", it) }
                    colour?.let { put("seedColor", it.value) }
                    if (colour != null || style != null) put("dynamicColor", false)
                    style?.let { put("colorStyle", it) }
                    corners?.let { put("cornerRadius", it) }
                    font?.let { put("fontFamily", it) }
                    black?.let { put("pureBlack", it) }
                    cards?.let { put("cardSurface", it) }
                }
                val words = listOfNotNull(
                    mode,
                    colour?.key,
                    style,
                    corners?.let { if (it == "none") "square corners" else "rounded corners" },
                    font?.let { "$it font" },
                    black?.let { "true black" },
                    cards?.let { "$it cards" },
                )
                "Change the theme: ${words.joinToString()}" to listOf(op("set_theme", "theme" to theme))
            })
        },
    )

    private fun JsonObject?.code(): String? = (this?.get("code") as? JsonPrimitive)?.content

    companion object {
        const val NAME = "Scripted demo model"

        val HELP = """
            I'm a scripted stand-in, not a real AI model, so I only understand a few requests:
            • hide or show Shorts
            • compact, large or standard cards
            • put subscriptions (or Continue watching) first
            • a dark, light, teal, blue… theme, rounded or square corners
            • a serif or mono font, true black, vibrant or monochrome colours, outlined or tinted cards
            • start videos at 1.5x
            • hide comments or related videos, or a distraction-free video screen
            • remove a tab by name
            • create a collection called Weekend, or a collection of chess videos
            • add chess videos to Weekend
            • a Chess screen and a Chess library collection in one change
        """.trimIndent()

        private val SPEED = Regex("""(\d(?:\.\d+)?)\s*x""")
        private val NUMBER = Regex("""\d(?:\.\d+)?""")
        private val DEFAULT_SECTIONS = listOf("player", "info", "description", "comments", "related")
        private val COLOURS = mapOf(
            "teal" to "#00897B",
            "blue" to "#1E88E5",
            "red" to "#E53935",
            "purple" to "#8E24AA",
            "green" to "#43A047",
            "orange" to "#FB8C00",
        )

        private val NAMED_COLLECTION = Regex("""collection (?:called|named) ["']?(.+?)["']?\s*$""")
        private val COLLECTION_OF = Regex("""collection (?:of|with) (.+?) videos""")
        private val ADD_TO_COLLECTION = Regex("""add (?:some )?(.+?) videos to (?:my |the )?(.+?)(?: collection)?\s*$""")

        private fun action(type: String, vararg fields: Pair<String, String>): JsonObject =
            JsonObject(mapOf("type" to JsonPrimitive(type)) + fields.associate { it.first to JsonPrimitive(it.second) })

        private fun requirement(id: String, text: String, vararg by: String): JsonObject = buildJsonObject {
            put("id", id)
            put("text", text)
            put("status", "done")
            put("by", buildJsonArray { by.forEach { add(JsonPrimitive(it)) } })
        }

        private fun op(name: String, vararg fields: Pair<String, JsonElement>): JsonObject =
            JsonObject(mapOf("op" to JsonPrimitive(name)) + fields.toMap())
    }
}
