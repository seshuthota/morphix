package com.morphix.agent

import com.morphix.core.api.Row
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DefinitionJson
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.QuerySpec
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.TabIcon
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * `add_path`: a guide to learning something, topic by topic in order, with chosen videos for each.
 *
 * A space ([SpaceBlock]) fills one list from one search, so it knows no topics and no order; a course
 * built from it held the same videos in every topic. Here the model does what it is good at, naming
 * the topics, ordering them and picking among real candidates (`find_lessons`), and the code writes
 * the collection, the screen and the tab.
 *
 * All lessons are in one collection, in order, each with its topic in the [TOPIC] field. One list
 * groups them by it, so a path takes two data sources however long it is, and a lesson or a topic
 * added later is an item with that field, not a layout change.
 */
internal object PathBlock {

    const val OP = "add_path"

    /** The collection field that says which topic a lesson belongs to. */
    const val TOPIC = "topic"
    private const val WHY = "why"

    const val MAX_TOPICS = 12
    const val MAX_PER_TOPIC = 4

    /** As many as one list shows. */
    private const val MAX_LESSONS = 50
    private const val MAX_ID = 24
    private const val MAX_LABEL = 12
    private const val MAX_TITLE = 70
    private const val MAX_WHY = 160

    const val EXAMPLE =
        "{\"op\":\"add_path\",\"path\":{\"id\":\"inference\",\"title\":\"Inference engineering\",\"label\":\"Inference\",\"topics\":[" +
            "{\"title\":\"How a GPU runs a model\",\"why\":\"Everything later builds on memory and compute.\",\"videoIds\":[\"<id>\",\"<id>\"]}]}}"

    data class Expansion(val ops: List<JsonObject>, val actions: List<JsonObject>)

    private data class Topic(val title: String, val why: String?, val videoIds: List<String>)

    /** Expands one add_path op. [shown] are the videos the model was shown, by id. */
    fun expand(
        op: JsonObject,
        index: Int,
        base: Experience,
        collections: Set<String>,
        shown: Map<String, Row.Video>,
    ): Pair<Expansion?, List<DefinitionError>> {
        val path = (op["path"] as? JsonObject) ?: JsonObject(op - "op")
        fun problem(code: String, message: String, hint: String = "For example $EXAMPLE") =
            null to listOf(DefinitionError(code, "ops[$index]", message, hint))

        val title = path.text("title") ?: return problem("invalid_op", "add_path needs a title.")
        val id = slug(path.text("id") ?: title)
        if (id.isEmpty()) return problem("invalid_op", "add_path needs an id of letters or digits.")
        val icon = path.text("icon") ?: "school"
        if (icon !in ICONS) return problem("unknown_icon", "There is no tab icon '$icon'.", "Icons: ${ICONS.joinToString()}.")

        val topics = (path["topics"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { topic ->
            Topic(
                title = topic.text("title").orEmpty().shortened(MAX_TITLE),
                why = topic.text("why")?.shortened(MAX_WHY),
                videoIds = (topic["videoIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.distinct(),
            )
        }
        topicProblem(topics, shown, "ops[$index]")?.let { return null to listOf(it) }

        val screenId = "${id.replace('-', '_')}_path"
        val collection = "$id-path"
        if (base.screens.any { it.id == screenId } || collection in collections) {
            return problem(
                "path_exists",
                "There is already a path '$id'.",
                "Give this one another id. To extend the one there is: collection.addItem to '$collection' with " +
                    "fields {\"$TOPIC\":\"<topic>\"}; a new topic name starts a new step.",
            )
        }
        if (base.navigation.tabs.size >= MAX_TABS) {
            return problem(
                "tabs_full",
                "The bottom bar already has $MAX_TABS tabs, so this path would have no place.",
                "Ask the user which tab it may take the place of.",
            )
        }

        val source = id.replace('-', '_')
        fun lessons(filters: VideoFilters = VideoFilters(), limit: Int = MAX_LESSONS) =
            QuerySpec.of(Sources.COLLECTION, params = mapOf("collectionId" to collection), filters = filters, sort = ORDER, limit = limit)

        val ops = mutableListOf<PatchOp>(
            PatchOp.SetDataSource("${source}_path_all", lessons()),
            PatchOp.SetDataSource("${source}_path_next", lessons(VideoFilters(watchState = WatchState.Unwatched), limit = 1)),
        )
        val children = mutableListOf<Node>(
            Node.Component(
                "${screenId}_progress",
                ComponentNames.COLLECTION_PROGRESS,
                buildJsonObject { put("label", "Lessons done") },
                data = "${source}_path_all",
            ),
            Node.Container(
                "${screenId}_next",
                ContainerKind.Section,
                title = "Up next",
                children = listOf(
                    Node.Component(
                        "${screenId}_next_list",
                        ComponentNames.VIDEO_LIST,
                        buildJsonObject {
                            put("layout", "list")
                            put("cardStyle", "large")
                            put("whenEmpty", "message")
                            put("emptyMessage", "You have started every lesson.")
                        },
                        data = "${source}_path_next",
                    ),
                ),
            ),
        )
        children += Node.Component(
            "${screenId}_lessons",
            ComponentNames.VIDEO_LIST,
            buildJsonObject {
                put("layout", "list")
                put("cardStyle", "compact")
                put("groupByField", TOPIC)
                put("numberGroups", true)
                put("maxItems", MAX_LESSONS)
                put("whenEmpty", "message")
                put("emptyMessage", "No lessons yet.")
            },
            data = "${source}_path_all",
        )
        ops += PatchOp.AddScreen(Screen(screenId, title, Node.Container("${screenId}_root", ContainerKind.Column, children = children)))

        val tab = buildJsonObject {
            put("op", "add_tab")
            put(
                "tab",
                buildJsonObject {
                    put("id", id)
                    put("screen", screenId)
                    put("label", (path.text("label") ?: title).take(MAX_LABEL).trim())
                    put("icon", icon)
                },
            )
        }
        val actions = buildList {
            add(
                buildJsonObject {
                    put("type", "collection.create")
                    put("id", collection)
                    put("name", title)
                },
            )
            topics.forEach { topic ->
                topic.videoIds.forEachIndexed { at, videoId ->
                    add(
                        buildJsonObject {
                            put("type", "collection.addItem")
                            put("collectionId", collection)
                            put("videoId", videoId)
                            put(
                                "fields",
                                buildJsonObject {
                                    put(TOPIC, topic.title)
                                    // Shown once under the topic's heading, so only its first lesson carries it.
                                    topic.why?.takeIf { at == 0 }?.let { put(WHY, it) }
                                },
                            )
                        },
                    )
                }
            }
        }
        return Expansion(ops.map { DefinitionJson.encodeToJsonElement(PatchOp.serializer(), it).jsonObject } + tab, actions) to emptyList()
    }

    /** What is wrong with the topics, or null: a guide needs steps, a real video for each, and none twice. */
    private fun topicProblem(topics: List<Topic>, shown: Map<String, Row.Video>, at: String): DefinitionError? {
        val again = topics.groupingBy { it.title.lowercase() }.eachCount().filterValues { it > 1 }.keys
        val unknown = topics.flatMap { it.videoIds }.filter { it !in shown }.distinct()
        val empty = topics.filter { it.videoIds.isEmpty() }
        val full = topics.filter { it.videoIds.size > MAX_PER_TOPIC }
        val twice = topics.flatMap { it.videoIds }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        return when {
            topics.size !in 2..MAX_TOPICS ->
                DefinitionError("invalid_topics", at, "A path has 2 to $MAX_TOPICS topics, not ${topics.size}.", "For example $EXAMPLE")

            topics.any { it.title.isEmpty() } || again.isNotEmpty() ->
                DefinitionError("invalid_topics", at, "Every topic needs a title of its own.", "Name each step by what it teaches.")

            unknown.isNotEmpty() ->
                DefinitionError(
                    "unknown_video",
                    at,
                    "Not videos you were shown: ${unknown.joinToString()}.",
                    "Pick from the candidates find_lessons returns.",
                )

            empty.isNotEmpty() ->
                DefinitionError(
                    "topic_without_video",
                    at,
                    "No video for ${empty.joinToString { "\"${it.title}\"" }}.",
                    "Pick one from find_lessons, search that topic with other words, or leave it out and say so in the summary.",
                )

            full.isNotEmpty() ->
                DefinitionError(
                    "too_many_videos",
                    at,
                    "More than $MAX_PER_TOPIC videos for ${full.joinToString { "\"${it.title}\"" }}.",
                    "Keep the best one to three: the user wants a guide, not everything there is.",
                )

            twice.isNotEmpty() ->
                DefinitionError(
                    "video_in_two_topics",
                    at,
                    "In more than one topic: ${twice.joinToString { "\"${shown[it]?.title ?: it}\"" }}.",
                    "Keep each video in the topic it teaches best and pick another for the other one.",
                )

            else -> null
        }
    }

    private fun slug(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(MAX_ID).trim('-')

    /** Text over [max] characters ends after a word, not inside one. */
    fun String.shortened(max: Int): String =
        if (length <= max) this else take(max).substringBeforeLast(' ').trimEnd(',', ';', ':', '-', '—', ' ') + "…"

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

    private val ORDER = SortSpec("position")
    private val ICONS: List<String> = TabIcon.serializer().descriptor.let { d -> List(d.elementsCount, d::getElementName) }
    private const val MAX_TABS = 5
}
