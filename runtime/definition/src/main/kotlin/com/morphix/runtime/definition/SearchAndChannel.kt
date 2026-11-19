package com.morphix.runtime.definition

import com.morphix.core.api.Sources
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
    const val SEARCH_CHANNELS_SECTION = "search_channels_section"
    const val SEARCH_CHANNELS = "search_channels"
    const val SEARCH_VIDEOS_SECTION = "search_videos_section"
    const val SEARCH_VIDEOS = "search_videos"
    const val SEARCH_EMPTY = "search_empty"
    const val SEARCH_SOURCE = "searchResults"
    const val QUERY_PARAM = "query"
    const val KIND_PARAM = "kind"

    const val CHANNEL = "channel"
    const val CHANNEL_ROOT = "channel_root"
    const val CHANNEL_HEADER = "channel_header"
    const val CHANNEL_VIDEOS = "channel_videos"
    const val CHANNEL_SOURCE = "channelInfo"
    const val CHANNEL_VIDEOS_SOURCE = "channelUploads"
    const val CHANNEL_PARAM = "url"

    const val UPGRADE_SUMMARY = "Search and channel pages from the layout"

    private fun ref(param: String): JsonObject = buildJsonObject { put("ref", "${ScreenParamRefs.PREFIX}$param") }

    val dataSources: Map<String, QuerySpec>
        get() = linkedMapOf(
            SEARCH_SOURCE to QuerySpec(
                Sources.SEARCH,
                params = mapOf("text" to ref(QUERY_PARAM), "kind" to ref(KIND_PARAM)),
                limit = 20
            ),
            CHANNEL_SOURCE to QuerySpec(Sources.CHANNEL, params = mapOf("channel" to ref(CHANNEL_PARAM)), limit = 1),
            CHANNEL_VIDEOS_SOURCE to QuerySpec(Sources.CHANNEL_VIDEOS, params = mapOf("channel" to ref(CHANNEL_PARAM)), limit = 20)
        )

    fun searchScreen(): Screen = Screen(
        id = SEARCH,
        title = "Search",
        params = listOf(ScreenParam(QUERY_PARAM, default = ""), ScreenParam(KIND_PARAM, default = "all")),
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
                        put(
                            "options",
                            buildJsonArray {
                                listOf("All" to "all", "Videos" to "videos", "Channels" to "channels").forEach { (label, value) ->
                                    add(
                                        buildJsonObject {
                                            put("label", label)
                                            put("value", value)
                                        }
                                    )
                                }
                            }
                        )
                    }
                ),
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
                            },
                            data = SEARCH_SOURCE
                        )
                    )
                ),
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

    fun channelScreen(): Screen = Screen(
        id = CHANNEL,
        title = "Channel",
        params = listOf(ScreenParam(CHANNEL_PARAM, required = true)),
        root = Node.Container(
            id = CHANNEL_ROOT,
            kind = ContainerKind.Column,
            children = listOf(
                Node.Component(id = CHANNEL_HEADER, component = ComponentNames.CHANNEL_HEADER, data = CHANNEL_SOURCE),
                Node.Component(
                    id = CHANNEL_VIDEOS,
                    component = ComponentNames.VIDEO_LIST,
                    props = buildJsonObject {
                        put("paginate", true)
                        put("showChannelName", false)
                        put("showChannelAvatar", false)
                        put("whenEmpty", "message")
                        put("emptyMessage", "This channel has no videos.")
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
