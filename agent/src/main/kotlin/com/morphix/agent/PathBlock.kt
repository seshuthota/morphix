package com.morphix.agent

import com.morphix.core.api.Row
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DefinitionJson
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Limits
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.QuerySpec
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.TabIcon
import com.morphix.runtime.definition.query
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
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
    const val WHY = "why"
    private const val SCREEN = "_path"

    const val MAX_TOPICS = 12
    const val MAX_PER_TOPIC = 4

    /** Room for easier videos added to a topic that is full. */
    const val MAX_PER_CHANGED_TOPIC = 6

    /** As many as one list shows. */
    private const val MAX_LESSONS = 50
    private const val MAX_ID = 24
    private const val MAX_TITLE = 70
    private const val MAX_WHY = 160

    const val CHANGE_OP = "change_path"
    const val CHANGE_EXAMPLE =
        "{\"op\":\"change_path\",\"path\":{\"id\":\"inference\",\"topics\":[{\"title\":\"How a GPU runs a model\"}," +
            "{\"title\":\"KV cache\",\"why\":\"It decides how much fits.\",\"videoIds\":[\"<id>\"]}]}}"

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

        val topics = topicsOf(path)
        topicProblem(topics, shown, "ops[$index]")?.let { return null to listOf(it) }

        val screenId = "${id.replace('-', '_')}_path"
        val collection = "$id-path"
        if (base.screens.any { it.id == screenId } || collection in collections) {
            return problem(
                "path_exists",
                "There is already a path '$id'.",
                "Give this one another id. To change the one there is read get_capabilities(paths).",
            )
        }
        if (base.navigation.tabs.size >= MAX_TABS) {
            return problem(
                "tabs_full",
                "There are $MAX_TABS tabs already, so this path would have no place.",
                "Ask the user which tab it may take the place of.",
            )
        }

        val source = id.replace('-', '_')
        fun lessons(filters: VideoFilters = VideoFilters(), limit: Int = MAX_LESSONS) =
            QuerySpec.of(Sources.COLLECTION, params = mapOf("collectionId" to collection), filters = filters, sort = ORDER, limit = limit)

        val ops = mutableListOf<PatchOp>(
            PatchOp.SetDataSource("${source}_path_all", lessons()),
            PatchOp.SetDataSource("${source}_path_next", lessons(VideoFilters(completed = false), limit = 1)),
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
                            put("emptyMessage", "You have finished every lesson.")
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
                    put("label", tabLabel(path.text("label") ?: title))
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

    private fun topicsOf(path: JsonObject): List<Topic> = (path["topics"] as? JsonArray).orEmpty().map { element ->
        val topic = element as? JsonObject
        Topic(
            title = (topic?.text("title") ?: (element as? JsonPrimitive)?.contentOrNull).orEmpty().trim().shortened(MAX_TITLE),
            why = topic?.text("why")?.shortened(MAX_WHY),
            videoIds = (topic?.get("videoIds") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.distinct(),
        )
    }

    /** A path in the layout: its id, title and the collection with its lessons. */
    data class Existing(val id: String, val title: String, val collection: String)

    /** [lessons] is the path once [actions] have run. */
    data class Change(val collection: String, val actions: List<JsonObject>, val lessons: List<Row.Video>)

    fun existing(base: Experience): List<Existing> = base.screens.filter { it.id.endsWith(SCREEN) }.mapNotNull { screen ->
        val source = screen.id.removeSuffix(SCREEN)
        val collection = base.query("${source}${SCREEN}_all", emptyMap())?.params?.get("collectionId") ?: return@mapNotNull null
        Existing(source.replace('_', '-'), screen.title, collection)
    }

    /**
     * Expands one change_path op into data actions. The model writes the whole path as it should be:
     * a topic by its title alone keeps its videos, one left out goes. The code works out what that
     * removes, adds and moves, so shorter, easier, reordered and swapped are all the same op.
     * [lessons] are the path's videos now, in order, and [drafted] how an earlier part of the same
     * request left them; the actions go from the first to the wanted, so they replace that part's.
     */
    fun change(
        op: JsonObject,
        index: Int,
        path: Existing,
        lessons: List<Row.Video>,
        shown: Map<String, Row.Video>,
        drafted: List<Row.Video> = lessons,
    ): Pair<Change?, List<DefinitionError>> {
        val now = drafted.groupBy { it.fields[TOPIC].orEmpty() }
        fun of(title: String) = now.entries.firstOrNull { it.key.equals(title, ignoreCase = true) }?.value.orEmpty()
        val topics = topicsOf((op["path"] as? JsonObject) ?: JsonObject(op - "op")).map { topic ->
            val before = of(topic.title)
            topic.copy(
                why = topic.why ?: before.firstNotNullOfOrNull { it.fields[WHY]?.ifEmpty { null } },
                videoIds = topic.videoIds.ifEmpty { before.map { it.id } },
            )
        }
        val known = shown + lessons.associateBy { it.id }
        topicProblem(topics, known, "ops[$index]", least = 1, most = MAX_PER_CHANGED_TOPIC)?.let { return null to listOf(it) }

        val wanted = topics.flatMap { topic ->
            topic.videoIds.mapIndexed { at, id ->
                id to mapOf(TOPIC to topic.title, WHY to topic.why.orEmpty().takeIf { at == 0 }.orEmpty())
            }
        }
        val had = lessons.map { it.id to mapOf(TOPIC to it.fields[TOPIC].orEmpty(), WHY to it.fields[WHY].orEmpty()) }
        if (wanted == had) {
            return null to listOf(
                DefinitionError(
                    "no_change",
                    "ops[$index]",
                    "The path is already like that.",
                    "Leave out a topic, or give videoIds to change one."
                ),
            )
        }
        val after = wanted.map { (id, values) -> known.getValue(id).copy(fields = values) }
        val ids = wanted.map { it.first }.toSet()
        val old = had.map { it.first }.toSet()
        fun action(type: String, fields: JsonObjectBuilder.() -> Unit) = buildJsonObject {
            put("type", type)
            put("collectionId", path.collection)
            fields()
        }
        fun JsonObjectBuilder.fields(values: Map<String, String>) =
            put("fields", JsonObject(values.filterValues { it.isNotEmpty() }.mapValues { JsonPrimitive(it.value) }))
        val actions = (old - ids).map { id -> action("collection.removeItem") { put("videoId", id) } } +
            wanted.filter { it.first !in old }.map { (id, values) ->
                action("collection.addItem") {
                    put("videoId", id)
                    fields(values)
                }
            }
        // Leaving lessons out keeps the order of the rest, so nothing is left to arrange.
        if (wanted == had.filter { it.first in ids }) return Change(path.collection, actions, after) to emptyList()
        val arranged = action("collection.arrange") {
            put(
                "items",
                JsonArray(
                    wanted.map { (id, values) ->
                        buildJsonObject {
                            put("videoId", id)
                            // Also the empty ones: a lesson that is no longer the first of its topic loses its "why".
                            put("fields", JsonObject(values.mapValues { JsonPrimitive(it.value) }))
                        }
                    },
                ),
            )
        }
        return Change(path.collection, actions + arranged, after) to emptyList()
    }

    /** What is wrong with the topics, or null: a guide needs steps, a real video for each, and none twice. */
    private fun topicProblem(
        topics: List<Topic>,
        shown: Map<String, Row.Video>,
        at: String,
        least: Int = 2,
        most: Int = MAX_PER_TOPIC
    ): DefinitionError? {
        val again = topics.groupingBy { it.title.lowercase() }.eachCount().filterValues { it > 1 }.keys
        val unknown = topics.flatMap { it.videoIds }.filter { it !in shown }.distinct()
        val empty = topics.filter { it.videoIds.isEmpty() }
        val full = topics.filter { it.videoIds.size > most }
        val twice = topics.flatMap { it.videoIds }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        return when {
            topics.size !in least..MAX_TOPICS ->
                DefinitionError(
                    "invalid_topics",
                    at,
                    "A path has $least to $MAX_TOPICS topics, not ${topics.size}.",
                    "For example $EXAMPLE"
                )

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
                    "More than $most videos for ${full.joinToString { "\"${it.title}\"" }}.",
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

    fun slug(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(MAX_ID).trim('-')

    /** Text over [max] characters ends after a word, not inside one. */
    fun String.shortened(max: Int): String =
        if (length <= max) this else take(max).substringBeforeLast(' ').trimEnd(',', ';', ':', '-', '—', ' ') + "…"

    /** A tab's name: as many whole words as fit, not ending on one that only leads to the next ("Chess openings for"). */
    fun tabLabel(name: String): String {
        val clean = name.trim()
        if (clean.length <= Limits.MAX_TAB_LABEL) return clean
        val words = clean.take(Limits.MAX_TAB_LABEL + 1).substringBeforeLast(' ', "").split(' ')
            .dropLastWhile { it.trim(',', ';', ':', '-', '—', '&').lowercase() in JOINING_WORDS }
        return words.joinToString(" ").trimEnd(',', ';', ':').ifEmpty { clean.take(Limits.MAX_TAB_LABEL).trim() }
    }

    private val JOINING_WORDS = setOf("", "a", "an", "and", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with")

    fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

    private val ORDER = SortSpec("position")
    val ICONS: List<String> = TabIcon.serializer().descriptor.let { d -> List(d.elementsCount, d::getElementName) }
    const val MAX_TABS = Limits.MAX_TABS
}
