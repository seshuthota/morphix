package com.morphix.runtime.definition

import com.morphix.core.api.Query
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonObject

/** The schema version this build writes. Older versions migrate (see [ExperienceMigrations]). */
const val SCHEMA_VERSION: Int = 1

/**
 * Contract 2 (plan §4): the one document that decides what the dynamic part of the app is.
 *
 * Schema v1 contains only what the P3 runtime interprets. Workflows, collection types, the video
 * screen, screen params and the Tabs container arrive in later phases with a version bump; until
 * then an unknown key is a decode error rather than a silently ignored field.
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
    /** Data source name → query. Components bind by name only. */
    val dataSources: Map<String, Query> = emptyMap(),
    val screens: List<Screen> = emptyList(),
) {
    fun screen(id: String): Screen? = screens.firstOrNull { it.id == id }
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
    Dark,
}

@Serializable
enum class Density {
    @SerialName("compact")
    Compact,

    @SerialName("comfortable")
    Comfortable,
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
    Large,
}

@Serializable
enum class TypeScale {
    @SerialName("small")
    Small,

    @SerialName("default")
    Default,

    @SerialName("large")
    Large,
}

/**
 * Theme tokens. [seedColor] is `#RRGGBB`; it is used when dynamic colour is off or unavailable.
 * Corner radius lives here (not on cards) so every surface agrees.
 */
@Serializable
data class ThemeSpec(
    val mode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val seedColor: String? = null,
    val density: Density = Density.Comfortable,
    val cornerRadius: CornerRadius = CornerRadius.Medium,
    val typeScale: TypeScale = TypeScale.Default,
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
}

/** One bottom-navigation tab. [screen] is a definition screen id or a reserved native id. */
@Serializable
data class NavTab(
    val id: String,
    val screen: String,
    val label: String,
    val icon: TabIcon = TabIcon.Home,
)

@Serializable
data class Navigation(
    val tabs: List<NavTab>,
    val startScreen: String,
)

/** Screens the shell owns. Definitions may point at them but cannot define or replace them. */
object NativeScreens {
    const val PREFIX = "native."
    const val SEARCH = "native.search"
    const val LIBRARY = "native.library"
    const val SETTINGS = "native.settings"

    val all: Set<String> = setOf(SEARCH, LIBRARY, SETTINGS)

    fun isNative(id: String): Boolean = id in all
}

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
    /** Channel ids. */
    val blockedChannels: List<String> = emptyList(),
    val minDurationSec: Long? = null,
)

// ---------------------------------------------------------------------------------------------
// Screens and nodes

@Serializable
data class Screen(
    val id: String,
    val title: String,
    val root: Node,
)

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
        val children: List<Node> = emptyList(),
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
    ) : Node
}

/**
 * An action from the core catalog with literal or reference arguments. A reference is the object
 * `{"ref": "item.id"}`; anything else is a literal. There is no expression language.
 */
@Serializable
data class ActionSpec(
    val action: String,
    val args: JsonObject = JsonObject(emptyMap()),
)

// ---------------------------------------------------------------------------------------------
// Tree helpers

/** Depth-first walk with the depth (root = 1) and the chain of ancestor containers. */
fun Node.walk(
    depth: Int = 1,
    ancestors: List<Node.Container> = emptyList(),
    visit: (node: Node, depth: Int, ancestors: List<Node.Container>) -> Unit,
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
