package com.morphix.runtime.definition

import com.morphix.core.api.RowType
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The type of a component prop. Everything an agent may write is one of these. */
sealed interface PropType {
    data object Bool : PropType

    data class IntRange(val min: Int, val max: Int) : PropType

    data class Enum(val values: List<String>) : PropType

    data class Text(val maxLength: Int) : PropType

    /** `{label, action: ActionSpec}`: a labelled button that runs an action. */
    data class LabelledAction(val maxLabelLength: Int = 40) : PropType
}

data class PropDescriptor(
    val name: String,
    val type: PropType,
    /** Null means "absent by default" (only for optional object/text props). */
    val default: JsonElement?,
    val description: String,
)

/**
 * What a component is, what it accepts and what it means. The registry is the single authority:
 * the renderer, validator, JSON Schema generator and the agent all read it.
 */
data class ComponentDescriptor(
    val name: String,
    val description: String,
    val props: List<PropDescriptor>,
    /** Row types the bound data source may produce. Empty when the component takes no data. */
    val rowTypes: Set<RowType> = emptySet(),
    val requiresData: Boolean = false,
    /** Whether `onItemClick` is meaningful. */
    val itemClick: Boolean = false,
    /** What a tap does when `onItemClick` is absent. */
    val defaultItemClick: ActionSpec? = null,
    /** Refs an action on this component may use (resolved from the tapped row). */
    val itemRefs: Set<String> = emptySet(),
) {
    fun prop(name: String): PropDescriptor? = props.firstOrNull { it.name == name }
}

/** Container kinds and which optional fields each accepts. */
data class ContainerDescriptor(
    val kind: ContainerKind,
    val description: String,
    val acceptsTitle: Boolean = false,
    val requiresTitle: Boolean = false,
    val acceptsColumns: Boolean = false,
)

object ComponentNames {
    const val VIDEO_LIST = "VideoList"
    const val SEARCH_BAR = "SearchBar"
    const val TEXT = "Text"
    const val SPACER = "Spacer"
}

object Refs {
    const val PREFIX = "item."

    /** Fields of a video row an action may reference. */
    val videoItem: Set<String> = setOf(
        "item.id",
        "item.url",
        "item.title",
        "item.channelId",
        "item.channelUrl",
    )
}

object ComponentRegistry {

    const val MAX_TEXT_LENGTH = 200
    const val MAX_SECTION_TITLE = 60
    const val MAX_EMPTY_MESSAGE = 200
    const val MAX_PLACEHOLDER = 60

    private fun bool(name: String, default: Boolean, description: String) =
        PropDescriptor(name, PropType.Bool, JsonPrimitive(default), description)

    private fun enum(name: String, values: List<String>, default: String, description: String) =
        PropDescriptor(name, PropType.Enum(values), JsonPrimitive(default), description)

    private fun int(name: String, min: Int, max: Int, default: Int, description: String) =
        PropDescriptor(name, PropType.IntRange(min, max), JsonPrimitive(default), description)

    val videoList = ComponentDescriptor(
        name = ComponentNames.VIDEO_LIST,
        description = "Videos from a data source as a vertical list, a grid or a horizontal carousel.",
        props = listOf(
            enum("layout", listOf("list", "grid", "carousel"), "list", "list stacks cards, grid tiles them, carousel scrolls one row sideways."),
            int("columns", 1, 4, 2, "Grid columns. Only used when layout is grid."),
            enum("cardStyle", listOf("standard", "compact", "large"), "standard", "Card look for list and carousel. Grid layout always uses the grid card."),
            bool("showDuration", true, "Duration badge on the thumbnail."),
            bool("showViews", true, "View count in the metadata line."),
            bool("showUploadDate", true, "Upload date in the metadata line."),
            bool("showChannelName", true, "Channel name under the title."),
            bool("showChannelAvatar", true, "Channel avatar next to the title (standard and large cards)."),
            bool("showProgress", true, "Watched-progress bar on the thumbnail."),
            int("titleMaxLines", 1, 3, 2, "Maximum title lines."),
            enum("thumbnailRatio", listOf("16:9", "4:3", "1:1"), "16:9", "Thumbnail aspect ratio."),
            int("maxItems", 1, 50, 20, "How many rows to show when not paginating."),
            bool("paginate", false, "Load more rows when scrolled to the end. At most one list per screen, only under column/section."),
            enum("whenEmpty", listOf("hide", "message"), "hide", "With no rows: render nothing, or show emptyMessage."),
            PropDescriptor("emptyMessage", PropType.Text(MAX_EMPTY_MESSAGE), JsonPrimitive("Nothing here yet."), "Message shown when whenEmpty is message."),
            PropDescriptor("emptyAction", PropType.LabelledAction(), null, "Optional button under the empty message: {label, action}."),
        ),
        rowTypes = setOf(RowType.Video),
        requiresData = true,
        itemClick = true,
        defaultItemClick = ActionSpec(
            action = "openVideo",
            args = buildJsonObject { put("videoId", buildJsonObject { put("ref", "item.id") }) },
        ),
        itemRefs = Refs.videoItem,
    )

    val searchBar = ComponentDescriptor(
        name = ComponentNames.SEARCH_BAR,
        description = "A search field. Submitting opens the native search screen with the text.",
        props = listOf(
            PropDescriptor("placeholder", PropType.Text(MAX_PLACEHOLDER), JsonPrimitive("Search YouTube"), "Hint text in the empty field."),
        ),
    )

    val text = ComponentDescriptor(
        name = ComponentNames.TEXT,
        description = "A short static text.",
        props = listOf(
            PropDescriptor("text", PropType.Text(MAX_TEXT_LENGTH), JsonPrimitive(""), "The text, up to 200 characters."),
            enum("style", listOf("title", "body", "caption"), "body", "Typography role."),
            enum("align", listOf("start", "center", "end"), "start", "Horizontal alignment."),
        ),
    )

    val spacer = ComponentDescriptor(
        name = ComponentNames.SPACER,
        description = "Vertical blank space.",
        props = listOf(enum("size", listOf("s", "m", "l"), "m", "s = 8dp, m = 16dp, l = 32dp.")),
    )

    val components: List<ComponentDescriptor> = listOf(videoList, searchBar, text, spacer)

    val containers: List<ContainerDescriptor> = listOf(
        ContainerDescriptor(ContainerKind.Column, "Children stacked vertically."),
        ContainerDescriptor(ContainerKind.Row, "Children side by side with equal width."),
        ContainerDescriptor(ContainerKind.Grid, "Children as cells of a grid with `columns` (1–4).", acceptsColumns = true),
        ContainerDescriptor(
            ContainerKind.Section,
            "A titled group that hides itself when every child is empty.",
            acceptsTitle = true,
            requiresTitle = true,
        ),
    )

    fun component(name: String): ComponentDescriptor? = components.firstOrNull { it.name == name }

    fun container(kind: ContainerKind): ContainerDescriptor = containers.first { it.kind == kind }

    /** The descriptor defaults overlaid with the node's props. Unknown keys are kept out. */
    fun resolvedProps(node: Node.Component): Map<String, JsonElement> {
        val descriptor = component(node.component) ?: return node.props
        return buildMap {
            descriptor.props.forEach { prop ->
                val value = node.props[prop.name] ?: prop.default
                if (value != null) put(prop.name, value)
            }
        }
    }

    fun defaultsObject(descriptor: ComponentDescriptor): JsonObject =
        JsonObject(descriptor.props.mapNotNull { p -> p.default?.let { p.name to it } }.toMap())
}
