package com.morphix.agent

import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.CollectionField
import com.morphix.runtime.definition.CollectionFieldType
import com.morphix.runtime.definition.CollectionType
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
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowCondition
import com.morphix.runtime.definition.WorkflowTrigger
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * `add_space`: a whole topic space from one small op. A workspace ("a Rust learning space with
 * progress, recent videos, saved tutorials and auto-update") needs a collection type, collections,
 * up to six data sources, a screen, a tab and a workflow. Small models plan that badly: live runs
 * built one piece per call and ran out of steps. Here the model only *chooses* a topic and which
 * sections it wants; the code writes the ops and actions, which then go through the same checks
 * as any other call. Nothing new is committed: the result is still one card and one Apply.
 *
 * The expansion is ordinary ops (and `add_tab`), so Undo, history and the validator see nothing
 * special, and the model can adjust any piece afterwards with set_props and friends.
 */
internal object SpaceBlock {

    const val OP = "add_space"

    /** What a section shows, and the words in a request part that ask for it. */
    enum class Section(val key: String, val describe: String, val words: List<String>) {
        PROGRESS("progress", "progress bar: lessons done of total", listOf("progress", "track")),
        LESSONS("lessons", "the lessons, filled now with tutorials found by search", listOf("tutorial", "lesson", "course", "learn")),
        RECENT("recent", "videos about the topic in watch history", listOf("recent", "watched", "history")),
        SAVED("saved", "a new saved collection, empty, to save videos into", listOf("saved", "save", "bookmark", "later")),
        FINISHED("finished", "lessons marked done", listOf("finished", "completed", "done")),
        EXPLORE("explore", "search results for the topic", listOf("explore", "discover", "search", "new videos")),
        AUTO("auto", "workflow: a lesson watched to the end is marked done", listOf("automatic", "auto", "update", "finish")),
        ;

        companion object {
            fun of(key: String): Section? = entries.firstOrNull { it.key == key.trim().lowercase() }
        }
    }

    /** Words in a request part that name the space itself (the tab, the screen). */
    private val SPACE_WORDS = listOf("space", "workspace", "tab", "screen", "page", "hub")

    data class Expansion(val ops: List<JsonObject>, val actions: List<JsonObject>, val sections: List<Section>)

    /** The op the model writes, as the reference describes it. */
    const val EXAMPLE =
        "{\"op\":\"add_space\",\"space\":{\"id\":\"rust\",\"title\":\"Rust learning\",\"topic\":\"rust\",\"icon\":\"school\"," +
            "\"sections\":[\"progress\",\"lessons\",\"recent\",\"saved\",\"auto\"]}}"

    fun menu(): String = Section.entries.joinToString("; ") { "${it.key}: ${it.describe}" }

    /**
     * Expands one add_space op. [collections] are the user's collection ids: an existing collection
     * is reused, never created again or refilled.
     */
    fun expand(
        op: JsonObject,
        index: Int,
        base: Experience,
        collections: Set<String>,
    ): Pair<Expansion?, List<DefinitionError>> {
        // Models also write the fields beside "op" instead of inside "space".
        val space = (op["space"] as? JsonObject) ?: JsonObject(op - "op")
        fun problem(code: String, message: String, hint: String = "For example $EXAMPLE") =
            null to listOf(DefinitionError(code, "ops[$index]", message, hint))

        val topic = space.text("topic") ?: space.text("title") ?: return problem("invalid_op", "add_space needs a topic.")
        val id = slug(space.text("id") ?: topic)
        if (id.isEmpty()) return problem("invalid_op", "add_space needs an id of letters or digits.")
        val title = space.text("title") ?: topic.replaceFirstChar { it.uppercase() }
        val label = space.text("label") ?: topic.replaceFirstChar { it.uppercase() }.take(MAX_LABEL)
        val icon = space.text("icon") ?: "school"
        if (icon !in ICONS) return problem("unknown_icon", "There is no tab icon '$icon'.", "Icons: ${ICONS.joinToString()}.")
        val wanted = when (val raw = space["sections"]) {
            // A section is a name; models also write {"type":"saved","title":...}, so the name is read from it.
            is JsonArray -> raw.mapNotNull { item ->
                (item as? JsonPrimitive)?.contentOrNull
                    ?: (item as? JsonObject)?.let { obj -> SECTION_KEYS.firstNotNullOfOrNull { obj.text(it) } ?: "?" }
            }

            is JsonPrimitive -> raw.contentOrNull.orEmpty().split(',', ' ').filter(String::isNotBlank)

            else -> emptyList()
        }
        val unknown = wanted.filter { Section.of(it) == null }
        if (unknown.isNotEmpty()) {
            return problem("unknown_section", "Unknown section ${unknown.joinToString { "'$it'" }}.", "Sections: ${menu()}.")
        }
        val sections = wanted.mapNotNull(Section::of).distinct()
            .ifEmpty { listOf(Section.PROGRESS, Section.LESSONS, Section.RECENT, Section.AUTO) }
        if (sections == listOf(Section.AUTO)) {
            return problem("invalid_op", "A space needs at least one section to show.", "Sections: ${menu()}.")
        }
        val screenId = "${id.replace('-', '_')}_space"
        if (base.screens.any { it.id == screenId }) {
            return problem(
                "space_exists",
                "There is already a '$screenId' screen.",
                "Give the space another id, or change that screen with set_props."
            )
        }

        val name = topic.replaceFirstChar { it.uppercase() }
        val tracked = sections.any { it in TRACK_SECTIONS }
        val type = "$id-track"
        val track = "$id-learning"
        val saved = "$id-saved"
        val source = id.replace('-', '_')
        val ops = mutableListOf<PatchOp>()
        val actions = mutableListOf<JsonObject>()
        if (tracked) {
            ops += PatchOp.UpsertCollectionType(
                CollectionType(
                    id = type,
                    name = "$name track",
                    fields = listOf(CollectionField("status", CollectionFieldType.Enum, listOf("to_learn", "learning", "done"))),
                ),
            )
            ops += PatchOp.SetDataSource(
                "${source}_lessons",
                QuerySpec.of(Sources.COLLECTION, params = mapOf("collectionId" to track), sort = SortSpec("position"), limit = 100),
            )
            if (track !in collections) {
                actions += buildJsonObject {
                    put("type", "collection.create")
                    put("id", track)
                    put("name", "$name learning")
                    put("collectionType", type)
                }
                val fill = (space["fill"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: DEFAULT_FILL
                if (fill > 0) {
                    actions += buildJsonObject {
                        put("type", AgentTools.FILL_ACTION)
                        put("collectionId", track)
                        put(
                            "query",
                            buildJsonObject {
                                put("source", Sources.SEARCH)
                                put("params", buildJsonObject { put("text", space.text("search") ?: "$topic tutorial") })
                            },
                        )
                        put("count", fill.coerceAtMost(MAX_FILL))
                        put("fields", buildJsonObject { put("status", "to_learn") })
                    }
                }
            }
        }

        val children = mutableListOf<Node>()
        fun section(key: String, heading: String, child: Node) {
            children += Node.Container("${screenId}_$key", ContainerKind.Section, title = heading, children = listOf(child))
        }
        fun list(key: String, data: String, empty: String) = Node.Component(
            "${screenId}_${key}_list",
            ComponentNames.VIDEO_LIST,
            buildJsonObject {
                put("layout", "list")
                put("whenEmpty", "message")
                put("emptyMessage", empty)
            },
            data = data,
        )
        sections.forEach { section ->
            when (section) {
                Section.PROGRESS -> section(
                    "progress",
                    "Progress",
                    Node.Component(
                        "${screenId}_progress_bar",
                        ComponentNames.COLLECTION_PROGRESS,
                        buildJsonObject { put("label", "Lessons done") },
                        data = "${source}_lessons",
                    ),
                )

                Section.LESSONS -> section("lessons", "Lessons", list("lessons", "${source}_lessons", "No $name lessons yet."))

                Section.RECENT -> {
                    ops +=
                        PatchOp.SetDataSource("${source}_recent", QuerySpec.of(Sources.HISTORY, params = mapOf("q" to topic), limit = 20))
                    section("recent", "Recently watched", list("recent", "${source}_recent", "No recently watched $name videos."))
                }

                Section.SAVED -> {
                    if (saved !in collections) {
                        actions += buildJsonObject {
                            put("type", "collection.create")
                            put("id", saved)
                            put("name", "$name saved")
                        }
                    }
                    ops += PatchOp.SetDataSource(
                        "${source}_saved",
                        QuerySpec.of(Sources.COLLECTION, params = mapOf("collectionId" to saved), sort = SortSpec("position"), limit = 50),
                    )
                    section("saved", "Saved", list("saved", "${source}_saved", "Save $name videos to see them here."))
                }

                Section.FINISHED -> {
                    ops += PatchOp.SetDataSource(
                        "${source}_finished",
                        QuerySpec.of(
                            Sources.COLLECTION,
                            params = mapOf("collectionId" to track),
                            filters = VideoFilters(fieldEquals = mapOf("status" to "done")),
                            sort = SortSpec("position"),
                            limit = 50,
                        ),
                    )
                    section("finished", "Finished", list("finished", "${source}_finished", "Finish a lesson and it will appear here."))
                }

                Section.EXPLORE -> {
                    ops += PatchOp.SetDataSource(
                        "${source}_explore",
                        QuerySpec.of(Sources.SEARCH, params = mapOf("text" to (space.text("search") ?: topic)), limit = 20),
                    )
                    section("explore", "Explore", list("explore", "${source}_explore", "Nothing found for $topic."))
                }

                Section.AUTO -> ops += PatchOp.UpsertWorkflow(
                    Workflow(
                        id = "$type-status",
                        name = "Mark a $name lesson done when it finishes",
                        trigger = WorkflowTrigger("playback.completed"),
                        conditions = listOf(WorkflowCondition.InCollectionOfType(type)),
                        actions = listOf(
                            ActionSpec(
                                "item.setField",
                                buildJsonObject {
                                    put("collectionId", buildJsonObject { put("ref", "event.collectionId") })
                                    put("videoId", buildJsonObject { put("ref", "event.videoId") })
                                    put("key", "status")
                                    put("value", "done")
                                },
                            ),
                        ),
                    ),
                )
            }
        }
        ops += PatchOp.AddScreen(Screen(screenId, title, Node.Container("${screenId}_root", ContainerKind.Column, children = children)))

        val encoded = ops.map { DefinitionJson.encodeToJsonElement(PatchOp.serializer(), it).jsonObject }
        val tab = buildJsonObject {
            put("op", "add_tab")
            put(
                "tab",
                buildJsonObject {
                    put("id", id)
                    put("screen", screenId)
                    put("label", label)
                    put("icon", icon)
                },
            )
        }
        return Expansion(encoded + tab, actions, sections) to emptyList()
    }

    /**
     * The request parts a space answers, by their words: "learning progress" → progress, "saved
     * tutorials" → saved. Used to tag the call when the model gave no part, so the progress list
     * shows only what is really left (for example "topics not yet covered").
     */
    fun answers(parts: List<String>, sections: List<Section>): List<String> = parts.withIndex().filter { (_, text) ->
        val words = text.lowercase()
        SPACE_WORDS.any { it in words } || sections.any { section -> section.words.any { it in words } }
    }.map { (index, _) -> (index + 1).toString() }

    private fun slug(value: String): String =
        value.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(MAX_ID)

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

    private val ICONS: List<String> = TabIcon.serializer().descriptor.elementNames.toList()
    private val SECTION_KEYS = listOf("type", "kind", "section", "key", "name")
    private val TRACK_SECTIONS = setOf(Section.PROGRESS, Section.LESSONS, Section.FINISHED, Section.AUTO)
    private const val DEFAULT_FILL = 8
    private const val MAX_FILL = 25
    private const val MAX_ID = 24
    private const val MAX_LABEL = 12
}
