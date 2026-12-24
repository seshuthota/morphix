package com.morphix.runtime.definition

import com.morphix.core.api.Sources
import com.morphix.core.model.VideoSearchOptions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Search and the channel page as definition screens (plan P8, D2). The shell opens them in place of
 * its native screens whenever the definition has them: `native.search` (the top bar's search button
 * and `navigate`) goes to [SEARCH], and `openChannel` to [CHANNEL] with its [CHANNEL_PARAM].
 */
object SearchAndChannel {
    const val SEARCH = "search"
    const val SEARCH_ROOT = "search_root"
    const val SEARCH_BAR = "search_bar"
    const val SEARCH_KIND = "search_kind"
    const val SEARCH_FILTERS = "search_filters"
    const val SEARCH_CHANNELS_SECTION = "search_channels_section"
    const val SEARCH_CHANNELS = "search_channels"
    const val SEARCH_PLAYLISTS_SECTION = "search_playlists_section"
    const val SEARCH_PLAYLISTS = "search_playlists"
    const val SEARCH_VIDEOS_SECTION = "search_videos_section"
    const val SEARCH_VIDEOS = "search_videos"
    const val SEARCH_EMPTY = "search_empty"
    const val SEARCH_SOURCE = "searchResults"
    const val QUERY_PARAM = "query"
    const val KIND_PARAM = "kind"

    const val CHANNEL = "channel"
    const val CHANNEL_ROOT = "channel_root"
    const val CHANNEL_HEADER = "channel_header"
    const val CHANNEL_TABS = "channel_tabs"
    const val CHANNEL_PLAYLISTS = "channel_playlists"
    const val CHANNEL_VIDEOS = "channel_videos"
    const val CHANNEL_SOURCE = "channelInfo"
    const val CHANNEL_VIDEOS_SOURCE = "channelUploads"
    const val CHANNEL_PARAM = "url"
    const val TAB_PARAM = "tab"

    const val UPGRADE_SUMMARY = "Search and channel pages from the layout"
    const val BROWSE_UPGRADE_SUMMARY = "Filters and playlists in search; Shorts, Live and playlists on channel pages"

    private fun ref(param: String): JsonObject = buildJsonObject { put("ref", "${ScreenParamRefs.PREFIX}$param") }

    val dataSources: Map<String, QuerySpec>
        get() = linkedMapOf(
            SEARCH_SOURCE to QuerySpec(
                Sources.SEARCH,
                params = mapOf("text" to ref(QUERY_PARAM), "kind" to ref(KIND_PARAM)) + filterRefs,
                limit = 20
            ),
            CHANNEL_SOURCE to QuerySpec(Sources.CHANNEL, params = mapOf("channel" to ref(CHANNEL_PARAM)), limit = 1),
            CHANNEL_VIDEOS_SOURCE to QuerySpec(
                Sources.CHANNEL_VIDEOS,
                params = mapOf("channel" to ref(CHANNEL_PARAM), "tab" to ref(TAB_PARAM)),
                limit = 20
            )
        )

    fun searchScreen(): Screen = Screen(
        id = SEARCH,
        title = "Search",
        params = listOf(ScreenParam(QUERY_PARAM, default = ""), ScreenParam(KIND_PARAM, default = "all")) + filterParams,
        root = Node.Container(
            id = SEARCH_ROOT,
            kind = ContainerKind.Column,
            children = listOf(
                Node.Component(
                    id = SEARCH_BAR,
                    component = ComponentNames.SEARCH_BAR,
                    props = buildJsonObject {
                        put("placeholder", "Search YouTube")
                        put("writes", QUERY_PARAM)
                        put("writeOn", "submit")
                        put("suggestions", true)
                    }
                ),
                Node.Component(
                    id = SEARCH_KIND,
                    component = ComponentNames.FILTER_CHIPS,
                    props = buildJsonObject {
                        put("writes", KIND_PARAM)
                        put("options", options("All" to "all", "Videos" to "videos", "Channels" to "channels", PLAYLISTS_CHIP))
                    }
                ),
                searchFilters(),
                Node.Component(
                    id = SEARCH_EMPTY,
                    component = ComponentNames.EMPTY_HINT,
                    props = buildJsonObject {
                        put("title", "No results")
                        put("message", "Nothing matched. Try different words or another filter.")
                    },
                    data = SEARCH_SOURCE
                ),
                Node.Container(
                    id = SEARCH_CHANNELS_SECTION,
                    kind = ContainerKind.Section,
                    title = "Channels",
                    children = listOf(
                        Node.Component(
                            id = SEARCH_CHANNELS,
                            component = ComponentNames.CHANNEL_LIST,
                            props = buildJsonObject {
                                put("maxItems", 3)
                                put("showSubscriberCount", true)
                                put("paginate", true)
                            },
                            data = SEARCH_SOURCE
                        )
                    )
                ),
                searchPlaylists(),
                Node.Container(
                    id = SEARCH_VIDEOS_SECTION,
                    kind = ContainerKind.Section,
                    title = "Videos",
                    children = listOf(
                        Node.Component(
                            id = SEARCH_VIDEOS,
                            component = ComponentNames.VIDEO_LIST,
                            props = buildJsonObject {
                                put("cardStyle", "compact")
                                put("paginate", true)
                            },
                            data = SEARCH_SOURCE
                        )
                    )
                )
            )
        )
    )

    private val filterRefs: Map<String, JsonObject> get() = VideoSearchOptions.params.keys.associateWith { ref(it) }

    private val filterParams = VideoSearchOptions.params.map { (name, values) -> ScreenParam(name, default = values.first()) }

    /** Date, length and order side by side. YouTube applies them to videos only. */
    private fun searchFilters() = Node.Container(
        id = SEARCH_FILTERS,
        kind = ContainerKind.Row,
        children = listOf(
            filterMenu(
                VideoSearchOptions.UPLOADED,
                "Date",
                "Any date" to "any",
                "Today" to "today",
                "This week" to "week",
                "This month" to "month",
                "This year" to "year"
            ),
            filterMenu(
                VideoSearchOptions.LENGTH,
                "Length",
                "Any length" to "any",
                "Under 4 min" to "short",
                "4 to 20 min" to "medium",
                "Over 20 min" to "long"
            ),
            filterMenu(VideoSearchOptions.ORDER, "Sort", "Relevance" to "relevance", "Most viewed" to "views")
        )
    )

    private fun filterMenu(param: String, name: String, vararg choices: Pair<String, String>) = Node.Component(
        id = "search_$param",
        component = ComponentNames.FILTER_CHIPS,
        props = buildJsonObject {
            put("writes", param)
            put("menu", name)
            put("showWhen", "$KIND_PARAM=all|videos")
            put("options", options(*choices))
        }
    )

    /** A few among mixed results, all of them under the Playlists chip. */
    private fun searchPlaylists() = Node.Container(
        id = SEARCH_PLAYLISTS_SECTION,
        kind = ContainerKind.Section,
        title = "Playlists",
        children = listOf(
            Node.Component(
                id = SEARCH_PLAYLISTS,
                component = ComponentNames.PLAYLIST_LIST,
                props = buildJsonObject {
                    put("maxItems", 2)
                    put("paginate", true)
                },
                data = SEARCH_SOURCE
            )
        )
    )

    private fun channelPlaylists() = Node.Component(
        id = CHANNEL_PLAYLISTS,
        component = ComponentNames.PLAYLIST_LIST,
        props = buildJsonObject {
            put("showChannelName", false)
            put("paginate", true)
        },
        data = CHANNEL_VIDEOS_SOURCE
    )

    private const val NOTHING_IN_TAB = "This channel has nothing here."

    private const val PLAYLISTS = "playlists"
    private val PLAYLISTS_CHIP = "Playlists" to PLAYLISTS

    private val tabParam = ScreenParam(TAB_PARAM, default = "videos")

    private fun options(vararg choices: Pair<String, String>) = buildJsonArray {
        choices.forEach { (label, value) ->
            add(
                buildJsonObject {
                    put("label", label)
                    put("value", value)
                }
            )
        }
    }

    private fun tabChips() = Node.Component(
        id = CHANNEL_TABS,
        component = ComponentNames.FILTER_CHIPS,
        props = buildJsonObject {
            put("writes", TAB_PARAM)
            put("options", options("Videos" to "videos", "Shorts" to "shorts", "Live" to "live", PLAYLISTS_CHIP))
        }
    )

    fun channelScreen(): Screen = Screen(
        id = CHANNEL,
        title = "Channel",
        params = listOf(ScreenParam(CHANNEL_PARAM, required = true), tabParam),
        root = Node.Container(
            id = CHANNEL_ROOT,
            kind = ContainerKind.Column,
            children = listOf(
                Node.Component(id = CHANNEL_HEADER, component = ComponentNames.CHANNEL_HEADER, data = CHANNEL_SOURCE),
                tabChips(),
                channelPlaylists(),
                Node.Component(
                    id = CHANNEL_VIDEOS,
                    component = ComponentNames.VIDEO_LIST,
                    props = buildJsonObject {
                        put("paginate", true)
                        put("showChannelName", false)
                        put("showChannelAvatar", false)
                        put("whenEmpty", "message")
                        put("emptyMessage", NOTHING_IN_TAB)
                    },
                    data = CHANNEL_VIDEOS_SOURCE
                )
            )
        )
    )

    /**
     * Adds the two screens and their sources to a saved definition that predates them. Null when
     * the definition already has them, or when one of their ids is taken by something else.
     */
    fun upgrade(experience: Experience): Patch? {
        val screens = listOf(searchScreen(), channelScreen()).filter { experience.screen(it.id) == null }
        if (screens.isEmpty()) return null
        val ids = screens.flatMap { it.root.allIds() }
        if (ids.any { experience.findNode(it) != null }) return null
        val sources = dataSources.filter { (name, _) -> screens.any { screen -> screen.mentions(name) } }
        if (sources.any { (name, query) -> experience.dataSources[name]?.let { it != query } == true }) return null
        return Patch(
            sources.filter { it.key !in experience.dataSources }.map { (name, query) -> PatchOp.SetDataSource(name, query) } +
                screens.map { PatchOp.AddScreen(it) }
        )
    }

    /**
     * Brings a saved search and channel page up to date: filters in search, tabs on the channel page,
     * and playlists in both. A part whose page was changed so that it has no clear place is left out; null when
     * nothing is left to add.
     */
    fun browse(experience: Experience): Patch? {
        val ops = channelTabs(experience) + channelPlaylistOps(experience) + searchPlaylistOps(experience) +
            searchFilterOps(experience)
        return if (ops.isEmpty()) null else Patch(ops)
    }

    private fun channelTabs(experience: Experience): List<PatchOp> {
        val screen = experience.screen(CHANNEL) ?: return emptyList()
        val source = experience.dataSources[CHANNEL_VIDEOS_SOURCE] ?: return emptyList()
        if (source.source != Sources.CHANNEL_VIDEOS || "tab" in source.params) return emptyList()
        if (experience.findNode(CHANNEL_TABS) != null || screen.params.any { it.name == TAB_PARAM }) return emptyList()
        val (root, index) = screen.listOf(CHANNEL_VIDEOS_SOURCE) ?: return emptyList()
        return listOf(
            PatchOp.SetScreenParams(CHANNEL, screen.params + tabParam),
            PatchOp.SetDataSource(CHANNEL_VIDEOS_SOURCE, source.copy(params = source.params + ("tab" to ref(TAB_PARAM)))),
            PatchOp.Insert(root.id, tabChips(), index),
            PatchOp.SetProps(root.children[index].id, buildJsonObject { put("emptyMessage", NOTHING_IN_TAB) })
        )
    }

    /** The playlists go just above the videos, over the same source: a tab returns one or the other. */
    private fun channelPlaylistOps(experience: Experience): List<PatchOp> {
        val screen = experience.screen(CHANNEL) ?: return emptyList()
        if (screen.showsPlaylists()) return emptyList()
        val (root, index) = screen.listOf(CHANNEL_VIDEOS_SOURCE) ?: return emptyList()
        val list = root.children[index].id
        val tabs = experience.findNode(CHANNEL_TABS)?.second
        // Chips this upgrade adds already have Playlists; the list then goes under them.
        if (tabs == null) {
            if (channelTabs(experience).isEmpty()) return emptyList()
            return listOf(PatchOp.Insert(root.id, channelPlaylists(), index + 1))
        }
        val chips = tabs.withPlaylistsChip(TAB_PARAM) ?: return emptyList()
        return listOf(chips, PatchOp.Insert(root.id, channelPlaylists(), root.children.indexOfFirst { it.id == list }))
    }

    /** Right under the kind chips, whose param the filters look at. */
    private fun searchFilterOps(experience: Experience): List<PatchOp> {
        val screen = experience.screen(SEARCH) ?: return emptyList()
        val source = experience.dataSources[SEARCH_SOURCE]?.takeIf { it.source == Sources.SEARCH } ?: return emptyList()
        val names = VideoSearchOptions.params.keys
        if (names.any { it in source.params } || screen.params.any { it.name in names }) return emptyList()
        if (screen.params.none { it.name == KIND_PARAM } ||
            searchFilters().allIds().any { experience.findNode(it) != null }
        ) {
            return emptyList()
        }
        val root = screen.root as? Node.Container ?: return emptyList()
        val index = root.children.indexOfFirst { it.id == SEARCH_KIND }
        if (index < 0) return emptyList()
        return listOf(
            PatchOp.SetScreenParams(SEARCH, screen.params + filterParams),
            PatchOp.SetDataSource(SEARCH_SOURCE, source.copy(params = source.params + filterRefs)),
            PatchOp.Insert(root.id, searchFilters(), index + 1)
        )
    }

    private fun searchPlaylistOps(experience: Experience): List<PatchOp> {
        val screen = experience.screen(SEARCH) ?: return emptyList()
        if (screen.showsPlaylists() || experience.dataSources[SEARCH_SOURCE]?.source != Sources.SEARCH) return emptyList()
        val root = screen.root as? Node.Container ?: return emptyList()
        val index = root.children.indexOfFirst { it.id == SEARCH_VIDEOS_SECTION }
        val chips = experience.findNode(SEARCH_KIND)?.second?.withPlaylistsChip(KIND_PARAM)
        if (index < 0 || chips == null) return emptyList()
        val channels = experience.findNode(SEARCH_CHANNELS)?.second
            .takeIf { it is Node.Component && it.component == ComponentNames.CHANNEL_LIST && it.data == SEARCH_SOURCE }
        return listOfNotNull(
            chips,
            channels?.let { PatchOp.SetProps(it.id, buildJsonObject { put("paginate", true) }) },
            PatchOp.Insert(root.id, searchPlaylists(), index)
        )
    }

    /** The op that adds a Playlists chip after the chips a node has; null when it has no room or writes something else. */
    private fun Node.withPlaylistsChip(param: String): PatchOp? {
        if (this !is Node.Component || component != ComponentNames.FILTER_CHIPS) return null
        val spec = FilterChipsSpec.of(this)
        if (spec.writes != param || spec.options.isEmpty() || spec.options.size >= MAX_CHIPS) return null
        if (spec.options.any { it.value == PLAYLISTS }) return null
        val all = spec.options.map { it.label to it.value } + PLAYLISTS_CHIP
        return PatchOp.SetProps(id, buildJsonObject { put("options", options(*all.toTypedArray())) })
    }

    private const val MAX_CHIPS = 8

    /** The root and the place in it of the first video list over [source]. */
    private fun Screen.listOf(source: String): Pair<Node.Container, Int>? {
        val container = root as? Node.Container ?: return null
        val index = container.children.indexOfFirst {
            it is Node.Component && it.component == ComponentNames.VIDEO_LIST && it.data == source
        }
        return if (index < 0) null else container to index
    }

    private fun Screen.showsPlaylists(): Boolean = root.components().any { it.component == ComponentNames.PLAYLIST_LIST }

    private fun Node.allIds(): List<String> = when (this) {
        is Node.Component -> listOf(id)
        is Node.Container -> listOf(id) + children.flatMap { it.allIds() }
    }

    private fun Screen.mentions(source: String): Boolean {
        fun visit(node: Node): Boolean = when (node) {
            is Node.Component -> node.data == source
            is Node.Container -> node.children.any(::visit)
        }
        return visit(root)
    }
}
