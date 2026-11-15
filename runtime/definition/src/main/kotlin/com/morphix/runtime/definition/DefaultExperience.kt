package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Stable ids of the default definition. Demo patches and tests address these. */
object DefaultIds {
    const val HOME = "home"
    const val HOME_ROOT = "home_root"
    const val CONTINUE_SECTION = "continue_section"
    const val CONTINUE_LIST = "continue_list"
    const val LATEST_SECTION = "latest_section"
    const val LATEST_LIST = "latest_list"
    const val CONTINUE_SOURCE = "continueWatching"
    const val LATEST_SOURCE = "latest"
    const val TAB_HOME = "home"
    const val TAB_SEARCH = "search"
    const val TAB_LIBRARY = "library"
}

/**
 * The built-in definition, equal to the Phase 2 Home: "Continue watching" above "Latest", feed
 * cards, Home/Search/Library tabs, Shorts visible until the user hides them.
 */
fun defaultExperience(theme: ThemeSpec = ThemeSpec()): Experience = Experience(
    schemaVersion = SCHEMA_VERSION,
    theme = theme,
    navigation = Navigation(
        tabs = listOf(
            NavTab(DefaultIds.TAB_HOME, DefaultIds.HOME, "Home", TabIcon.Home),
            NavTab(DefaultIds.TAB_SEARCH, NativeScreens.SEARCH, "Search", TabIcon.Search),
            NavTab(DefaultIds.TAB_LIBRARY, NativeScreens.LIBRARY, "Library", TabIcon.Library),
        ),
        startScreen = DefaultIds.HOME,
    ),
    contentRules = ContentRules(),
    dataSources = linkedMapOf(
        DefaultIds.CONTINUE_SOURCE to Query(
            source = Sources.HISTORY,
            filters = VideoFilters(watchState = WatchState.InProgress),
            sort = SortSpec("lastWatchedAt"),
            limit = 20,
        ),
        DefaultIds.LATEST_SOURCE to Query(
            source = Sources.FEED,
            sort = SortSpec("uploadedAt"),
            limit = 50,
        ),
    ),
    screens = listOf(
        Screen(
            id = DefaultIds.HOME,
            title = "Morphix",
            root = Node.Container(
                id = DefaultIds.HOME_ROOT,
                kind = ContainerKind.Column,
                children = listOf(
                    Node.Container(
                        id = DefaultIds.CONTINUE_SECTION,
                        kind = ContainerKind.Section,
                        title = "Continue watching",
                        children = listOf(
                            Node.Component(
                                id = DefaultIds.CONTINUE_LIST,
                                component = ComponentNames.VIDEO_LIST,
                                props = buildJsonObject {
                                    put("layout", "carousel")
                                    put("cardStyle", "compact")
                                    put("showUploadDate", false)
                                    put("whenEmpty", "hide")
                                },
                                data = DefaultIds.CONTINUE_SOURCE,
                            ),
                        ),
                    ),
                    Node.Container(
                        id = DefaultIds.LATEST_SECTION,
                        kind = ContainerKind.Section,
                        title = "Latest",
                        children = listOf(
                            Node.Component(
                                id = DefaultIds.LATEST_LIST,
                                component = ComponentNames.VIDEO_LIST,
                                props = buildJsonObject {
                                    put("layout", "list")
                                    put("cardStyle", "standard")
                                    put("paginate", true)
                                    put("whenEmpty", "message")
                                    put(
                                        "emptyMessage",
                                        "Import your subscriptions or subscribe from a channel page to build your feed. Pull to refresh.",
                                    )
                                    putJsonObject("emptyAction") {
                                        put("label", "Import subscriptions")
                                        putJsonObject("action") {
                                            put("action", "navigate")
                                            putJsonObject("args") {
                                                put("screen", JsonPrimitive(NativeScreens.LIBRARY))
                                            }
                                        }
                                    }
                                },
                                data = DefaultIds.LATEST_SOURCE,
                            ),
                        ),
                    ),
                ),
            ),
        ),
    ),
)
