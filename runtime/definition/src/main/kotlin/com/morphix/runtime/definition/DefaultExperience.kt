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

    /** The first tab of Home: the shelves (continue watching, for you, trending, latest). */
    const val HOME_TAB = "home_tab"
    const val CONTINUE_SECTION = "continue_section"
    const val CONTINUE_LIST = "continue_list"
    const val FOR_YOU_SECTION = "for_you_section"
    const val FOR_YOU_LIST = "for_you_list"
    const val CONTINUE_SOURCE = "continueWatching"
    const val LATEST_SOURCE = "latest"
    const val FOR_YOU_SOURCE = "recommended"
    const val TRENDING_SOURCE = "trending"

    const val LIBRARY = "library"
    const val LIBRARY_ROOT = "library_root"
    const val LIBRARY_HISTORY_SECTION = "library_history_section"
    const val LIBRARY_HISTORY_LIST = "library_history_list"
    const val LIBRARY_HISTORY_SEARCH = "library_history_search"
    const val HISTORY_QUERY_PARAM = "q"
    const val LIBRARY_SUBSCRIPTIONS_SECTION = "library_subscriptions_section"
    const val LIBRARY_CHANNELS = "library_channels"
    const val LIBRARY_COLLECTIONS_SECTION = "library_collections_section"
    const val LIBRARY_COLLECTIONS = "library_collections"
    const val LIBRARY_TASTE_SECTION = "library_taste_section"
    const val LIBRARY_TASTE_TEXT = "library_taste_text"
    const val LIBRARY_HIDDEN_VIDEO_STAT = "library_hidden_video_stat"
    const val LIBRARY_HIDDEN_CHANNEL_STAT = "library_hidden_channel_stat"
    const val LIBRARY_HIDDEN_VIDEOS = "library_hidden_videos"
    const val LIBRARY_HIDDEN_CHANNELS = "library_hidden_channels"
    const val LIBRARY_HISTORY_SOURCE = "libraryHistory"
    const val LIBRARY_SUBSCRIPTIONS_SOURCE = "librarySubscriptions"
    const val LIBRARY_COLLECTIONS_SOURCE = "libraryCollections"
    const val LIBRARY_HIDDEN_VIDEOS_SOURCE = "libraryHiddenVideos"
    const val LIBRARY_HIDDEN_CHANNELS_SOURCE = "libraryHiddenChannels"

    const val COLLECTION_SCREEN = "collection"
    const val COLLECTION_PARAM = "collectionId"
    const val COLLECTION_ROOT = "collection_root"
    const val COLLECTION_PROGRESS = "collection_progress"
    const val COLLECTION_LIST = "collection_items"
    const val COLLECTION_ITEMS_SOURCE = "collectionItems"
    const val COLLECTION_CHANNEL_LIST = "collection_channels"
    const val COLLECTION_CHANNEL_SECTION = "collection_channel_section"
    const val COLLECTION_CHANNEL_VIDEOS = "collection_channel_videos"
    const val COLLECTION_CHANNELS_SOURCE = "collectionChannels"
    const val COLLECTION_CHANNEL_VIDEOS_SOURCE = "collectionChannelVideos"

    const val WORKFLOW_AUTOPLAY = "autoplayNext"
    const val WORKFLOW_AUTOPLAY_RELATED = "autoplayRelated"

    const val TAB_HOME = "home"
    const val TAB_SUBSCRIPTIONS = "subscriptions"

    const val SUBSCRIPTIONS = "subscriptions"
    const val SUBSCRIPTIONS_ROOT = "subscriptions_root"
    const val SUBSCRIPTIONS_CHANNELS = "subscriptions_channels"
    const val SUBSCRIPTIONS_FEED = "subscriptions_feed"
    const val TAB_LIBRARY = "library"
}

/** The stock red: a shade deeper and warmer than YouTube's #FF0033. */
const val STOCK_ACCENT = "#E8303A"

/**
 * The stock look: the video-app palette (plain greys, a red accent) following the system's light
 * or dark setting. Written out here, not as [ThemeSpec] defaults, so stored definitions that omit
 * a key keep meaning what they meant.
 */
fun stockTheme(): ThemeSpec = ThemeSpec(
    dynamicColor = false,
    seedColor = STOCK_ACCENT,
    colorStyle = ColorStyle.Contrast
)

/**
 * The built-in definition. Home is a tabs screen like the YouTube app's: the "Home" tab holds
 * "Continue watching", "For you" (related to recent history), "Trending" and the subscriptions
 * "Latest" feed, so a fresh install with no subscriptions still has something to watch; Music,
 * Live and Gaming are trending-category feeds. Library has history (each row removable), subscriptions and collections
 * (collections open a per-collection screen). Tabs are Home/Search/Library. Shorts stay visible
 * until the user hides them.
 */
fun defaultExperience(theme: ThemeSpec = stockTheme(), videoScreen: VideoScreenSpec = VideoScreenSpec()): Experience = Experience(
    schemaVersion = SCHEMA_VERSION,
    theme = theme,
    navigation = Navigation(
        tabs = listOf(
            NavTab(DefaultIds.TAB_HOME, DefaultIds.HOME, "Home", TabIcon.Home),
            NavTab(DefaultIds.TAB_SUBSCRIPTIONS, DefaultIds.SUBSCRIPTIONS, "Subscriptions", TabIcon.Subscriptions),
            NavTab(DefaultIds.TAB_LIBRARY, DefaultIds.LIBRARY, "Library", TabIcon.Library)
        ),
        startScreen = DefaultIds.HOME,
        labels = NavLabels.Never
    ),
    contentRules = ContentRules(),
    workflows = listOf(defaultAutoplayWorkflow(), defaultRelatedAutoplayWorkflow()),
    dataSources = linkedMapOf(
        DefaultIds.CONTINUE_SOURCE to QuerySpec.of(
            Sources.HISTORY,
            filters = VideoFilters(watchState = WatchState.InProgress),
            sort = SortSpec("lastWatchedAt"),
            limit = 20
        ),
        DefaultIds.FOR_YOU_SOURCE to QuerySpec.of(Sources.RECOMMENDED, limit = 50),
        DefaultIds.TRENDING_SOURCE to QuerySpec.of(Sources.TRENDING, limit = 50),
        *homeCategories.map {
            it.source to QuerySpec(Sources.TRENDING, params = mapOf("category" to JsonPrimitive(it.category)), limit = 50)
        }.toTypedArray(),
        DefaultIds.LATEST_SOURCE to QuerySpec.of(
            Sources.FEED,
            sort = SortSpec("uploadedAt"),
            limit = 50
        ),
        DefaultIds.LIBRARY_HISTORY_SOURCE to QuerySpec(
            source = Sources.HISTORY,
            params = mapOf(
                DefaultIds.HISTORY_QUERY_PARAM to buildJsonObject {
                    put("ref", "${ScreenParamRefs.PREFIX}${DefaultIds.HISTORY_QUERY_PARAM}")
                }
            ),
            sort = SortSpec("lastWatchedAt"),
            limit = 50
        ),
        DefaultIds.LIBRARY_SUBSCRIPTIONS_SOURCE to QuerySpec.of(
            Sources.SUBSCRIPTIONS,
            sort = SortSpec("name"),
            limit = 100
        ),
        DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE to QuerySpec.of(Sources.HIDDEN_VIDEOS, limit = 100),
        DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE to QuerySpec.of(Sources.HIDDEN_CHANNELS, limit = 100),
        DefaultIds.LIBRARY_COLLECTIONS_SOURCE to QuerySpec.of(
            Sources.COLLECTIONS,
            sort = SortSpec("position"),
            limit = 100
        ),
        *collectionChannelSources().toList().toTypedArray(),
        DefaultIds.COLLECTION_ITEMS_SOURCE to QuerySpec(
            source = Sources.COLLECTION,
            params = mapOf(
                "collectionId" to buildJsonObject { put("ref", "${ScreenParamRefs.PREFIX}${DefaultIds.COLLECTION_PARAM}") }
            ),
            sort = SortSpec("position"),
            limit = 200
        ),
        *SearchAndChannel.dataSources.toList().toTypedArray()
    ),
    screens = listOf(
        Screen(
            id = DefaultIds.HOME,
            title = "Morphix",
            // Tabs across the top, as in the YouTube app: the shelves first, then one feed per
            // trending category. Only the selected tab loads.
            root = Node.Container(
                id = DefaultIds.HOME_ROOT,
                kind = ContainerKind.Tabs,
                children = listOf(
                    Node.Container(
                        id = DefaultIds.HOME_TAB,
                        kind = ContainerKind.Section,
                        title = "Home",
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
                                            put("cardStyle", "tile")
                                            put("showViews", false)
                                            put("showUploadDate", false)
                                            put("whenEmpty", "hide")
                                        },
                                        data = DefaultIds.CONTINUE_SOURCE
                                    )
                                )
                            ),
                            Node.Container(
                                id = DefaultIds.FOR_YOU_SECTION,
                                kind = ContainerKind.Section,
                                title = "For you",
                                children = listOf(
                                    // The main feed: related videos of what was watched, subscription
                                    // uploads and channels watched often, ranked and mixed in the kernel.
                                    Node.Component(
                                        id = DefaultIds.FOR_YOU_LIST,
                                        component = ComponentNames.VIDEO_LIST,
                                        props = buildJsonObject {
                                            put("layout", "list")
                                            put("cardStyle", "feed")
                                            put("paginate", true)
                                            put("whenEmpty", "message")
                                            put(
                                                "emptyMessage",
                                                "Watch a few videos, import your subscriptions or subscribe from a channel page, and your feed builds from them. Pull to refresh."
                                            )
                                            putJsonObject("emptyAction") {
                                                put("label", "Import subscriptions")
                                                putJsonObject("action") {
                                                    put("action", "navigate")
                                                    putJsonObject("args") {
                                                        put("screen", JsonPrimitive(NativeScreens.SETTINGS))
                                                    }
                                                }
                                            }
                                        },
                                        data = DefaultIds.FOR_YOU_SOURCE,
                                        itemActions = listOf(
                                            ItemAction(
                                                label = "Not interested",
                                                action = ActionSpec(
                                                    action = "recommendations.notInterested",
                                                    args = buildJsonObject {
                                                        put("videoId", buildJsonObject { put("ref", "item.id") })
                                                        put("channelId", buildJsonObject { put("ref", "item.channelId") })
                                                        put("title", buildJsonObject { put("ref", "item.title") })
                                                    }
                                                )
                                            ),
                                            ItemAction(
                                                label = "Don't recommend channel",
                                                action = ActionSpec(
                                                    action = "recommendations.hideChannel",
                                                    args = buildJsonObject {
                                                        put("channelId", buildJsonObject { put("ref", "item.channelId") })
                                                        put("channelName", buildJsonObject { put("ref", "item.channelName") })
                                                    }
                                                )
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                ) + homeCategories.map { it.tab() }
            )
        ),
        Screen(
            id = DefaultIds.SUBSCRIPTIONS,
            title = "Subscriptions",
            root = Node.Container(
                id = DefaultIds.SUBSCRIPTIONS_ROOT,
                kind = ContainerKind.Column,
                children = listOf(
                    Node.Component(
                        id = DefaultIds.SUBSCRIPTIONS_CHANNELS,
                        component = ComponentNames.CHANNEL_LIST,
                        props = buildJsonObject {
                            put("layout", "carousel")
                            put("showSubscriberCount", false)
                            put("maxItems", 30)
                            put("whenEmpty", "hide")
                        },
                        data = DefaultIds.LIBRARY_SUBSCRIPTIONS_SOURCE
                    ),
                    Node.Component(
                        id = DefaultIds.SUBSCRIPTIONS_FEED,
                        component = ComponentNames.VIDEO_LIST,
                        props = buildJsonObject {
                            put("layout", "list")
                            put("cardStyle", "feed")
                            put("paginate", true)
                            put("whenEmpty", "message")
                            put("emptyMessage", "Videos from the channels you subscribe to appear here. Pull to refresh.")
                        },
                        data = DefaultIds.LATEST_SOURCE
                    )
                )
            )
        ),
        Screen(
            id = DefaultIds.LIBRARY,
            title = "Library",
            params = listOf(ScreenParam(DefaultIds.HISTORY_QUERY_PARAM, default = "")),
            root = Node.Container(
                id = DefaultIds.LIBRARY_ROOT,
                kind = ContainerKind.Tabs,
                children = listOf(
                    Node.Container(
                        id = DefaultIds.LIBRARY_HISTORY_SECTION,
                        kind = ContainerKind.Section,
                        title = "History",
                        children = listOf(
                            Node.Component(
                                id = DefaultIds.LIBRARY_HISTORY_SEARCH,
                                component = ComponentNames.SEARCH_BAR,
                                props = buildJsonObject {
                                    put("placeholder", "Search your history")
                                    put("writes", DefaultIds.HISTORY_QUERY_PARAM)
                                }
                            ),
                            Node.Component(
                                id = DefaultIds.LIBRARY_HISTORY_LIST,
                                component = ComponentNames.VIDEO_LIST,
                                props = buildJsonObject {
                                    put("layout", "list")
                                    put("cardStyle", "compact")
                                    put("showUploadDate", false)
                                    put("groupByDate", true)
                                    put("maxItems", 50)
                                    put("whenEmpty", "message")
                                    put("emptyMessage", "Videos you watch appear here.")
                                },
                                data = DefaultIds.LIBRARY_HISTORY_SOURCE,
                                itemActions = listOf(
                                    ItemAction(
                                        label = "Remove from history",
                                        action = ActionSpec(
                                            action = "history.remove",
                                            args = buildJsonObject {
                                                put("videoId", buildJsonObject { put("ref", "item.id") })
                                            }
                                        )
                                    )
                                )
                            )
                        )
                    ),
                    Node.Container(
                        id = DefaultIds.LIBRARY_SUBSCRIPTIONS_SECTION,
                        kind = ContainerKind.Section,
                        title = "Subscriptions",
                        children = listOf(
                            Node.Component(
                                id = DefaultIds.LIBRARY_CHANNELS,
                                component = ComponentNames.CHANNEL_LIST,
                                props = buildJsonObject {
                                    put("maxItems", 20)
                                    put("whenEmpty", "message")
                                    put("emptyMessage", "Import your subscriptions from Settings.")
                                },
                                data = DefaultIds.LIBRARY_SUBSCRIPTIONS_SOURCE
                            )
                        )
                    ),
                    Node.Container(
                        id = DefaultIds.LIBRARY_COLLECTIONS_SECTION,
                        kind = ContainerKind.Section,
                        title = "Collections",
                        children = listOf(
                            Node.Component(
                                id = DefaultIds.LIBRARY_COLLECTIONS,
                                component = ComponentNames.COLLECTION_LIST,
                                props = buildJsonObject {
                                    put("maxItems", 20)
                                    put("whenEmpty", "message")
                                    put("emptyMessage", "Collections you create appear here.")
                                },
                                data = DefaultIds.LIBRARY_COLLECTIONS_SOURCE,
                                onItemClick = ActionSpec(
                                    action = "navigate",
                                    args = buildJsonObject {
                                        put("screen", JsonPrimitive(DefaultIds.COLLECTION_SCREEN))
                                        putJsonObject("params") {
                                            putJsonObject("collectionId") { put("ref", "item.id") }
                                        }
                                    }
                                )
                            )
                        )
                    ),
                    Node.Container(
                        id = DefaultIds.LIBRARY_TASTE_SECTION,
                        kind = ContainerKind.Section,
                        title = "Your taste",
                        children = listOf(
                            Node.Component(
                                id = DefaultIds.LIBRARY_TASTE_TEXT,
                                component = ComponentNames.TEXT,
                                props = buildJsonObject {
                                    put(
                                        "text",
                                        "What For you learned. Dismissing a video or channel here never " +
                                            "deletes your history or subscriptions."
                                    )
                                    put("style", "caption")
                                }
                            ),
                            Node.Container(
                                id = DefaultIds.LIBRARY_TASTE_SECTION + "_stats",
                                kind = ContainerKind.Row,
                                children = listOf(
                                    Node.Component(
                                        id = DefaultIds.LIBRARY_HIDDEN_VIDEO_STAT,
                                        component = ComponentNames.STAT,
                                        props = buildJsonObject {
                                            put("label", "Hidden videos")
                                            put("icon", "list")
                                        },
                                        data = DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE
                                    ),
                                    Node.Component(
                                        id = DefaultIds.LIBRARY_HIDDEN_CHANNEL_STAT,
                                        component = ComponentNames.STAT,
                                        props = buildJsonObject {
                                            put("label", "Hidden channels")
                                            put("icon", "channel")
                                        },
                                        data = DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE
                                    )
                                )
                            ),
                            Node.Component(
                                id = DefaultIds.LIBRARY_HIDDEN_VIDEOS,
                                component = ComponentNames.VIDEO_LIST,
                                props = buildJsonObject {
                                    put("layout", "list")
                                    put("cardStyle", "compact")
                                    put("showUploadDate", false)
                                    put("whenEmpty", "hide")
                                },
                                data = DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE,
                                itemActions = listOf(
                                    ItemAction(
                                        label = "Show in For you",
                                        action = ActionSpec(
                                            action = "recommendations.undoNotInterested",
                                            args = buildJsonObject { put("videoId", buildJsonObject { put("ref", "item.id") }) }
                                        )
                                    )
                                )
                            ),
                            Node.Component(
                                id = DefaultIds.LIBRARY_HIDDEN_CHANNELS,
                                component = ComponentNames.CHANNEL_LIST,
                                props = buildJsonObject {
                                    put("maxItems", 50)
                                    put("whenEmpty", "hide")
                                },
                                data = DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE,
                                itemActions = listOf(
                                    ItemAction(
                                        label = "Recommend again",
                                        action = ActionSpec(
                                            action = "recommendations.showChannel",
                                            args = buildJsonObject { put("channelId", buildJsonObject { put("ref", "item.id") }) }
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            )
        ),
        Screen(
            id = DefaultIds.COLLECTION_SCREEN,
            title = "Collection",
            params = listOf(ScreenParam(DefaultIds.COLLECTION_PARAM, required = true)),
            root = Node.Container(
                id = DefaultIds.COLLECTION_ROOT,
                kind = ContainerKind.Column,
                children = listOf(
                    Node.Component(
                        id = DefaultIds.COLLECTION_PROGRESS,
                        component = ComponentNames.COLLECTION_PROGRESS,
                        props = buildJsonObject { put("label", "Watched") },
                        data = DefaultIds.COLLECTION_ITEMS_SOURCE
                    ),
                    collectionChannelList(),
                    collectionChannelVideos(),
                    Node.Component(
                        id = DefaultIds.COLLECTION_LIST,
                        component = ComponentNames.VIDEO_LIST,
                        props = buildJsonObject {
                            put("layout", "list")
                            put("cardStyle", "compact")
                            put("whenEmpty", "message")
                            put("emptyMessage", "No videos saved here.")
                        },
                        data = DefaultIds.COLLECTION_ITEMS_SOURCE,
                        itemActions = listOf(
                            ItemAction(
                                "Remove from collection",
                                ActionSpec(
                                    "collection.removeItem",
                                    buildJsonObject {
                                        putJsonObject("collectionId") {
                                            put("ref", "${ScreenParamRefs.PREFIX}${DefaultIds.COLLECTION_PARAM}")
                                        }
                                        putJsonObject("videoId") { put("ref", "item.id") }
                                    }
                                )
                            )
                        )
                    )
                )
            )
        ),
        SearchAndChannel.searchScreen(),
        SearchAndChannel.channelScreen()
    ),
    videoScreen = videoScreen
)

/** A Home tab that is one trending category, as one long feed. */
private data class HomeCategory(val id: String, val title: String, val category: String) {
    val source get() = "trending_$category"

    fun tab(): Node = Node.Container(
        id = "${id}_tab",
        kind = ContainerKind.Section,
        title = title,
        children = listOf(
            Node.Component(
                id = "${id}_list",
                component = ComponentNames.VIDEO_LIST,
                props = buildJsonObject {
                    put("layout", "list")
                    put("cardStyle", "feed")
                    put("paginate", true)
                    put("whenEmpty", "message")
                    put("emptyMessage", "Nothing here right now. Pull to refresh.")
                },
                data = source
            )
        )
    )
}

private val homeCategories: List<HomeCategory>
    get() = listOf(
        HomeCategory("music", "Music", "music"),
        HomeCategory("live", "Live", "live"),
        HomeCategory("gaming", "Gaming", "gaming")
    )

/** The channels of a folder, at the top of the Collection screen. A collection without any does not show it. */
fun collectionChannelList() = Node.Component(
    id = DefaultIds.COLLECTION_CHANNEL_LIST,
    component = ComponentNames.CHANNEL_LIST,
    props = buildJsonObject {
        put("maxItems", 50)
        put("showSubscriberCount", false)
        put("whenEmpty", "hide")
    },
    data = DefaultIds.COLLECTION_CHANNELS_SOURCE,
    itemActions = listOf(
        ItemAction(
            "Remove from folder",
            ActionSpec(
                "collection.removeChannel",
                buildJsonObject {
                    putJsonObject("collectionId") { put("ref", Refs.ITEM_COLLECTION_ID) }
                    putJsonObject("channelId") { put("ref", "item.id") }
                }
            )
        )
    )
)

/** New videos of a folder's channels, under them. */
fun collectionChannelVideos() = Node.Container(
    id = DefaultIds.COLLECTION_CHANNEL_SECTION,
    kind = ContainerKind.Section,
    title = "New from these channels",
    children = listOf(
        Node.Component(
            id = DefaultIds.COLLECTION_CHANNEL_VIDEOS,
            component = ComponentNames.VIDEO_LIST,
            props = buildJsonObject {
                put("cardStyle", "compact")
                put("maxItems", 30)
                put("whenEmpty", "hide")
            },
            data = DefaultIds.COLLECTION_CHANNEL_VIDEOS_SOURCE
        )
    )
)

/** The data sources [collectionChannelList] and [collectionChannelVideos] show. */
fun collectionChannelSources(): Map<String, QuerySpec> {
    val param = "${ScreenParamRefs.PREFIX}${DefaultIds.COLLECTION_PARAM}"
    return mapOf(
        DefaultIds.COLLECTION_CHANNELS_SOURCE to QuerySpec(
            source = Sources.COLLECTION_CHANNELS,
            params = mapOf("collectionId" to buildJsonObject { put("ref", param) }),
            limit = 50
        ),
        DefaultIds.COLLECTION_CHANNEL_VIDEOS_SOURCE to QuerySpec(
            source = Sources.FEED,
            filters = VideoFilters(channelInCollection = param),
            limit = 30
        )
    )
}
