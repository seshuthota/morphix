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

    /** A bare action object `{action, args}`. */
    data object Action : PropType

    /** `[{label, value}, ...]`: the choices a chip row offers. */
    data class Choices(val minItems: Int, val maxItems: Int, val maxLabelLength: Int, val maxValueLength: Int) : PropType
}

data class PropDescriptor(
    val name: String,
    val type: PropType,
    /** Null means "absent by default" (only for optional object/text props). */
    val default: JsonElement?,
    val description: String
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
    /** Whether the component accepts `itemActions` (up to three). */
    val itemActions: Boolean = false,
    /** Props a valid node must set explicitly (for example Button.action). */
    val requiredProps: Set<String> = emptySet()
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
    /** Screens whose root is this kind only. */
    val rootOnly: Boolean = false,
    /** Every child must be a section (Tabs labels come from their titles). */
    val childrenAreSections: Boolean = false,
    val minChildren: Int = 0,
    val maxChildren: Int = 0
)

object ComponentNames {
    const val VIDEO_LIST = "VideoList"
    const val CHANNEL_LIST = "ChannelList"
    const val PLAYLIST_LIST = "PlaylistList"
    const val COLLECTION_LIST = "CollectionList"
    const val COLLECTION_PROGRESS = "CollectionProgress"
    const val STAT = "Stat"
    const val DAY_BARS = "DayBars"
    const val BUTTON = "Button"
    const val EMPTY_HINT = "EmptyHint"
    const val SEARCH_BAR = "SearchBar"
    const val FILTER_CHIPS = "FilterChips"
    const val CHANNEL_HEADER = "ChannelHeader"
    const val TEXT = "Text"
    const val SPACER = "Spacer"
}

object Refs {
    const val PREFIX = "item."
    const val SCREEN_PARAM_PREFIX = ScreenParamRefs.PREFIX
    const val EVENT_PREFIX = "event."

    /** Fields of a video row an action may reference. */
    val videoItem: Set<String> = setOf(
        "item.id",
        "item.url",
        "item.title",
        "item.channelId",
        "item.channelUrl",
        "item.channelName"
    )

    /** Extra video ref available only inside a `collection` source. */
    const val ITEM_COLLECTION_ID = "item.collectionId"

    val channelItem: Set<String> = setOf(
        "item.id",
        "item.channelId",
        "item.url",
        "item.channelUrl",
        "item.name",
        "item.title"
    )

    val playlistItem: Set<String> = setOf(
        "item.id",
        "item.url",
        "item.title",
        "item.name",
        "item.channelName",
        "item.channelUrl"
    )

    val collectionItem: Set<String> = setOf(
        "item.id",
        "item.name",
        "item.title",
        "item.collectionType"
    )
}

object ComponentRegistry {

    const val MAX_TEXT_LENGTH = 200
    const val MAX_SECTION_TITLE = 60
    const val MAX_EMPTY_MESSAGE = 200
    const val MAX_PLACEHOLDER = 60
    const val MAX_BUTTON_LABEL = 40
    const val MAX_HINT_TITLE = 80
    const val MAX_ITEM_ACTIONS = 3
    const val MAX_ACTION_LABEL = 40
    const val MAX_FIELD_KEY = 40

    private fun bool(name: String, default: Boolean, description: String) =
        PropDescriptor(name, PropType.Bool, JsonPrimitive(default), description)

    private fun enum(name: String, values: List<String>, default: String, description: String) =
        PropDescriptor(name, PropType.Enum(values), JsonPrimitive(default), description)

    private fun int(name: String, min: Int, max: Int, default: Int, description: String) =
        PropDescriptor(name, PropType.IntRange(min, max), JsonPrimitive(default), description)

    val videoList = ComponentDescriptor(
        name = ComponentNames.VIDEO_LIST,
        description = "Videos from a data source as a vertical list, a grid or a horizontal carousel. " +
            "A background panel or an outline behind the cards is not a prop here: it is the theme's " +
            "cardSurface (set_theme), and so are corner radius and font.",
        props = listOf(
            enum(
                "layout",
                listOf("list", "grid", "carousel"),
                "list",
                "list stacks cards, grid tiles them, carousel scrolls one row sideways."
            ),
            int("columns", 1, 4, 2, "Grid columns. Only used when layout is grid."),
            enum(
                "cardStyle",
                listOf("standard", "compact", "large", "tile", "feed"),
                "standard",
                "Card look for list and carousel: standard (rounded thumbnail with side margins, avatar beside the title), feed (the YouTube look: square thumbnail edge to edge, avatar, title and one line of channel, views and age), compact (small thumbnail beside the text), large (bigger title), tile (thumbnail above, no avatar; best in a carousel). Grid layout always uses the tile card."
            ),
            bool("showDuration", true, "Duration badge on the thumbnail."),
            bool("showViews", true, "View count in the metadata line."),
            bool("showUploadDate", true, "Upload date in the metadata line."),
            bool("showChannelName", true, "Channel name under the title."),
            bool("showChannelAvatar", true, "Channel avatar next to the title (standard and large cards)."),
            bool("showProgress", true, "Watched-progress bar on the thumbnail."),
            bool("showMenu", true, "The three-dot menu on each card (item actions and Add to collection)."),
            PropDescriptor(
                "noteField",
                PropType.Text(MAX_FIELD_KEY),
                JsonPrimitive(""),
                "Key of a text item field, e.g. \"note\": each card shows that field under it and the user " +
                    "can edit it (item.setField). Only on a list bound to the collection source; empty hides it."
            ),
            bool(
                "groupByDate",
                false,
                "Day headings (Today, Yesterday, Monday, Nov 3) by when each video was watched. Only " +
                    "the history source has watch times; list and grid layouts only."
            ),
            PropDescriptor(
                "groupByField",
                PropType.Text(MAX_FIELD_KEY),
                JsonPrimitive(""),
                "Key of an item field, e.g. \"topic\": one heading per value with how many are done, in the order the values " +
                    "first appear. An item's \"why\" field shows under its heading. Collection source; list and grid layouts only."
            ),
            bool("numberGroups", false, "Number the groupByField headings: 1. Basics, 2. Ownership."),
            int("titleMaxLines", 1, 3, 2, "Maximum title lines."),
            enum("thumbnailRatio", listOf("16:9", "4:3", "1:1"), "16:9", "Thumbnail aspect ratio."),
            int("maxItems", 1, 50, 20, "How many rows to show when not paginating."),
            bool(
                "paginate",
                false,
                "Load more rows when scrolled to the end. At most one list per screen (per tab on a tabs screen), or several over one data source; only under column/section."
            ),
            enum("whenEmpty", listOf("hide", "message"), "hide", "With no rows: render nothing, or show emptyMessage."),
            PropDescriptor(
                "emptyMessage",
                PropType.Text(MAX_EMPTY_MESSAGE),
                JsonPrimitive("Nothing here yet."),
                "Message shown when whenEmpty is message."
            ),
            PropDescriptor("emptyAction", PropType.LabelledAction(), null, "Optional button under the empty message: {label, action}.")
        ),
        rowTypes = setOf(RowType.Video),
        requiresData = true,
        itemClick = true,
        defaultItemClick = ActionSpec(
            action = "openVideo",
            args = buildJsonObject { put("videoId", buildJsonObject { put("ref", "item.id") }) }
        ),
        itemRefs = Refs.videoItem,
        itemActions = true
    )

    private fun emptyProps(maxItems: Int = 20): List<PropDescriptor> = listOf(
        int("maxItems", 1, 50, maxItems, "How many rows to show."),
        enum("whenEmpty", listOf("hide", "message"), "hide", "With no rows: render nothing, or show emptyMessage."),
        PropDescriptor(
            "emptyMessage",
            PropType.Text(MAX_EMPTY_MESSAGE),
            JsonPrimitive("Nothing here yet."),
            "Message shown when whenEmpty is message."
        )
    )

    /** For a list whose source can mix it with other rows, as search does. */
    private val paginateAlone = bool(
        "paginate",
        false,
        "When the source returns only these rows (search with one kind), show them all and load more at the " +
            "end; with other rows between them maxItems still counts. Several lists over one data source may set it."
    )

    val channelList = ComponentDescriptor(
        name = ComponentNames.CHANNEL_LIST,
        description = "Channels from a data source as a list or a horizontal carousel.",
        props = listOf(
            enum("layout", listOf("list", "carousel"), "list", "list stacks channel rows, carousel scrolls one row sideways."),
            bool("showSubscriberCount", true, "Subscriber count under the name."),
            paginateAlone
        ) + emptyProps(),
        rowTypes = setOf(RowType.Channel),
        requiresData = true,
        itemClick = true,
        defaultItemClick = ActionSpec(
            action = "openChannel",
            args = buildJsonObject { put("url", buildJsonObject { put("ref", "item.url") }) }
        ),
        itemRefs = Refs.channelItem,
        itemActions = true
    )

    val playlistList = ComponentDescriptor(
        name = ComponentNames.PLAYLIST_LIST,
        description = "YouTube playlists as rows: picture, title, channel and number of videos. From search " +
            "or a channel's playlists tab. The user's own lists are CollectionList.",
        props = listOf(
            bool("showChannelName", true, "Channel name under the title."),
            paginateAlone
        ) + emptyProps(),
        rowTypes = setOf(RowType.Playlist),
        requiresData = true,
        itemClick = true,
        defaultItemClick = ActionSpec(
            action = "openPlaylist",
            args = buildJsonObject { put("playlist", buildJsonObject { put("ref", "item.id") }) }
        ),
        itemRefs = Refs.playlistItem,
        itemActions = true
    )

    val collectionList = ComponentDescriptor(
        name = ComponentNames.COLLECTION_LIST,
        description = "User collections from a data source as a list or a grid.",
        props = listOf(
            enum("layout", listOf("list", "grid"), "list", "list stacks rows, grid tiles them."),
            int("columns", 1, 4, 2, "Grid columns. Only used when layout is grid."),
            bool("showProgress", true, "Completed share per collection."),
            bool("showCount", true, "Item count per collection.")
        ) + emptyProps(),
        rowTypes = setOf(RowType.Collection),
        requiresData = true,
        itemClick = true,
        itemRefs = Refs.collectionItem,
        itemActions = true
    )

    val collectionProgress = ComponentDescriptor(
        name = ComponentNames.COLLECTION_PROGRESS,
        description = "Progress of one collection: a bar or ring plus \"n of m watched\".",
        props = listOf(
            PropDescriptor("label", PropType.Text(MAX_SECTION_TITLE), JsonPrimitive("Watched"), "Short caption above the progress."),
            enum("style", listOf("bar", "ring"), "bar", "Linear bar or circular ring.")
        ),
        rowTypes = setOf(RowType.Video),
        requiresData = true
    )

    val stat = ComponentDescriptor(
        name = ComponentNames.STAT,
        description = "One live number with a label and icon: a count of a data source's rows (capped at " +
            "its limit), or the watch time or streak of a watchDays source.",
        props = listOf(
            enum(
                "measure",
                listOf("count", "watchTime", "streak"),
                "count",
                "count: rows (days watched, for watchDays). watchTime: hours and minutes in the period. " +
                    "streak: days in a row with at least a minute watched, however long the period. The last " +
                    "two need a watchDays source."
            ),
            PropDescriptor("label", PropType.Text(MAX_SECTION_TITLE), JsonPrimitive("Items"), "Caption under the number."),
            enum("icon", listOf("star", "play", "channel", "collection", "list"), "star", "Small icon next to the number.")
        ),
        rowTypes = setOf(RowType.Video, RowType.Channel, RowType.Playlist, RowType.Collection, RowType.Day),
        requiresData = true
    )

    val dayBars = ComponentDescriptor(
        name = ComponentNames.DAY_BARS,
        description = "A small bar chart of a watchDays source: one bar per day (per month for a year). Hidden while nothing was watched.",
        props = listOf(
            PropDescriptor("label", PropType.Text(MAX_SECTION_TITLE), JsonPrimitive(""), "Optional caption above the bars.")
        ),
        rowTypes = setOf(RowType.Day),
        requiresData = true
    )

    val button = ComponentDescriptor(
        name = ComponentNames.BUTTON,
        description = "A button that runs one action.",
        props = listOf(
            PropDescriptor("label", PropType.Text(MAX_BUTTON_LABEL), JsonPrimitive("Continue"), "Button text."),
            enum("style", listOf("filled", "outlined", "text"), "filled", "Material button style."),
            PropDescriptor("action", PropType.Action, null, "The action to run: {action, args}.")
        ),
        requiredProps = setOf("action")
    )

    val emptyHint = ComponentDescriptor(
        name = ComponentNames.EMPTY_HINT,
        description = "A hint shown when its data source is empty (or always, without data).",
        props = listOf(
            PropDescriptor("title", PropType.Text(MAX_HINT_TITLE), JsonPrimitive(""), "Short heading."),
            PropDescriptor("message", PropType.Text(MAX_EMPTY_MESSAGE), JsonPrimitive(""), "One or two lines of explanation."),
            PropDescriptor("action", PropType.LabelledAction(), null, "Optional button: {label, action}.")
        ),
        rowTypes = setOf(RowType.Video, RowType.Channel, RowType.Playlist, RowType.Collection, RowType.Day)
    )

    val searchBar = ComponentDescriptor(
        name = ComponentNames.SEARCH_BAR,
        description = "A search field. By default submitting opens the native search screen with the " +
            "text; with `writes`, typing filters this screen through a defaulted screen param instead.",
        props = listOf(
            PropDescriptor("placeholder", PropType.Text(MAX_PLACEHOLDER), JsonPrimitive("Search YouTube"), "Hint text in the empty field."),
            PropDescriptor(
                "writes",
                PropType.Text(40),
                null,
                "Name of an optional screen param with a default. Typing writes the text to that " +
                    "param, and the screen's data sources rebind; without it the bar opens the search screen."
            ),
            enum(
                "writeOn",
                listOf("type", "submit"),
                "type",
                "With writes: type rewrites the param a moment after each key (filters a local list); " +
                    "submit writes it only on the keyboard's search key (one YouTube search per submit)."
            ),
            bool(
                "suggestions",
                false,
                "Under the field: the user's recent searches, and YouTube's suggestions while typing. " +
                    "Submitting also saves the text to recent searches."
            )
        )
    )

    const val MAX_CHIP_LABEL = 20
    const val MAX_CHIP_VALUE = 40

    val filterChips = ComponentDescriptor(
        name = ComponentNames.FILTER_CHIPS,
        description = "A row of chips; tapping one writes its value to a screen param, so the screen's " +
            "data sources rebind (for example search's kind: all, videos, channels or playlists).",
        props = listOf(
            PropDescriptor(
                "writes",
                PropType.Text(40),
                null,
                "Name of an optional screen param with a default. The chip whose value equals the param is selected."
            ),
            PropDescriptor(
                "options",
                PropType.Choices(2, 8, MAX_CHIP_LABEL, MAX_CHIP_VALUE),
                null,
                "2 to 8 chips: [{\"label\": \"Videos\", \"value\": \"videos\"}, ...]."
            ),
            PropDescriptor(
                "menu",
                PropType.Text(MAX_CHIP_LABEL),
                JsonPrimitive(""),
                "With a name such as Date: one chip that opens the options as a menu. The first option means no choice."
            ),
            PropDescriptor(
                "showWhen",
                PropType.Text(80),
                JsonPrimitive(""),
                "Only show while another screen param has one of these values: \"kind=all|videos\"."
            )
        ),
        requiredProps = setOf("writes", "options")
    )

    val channelHeader = ComponentDescriptor(
        name = ComponentNames.CHANNEL_HEADER,
        description = "The top of a channel page: banner, avatar, name, subscriber count and a " +
            "Subscribe button, from a channel source (its first row).",
        props = listOf(
            bool("showBanner", true, "The wide banner image above the avatar."),
            bool("showSubscriberCount", true, "Subscriber count under the name."),
            bool("showSubscribeButton", true, "The Subscribe / Subscribed toggle."),
            bool("showDescription", true, "The first lines of the channel's description.")
        ),
        rowTypes = setOf(RowType.Channel),
        requiresData = true
    )

    val text = ComponentDescriptor(
        name = ComponentNames.TEXT,
        description = "A short static text.",
        props = listOf(
            PropDescriptor("text", PropType.Text(MAX_TEXT_LENGTH), JsonPrimitive(""), "The text, up to 200 characters."),
            enum("style", listOf("title", "body", "caption"), "body", "Typography role."),
            enum("align", listOf("start", "center", "end"), "start", "Horizontal alignment.")
        )
    )

    val spacer = ComponentDescriptor(
        name = ComponentNames.SPACER,
        description = "Vertical blank space.",
        props = listOf(enum("size", listOf("s", "m", "l"), "m", "s = 8dp, m = 16dp, l = 32dp."))
    )

    val components: List<ComponentDescriptor> =
        listOf(
            videoList,
            channelList,
            playlistList,
            collectionList,
            collectionProgress,
            stat,
            dayBars,
            button,
            emptyHint,
            searchBar,
            filterChips,
            channelHeader,
            text,
            spacer
        )

    val containers: List<ContainerDescriptor> = listOf(
        ContainerDescriptor(ContainerKind.Column, "Children stacked vertically."),
        ContainerDescriptor(ContainerKind.Row, "Children side by side with equal width."),
        ContainerDescriptor(ContainerKind.Grid, "Children as cells of a grid with `columns` (1–4).", acceptsColumns = true),
        ContainerDescriptor(
            ContainerKind.Section,
            "A titled group that hides itself when every child is empty.",
            acceptsTitle = true,
            requiresTitle = true
        ),
        ContainerDescriptor(
            ContainerKind.Tabs,
            "A tab row over 2–5 sections; only legal as a screen root. The selected tab is screen state.",
            rootOnly = true,
            childrenAreSections = true,
            minChildren = 2,
            maxChildren = 5
        )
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
