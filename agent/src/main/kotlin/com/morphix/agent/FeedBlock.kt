package com.morphix.agent

import com.morphix.agent.PathBlock.text
import com.morphix.core.api.Sources
import com.morphix.core.api.TopicParams
import com.morphix.core.api.VideoFilters
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DefinitionJson
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.QuerySpec
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.components
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * `add_feed`: a feed about one subject, or a change to one. The model names what to search for and
 * whose videos belong in it; the code writes the `topic` data source, the list and its place. Models
 * that wrote these ops themselves made a feed from one search phrase, and spent most of their
 * steps on the screen instead of on what lands in it.
 */
internal object FeedBlock {

    const val OP = "add_feed"
    private const val LIMIT = 50
    private const val MAX_LABEL = 12

    const val EXAMPLE =
        "{\"op\":\"add_feed\",\"feed\":{\"id\":\"rust\",\"title\":\"Rust programming\",\"label\":\"Rust\",\"icon\":\"explore\"," +
            "\"searches\":[\"rust programming language\",\"rust language news\",\"rust async tokio\"],\"channels\":[\"<id or name>\"],\"uploaded\":\"month\"}}"

    fun sourceOf(id: String) = "${id.replace('-', '_')}_feed"

    fun expand(op: JsonObject, index: Int, base: Experience): Pair<List<JsonObject>?, List<DefinitionError>> {
        val feed = (op["feed"] as? JsonObject) ?: JsonObject(op - "op")
        fun problem(code: String, message: String, hint: String = "For example $EXAMPLE") =
            null to listOf(DefinitionError(code, "ops[$index]", message, hint))

        val id = PathBlock.slug(feed.text("id") ?: feed.text("title").orEmpty()).removeSuffix("-feed")
        if (id.isEmpty()) return problem("invalid_op", "add_feed needs an id or a title of letters or digits.")
        val params = buildMap {
            listOf(TopicParams.SEARCHES, TopicParams.CHANNELS).forEach { key ->
                TopicParams.list(joined(feed[key])).takeIf { it.isNotEmpty() }?.let { put(key, TopicParams.joined(it)) }
            }
            feed.text(TopicParams.UPLOADED)?.let { put(TopicParams.UPLOADED, it) }
        }
        TopicParams.problems(params).firstOrNull()?.let { (_, message, hint) -> return problem("invalid_feed", message, hint) }
        val filters = (feed["filters"] as? JsonObject)?.let { given ->
            runCatching { AgentTools.LenientJson.decodeFromJsonElement(VideoFilters.serializer(), given) }
                .getOrElse {
                    return problem("invalid_feed", "The filters are not readable.", "Use the video filters of get_capabilities(sources).")
                }
        } ?: VideoFilters()
        val source = sourceOf(id)
        val data = PatchOp.SetDataSource(
            source,
            QuerySpec.of(Sources.TOPIC, params, if (filters.isShort == null) filters.copy(isShort = false) else filters, limit = LIMIT),
        )
        // The feed is there already: only what lands in it changes, so its place and look stay.
        if (source in base.dataSources) return listOf(encode(data)) to emptyList()

        // Asked to change a feed, a model may make up an id: a second tab of the same name is never what was meant.
        val title = feed.text("title")
        base.screens.firstOrNull {
            it.id.endsWith("_feed") && it.id in base.dataSources && it.title.equals(title, ignoreCase = true)
        }?.let {
            return problem(
                "feed_exists",
                "There is already a feed '$title'.",
                "To change it send its id: \"${it.id.removeSuffix("_feed")}\"."
            )
        }
        if (title == null) return problem("invalid_op", "A new feed needs a title.")
        val icon = feed.text("icon") ?: "explore"
        if (icon !in
            PathBlock.ICONS
        ) {
            return problem("unknown_icon", "There is no tab icon '$icon'.", "Icons: ${PathBlock.ICONS.joinToString()}.")
        }
        val label = (feed.text("label") ?: title).take(MAX_LABEL).trim()
        val list = Node.Component(
            "${source}_list",
            ComponentNames.VIDEO_LIST,
            buildJsonObject {
                put("layout", "list")
                put("cardStyle", "feed")
                put("paginate", true)
                put("whenEmpty", "message")
                put("emptyMessage", "Nothing new found. Pull to refresh.")
            },
            data = source,
            // "Not interested" and "Don't recommend channel", as on For you: this feed heeds them too.
            itemActions = base.screens.flatMap {
                it.root.components()
            }.firstOrNull { it.id == DefaultIds.FOR_YOU_LIST }?.itemActions.orEmpty(),
        )
        if (feed.text("place") == "home") {
            val chip = Node.Container("${source}_section", ContainerKind.Section, title = label, children = listOf(list))
            return listOf(encode(data), encode(PatchOp.Insert(parentId = DefaultIds.HOME_ROOT, node = chip))) to emptyList()
        }
        if (base.navigation.tabs.size >= PathBlock.MAX_TABS) {
            return problem(
                "tabs_full",
                "The bottom bar already has ${PathBlock.MAX_TABS} tabs.",
                "Add \"place\":\"home\" to put the feed beside the feeds at the top of Home, and say so in the summary.",
            )
        }
        val screen = Screen(source, title, Node.Container("${source}_root", ContainerKind.Column, children = listOf(list)))
        val tab = buildJsonObject {
            put("op", "add_tab")
            put(
                "tab",
                buildJsonObject {
                    put("id", id)
                    put("screen", source)
                    put("label", label)
                    put("icon", icon)
                },
            )
        }
        return listOf(encode(data), encode(PatchOp.AddScreen(screen)), tab) to emptyList()
    }

    /** Topic params as the source takes them; models also write the lists as arrays. */
    fun joined(value: JsonElement?): String = when (value) {
        is JsonArray -> TopicParams.joined(value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
        is JsonPrimitive -> value.contentOrNull.orEmpty()
        else -> ""
    }

    private fun encode(op: PatchOp): JsonObject = DefinitionJson.encodeToJsonElement(PatchOp.serializer(), op).jsonObject
}
