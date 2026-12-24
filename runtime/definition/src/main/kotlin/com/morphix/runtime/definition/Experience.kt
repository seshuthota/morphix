package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.RowType
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The schema version this build writes. Older versions migrate (see [ExperienceMigrations]). */
const val SCHEMA_VERSION: Int = 6

/**
 * Contract 2 (plan §4): the one document that decides what the dynamic part of the app is.
 *
 * Schema v3 adds declarative workflows and `event.*` refs on top of v2; v5 widens the look and feel
 * (font, colour style, true black, card surfaces, tab labels, more tab icons, tile cards). An
 * unknown key is a decode error rather than a silently ignored field.
 */
@Serializable
data class Experience(
    // Always written: it is the first thing every reader needs, and decoding a stored version
    // without it cannot pick a migration.
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val schemaVersion: Int = SCHEMA_VERSION,
    val theme: ThemeSpec = ThemeSpec(),
    val navigation: Navigation,
    val contentRules: ContentRules = ContentRules(),
    /** Typed collections the user can create (plan §4.1). */
    val collectionTypes: List<CollectionType> = emptyList(),
    /** Declarative behaviour over core events (plan §4.3). */
    val workflows: List<Workflow> = emptyList(),
    /** What is different while a [Moment] holds, such as at night. */
    val modes: List<Mode> = emptyList(),
    /** Data source name → query template. Components bind by name only. */
    val dataSources: Map<String, QuerySpec> = emptyMap(),
    val screens: List<Screen> = emptyList(),
    val videoScreen: VideoScreenSpec = VideoScreenSpec()
) {
    fun screen(id: String): Screen? = screens.firstOrNull { it.id == id }

    fun collectionType(id: String): CollectionType? = collectionTypes.firstOrNull { it.id == id }
}

// ---------------------------------------------------------------------------------------------
// Theme

@Serializable
enum class ThemeMode {
    @SerialName("system")
    System,

    @SerialName("light")
    Light,

    @SerialName("dark")
    Dark
}

@Serializable
enum class Density {
    @SerialName("compact")
    Compact,

    @SerialName("comfortable")
    Comfortable
}

@Serializable
enum class CornerRadius {
    @SerialName("none")
    None,

    @SerialName("small")
    Small,

    @SerialName("medium")
    Medium,

    @SerialName("large")
    Large
}

@Serializable
enum class TypeScale {
    @SerialName("small")
    Small,

    @SerialName("default")
    Default,

    @SerialName("large")
    Large
}

/** The typeface family for every text in the app. All three ship with Android. */
@Serializable
enum class FontFamilySpec {
    @SerialName("sans")
    Sans,

    @SerialName("serif")
    Serif,

    @SerialName("mono")
    Mono
}

/**
 * How a seed colour becomes a palette. `tonal` is Material's calm default, `vibrant` and
 * `expressive` are more colourful, `neutral` is nearly grey and `monochrome` has no colour at all.
 * `contrast` is the video-app look: plain grey surfaces, white or black controls, and the seed
 * colour used unchanged for accents only (progress bars, the seek bar, the selected tab).
 * Ignored while [ThemeSpec.dynamicColor] takes the palette from the wallpaper.
 */
@Serializable
enum class ColorStyle {
    @SerialName("tonal")
    Tonal,

    @SerialName("vibrant")
    Vibrant,

    @SerialName("expressive")
    Expressive,

    @SerialName("neutral")
    Neutral,

    @SerialName("monochrome")
    Monochrome,

    @SerialName("contrast")
    Contrast
}

/** What sits behind a video card: nothing, a tinted panel, or a thin outline. */
@Serializable
enum class CardSurface {
    @SerialName("flat")
    Flat,

    @SerialName("tonal")
    Tonal,

    @SerialName("outlined")
    Outlined
}

/**
 * Theme tokens. [seedColor] is `#RRGGBB`; it is used when dynamic colour is off or unavailable.
 * Corner radius and card surface live here (not on cards) so every surface agrees.
 */
@Serializable
data class ThemeSpec(
    val mode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val seedColor: String? = null,
    val density: Density = Density.Comfortable,
    val cornerRadius: CornerRadius = CornerRadius.Medium,
    val typeScale: TypeScale = TypeScale.Default,
    val fontFamily: FontFamilySpec = FontFamilySpec.Sans,
    val colorStyle: ColorStyle = ColorStyle.Tonal,
    /** True black backgrounds while the theme is dark. */
    val pureBlack: Boolean = false,
    val cardSurface: CardSurface = CardSurface.Flat
)

// ---------------------------------------------------------------------------------------------
// Navigation

@Serializable
enum class TabIcon {
    @SerialName("home")
    Home,

    @SerialName("search")
    Search,

    @SerialName("library")
    Library,

    @SerialName("star")
    Star,

    @SerialName("favorite")
    Favorite,

    @SerialName("person")
    Person,

    @SerialName("list")
    List,

    @SerialName("settings")
    Settings,

    @SerialName("trending")
    Trending,

    @SerialName("subscriptions")
    Subscriptions,

    @SerialName("history")
    History,

    @SerialName("explore")
    Explore,

    @SerialName("bookmark")
    Bookmark,

    @SerialName("school")
    School,

    @SerialName("music")
    Music,

    @SerialName("game")
    Game,

    @SerialName("playlist")
    Playlist,

    @SerialName("clock")
    Clock
}

/** One bottom-navigation tab. [screen] is a definition screen id or a reserved native id. */
@Serializable
data class NavTab(val id: String, val screen: String, val label: String, val icon: TabIcon = TabIcon.Home)

/** What a tab in the row at the top shows: its name, its icon and the name once selected, or its icon alone. */
@Serializable
enum class NavLabels {
    @SerialName("always")
    Always,

    @SerialName("selected")
    Selected,

    @SerialName("never")
    Never
}

@Serializable
data class Navigation(val tabs: List<NavTab>, val startScreen: String, val labels: NavLabels = NavLabels.Always)

/** Screens the shell owns. Definitions may point at them but cannot define or replace them. */
object NativeScreens {
    const val PREFIX = "native."
    const val SEARCH = "native.search"
    const val SETTINGS = "native.settings"

    /** `native.library` existed in schema v1 only; v2 migrates it to a definition screen. */
    const val LEGACY_LIBRARY = "native.library"

    val all: Set<String> = setOf(SEARCH, SETTINGS)

    fun isNative(id: String): Boolean = id in all
}

// ---------------------------------------------------------------------------------------------
// Collection types

@Serializable
enum class CollectionFieldType {
    @SerialName("bool")
    Bool,

    @SerialName("int")
    Int,

    @SerialName("text")
    Text,

    @SerialName("enum")
    Enum,

    @SerialName("timestamp")
    Timestamp
}

/** One typed field of a collection type. `values` is required on, and only legal on, an enum. */
@Serializable
data class CollectionField(val key: String, val type: CollectionFieldType, val values: List<String> = emptyList())

/** A user-visible collection type such as "Course" or "Reading list" (plan §4.1). */
@Serializable
data class CollectionType(val id: String, val name: String, val fields: List<CollectionField> = emptyList())

// ---------------------------------------------------------------------------------------------
// Video screen

@Serializable
enum class VideoSection {
    @SerialName("player")
    Player,

    @SerialName("info")
    Info,

    @SerialName("description")
    Description,

    /** Chapter list. Hidden on screen when the video has fewer than two chapters. Not in the default order. */
    @SerialName("chapters")
    Chapters,

    @SerialName("comments")
    Comments,

    @SerialName("related")
    Related
}

@Serializable
data class PlayerSpec(
    /** Playback speed applied when a video opens, 0.25–3. */
    val defaultSpeed: Float = 1f,
    /** Seconds skipped by a double tap, 5–60. */
    val doubleTapSeekSec: Int = 10,
    /** Speed while a finger rests on the video, 1.25–3; 0 turns the gesture off. */
    val holdSpeed: Float = 2f,
    /** Shorts open full screen, one swipe apart; false opens them like any other video. */
    val shortsPlayer: Boolean = true
)

/** Native video screen order/visibility and player defaults. Patched, never hard-coded. */
@Serializable
data class VideoScreenSpec(
    /** Ordered sections to show. `player` is required. */
    val sections: List<VideoSection> = listOf(
        VideoSection.Player,
        VideoSection.Info,
        VideoSection.Description,
        VideoSection.Comments,
        VideoSection.Related
    ),
    val player: PlayerSpec = PlayerSpec(),
    /** Like counts under the title and on comments. */
    val showLikeCounts: Boolean = true
)

// ---------------------------------------------------------------------------------------------
// Content rules

/**
 * Global rules merged into **discovery** sources only (feed, search, channelVideos, related). They
 * never filter the user's own history or collections, and on discovery sources they always win.
 */
@Serializable
data class ContentRules(
    val hideShorts: Boolean = false,
    val blockedKeywords: List<String> = emptyList(),
    /** Drops titles mostly in capitals, the usual look of clickbait. */
    val hideAllCapsTitles: Boolean = false,
    /** Channel ids. */
    val blockedChannels: List<String> = emptyList(),
    val minDurationSec: Long? = null
)

// ---------------------------------------------------------------------------------------------
// Screens and nodes

/** One parameter a screen takes. Values are supplied by [ActionSpec] `navigate` params. */
@Serializable
data class ScreenParam(
    val name: String,
    val required: Boolean = false,
    /**
     * The value used when the screen is opened without this param (and before a SearchBar with
     * `writes` changes it). Only an optional param may have one.
     */
    val default: String? = null
)

@Serializable
data class Screen(val id: String, val title: String, val root: Node, val params: List<ScreenParam> = emptyList()) {
    fun param(name: String): ScreenParam? = params.firstOrNull { it.name == name }
}

@Serializable
enum class ContainerKind {
    /** Children stacked vertically; flattened into the screen's lazy grid. */
    @SerialName("column")
    Column,

    /** Children side by side with equal width; rendered inline. */
    @SerialName("row")
    Row,

    /** Children as cells of an N-column grid; rendered inline per cell. */
    @SerialName("grid")
    Grid,

    /** A titled column that hides itself when every child is empty. */
    @SerialName("section")
    Section,

    /** Tabbed sections; only legal as a screen root, children are 2–5 sections. */
    @SerialName("tabs")
    Tabs
}

@Serializable
@JsonClassDiscriminator("type")
sealed interface Node {
    val id: String

    @Serializable
    @SerialName("container")
    data class Container(
        override val id: String,
        val kind: ContainerKind,
        /** Section heading; only legal on [ContainerKind.Section]. */
        val title: String? = null,
        /** Column count 1–4; only legal on [ContainerKind.Grid]. */
        val columns: Int? = null,
        val children: List<Node> = emptyList()
    ) : Node

    @Serializable
    @SerialName("component")
    data class Component(
        override val id: String,
        /** A name from [ComponentRegistry]. */
        val component: String,
        val props: JsonObject = JsonObject(emptyMap()),
        /** A key of [Experience.dataSources]. */
        val data: String? = null,
        val onItemClick: ActionSpec? = null,
        /** Up to three actions in the card's overflow menu. */
        val itemActions: List<ItemAction> = emptyList()
    ) : Node
}

/** A labelled action shown in an item's overflow menu; refs are `item.*`. */
@Serializable
data class ItemAction(val label: String, val action: ActionSpec)

/**
 * An action from the core catalog with literal or reference arguments. A reference is the object
 * `{"ref": "item.id"}`; anything else is a literal. There is no expression language.
 */
@Serializable
data class ActionSpec(val action: String, val args: JsonObject = JsonObject(emptyMap()))

// ---------------------------------------------------------------------------------------------
// Tree helpers

/** Depth-first walk with the depth (root = 1) and the chain of ancestor containers. */
fun Node.walk(
    depth: Int = 1,
    ancestors: List<Node.Container> = emptyList(),
    visit: (node: Node, depth: Int, ancestors: List<Node.Container>) -> Unit
) {
    visit(this, depth, ancestors)
    if (this is Node.Container) {
        val chain = ancestors + this
        children.forEach { it.walk(depth + 1, chain, visit) }
    }
}

fun Node.allNodes(): List<Node> = buildList { walk { node, _, _ -> add(node) } }

fun Node.components(): List<Node.Component> = allNodes().filterIsInstance<Node.Component>()

fun Experience.allNodes(): List<Node> = screens.flatMap { it.root.allNodes() }

fun Experience.findNode(id: String): Pair<Screen, Node>? {
    screens.forEach { screen ->
        screen.root.allNodes().firstOrNull { it.id == id }?.let { return screen to it }
    }
    return null
}
