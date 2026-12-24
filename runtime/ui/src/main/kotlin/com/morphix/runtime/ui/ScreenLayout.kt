package com.morphix.runtime.ui

import com.morphix.core.api.Row
import com.morphix.core.api.WatchState
import com.morphix.core.model.SourceError
import com.morphix.runtime.definition.ButtonSpec
import com.morphix.runtime.definition.ChannelHeaderSpec
import com.morphix.runtime.definition.ChannelListSpec
import com.morphix.runtime.definition.CollectionListSpec
import com.morphix.runtime.definition.CollectionProgressSpec
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DayBarsSpec
import com.morphix.runtime.definition.EmptyHintSpec
import com.morphix.runtime.definition.LabelledActionSpec
import com.morphix.runtime.definition.ListLayout
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.PlaylistListSpec
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.StatSpec
import com.morphix.runtime.definition.TextSpec
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.WhenEmpty
import com.morphix.runtime.definition.itemActionSpecs
import com.morphix.runtime.definition.pagingLayout
import com.morphix.runtime.engine.SourceState
import com.morphix.runtime.engine.key

/** The screen grid has 12 tracks so 1, 2, 3 and 4 columns all divide it evenly. */
const val GRID_TRACKS = 12

/** One selectable tab of a `tabs` root. */
data class GridTab(val id: String, val title: String)

/**
 * One item of the screen's single lazy vertical grid. The scrolling rule (plan §4.2) lives here:
 * vertical lists and grids under column/section flatten into cells, carousels are one item with
 * a lazy row, and row/grid containers render inline as one item. Nothing nests vertical scrolling.
 */
sealed interface GridItem {
    val key: String
    val span: Int
    val contentType: String

    data class Header(val nodeId: String, val title: String) : GridItem {
        override val key = "h:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "header"
    }

    /** A day heading inside a list grouped by watch date. */
    data class DateHeader(val nodeId: String, val label: String) : GridItem {
        override val key = "d:$nodeId/$label"
        override val span = GRID_TRACKS
        override val contentType = "date-header"
    }

    /** A heading inside a list grouped by an item field, with how much of the group is watched. */
    data class GroupHeader(val nodeId: String, val label: String, val note: String?, val done: Int, val total: Int) : GridItem {
        override val key = "g:$nodeId/$label"
        override val span = GRID_TRACKS
        override val contentType = "group-header"
    }

    data class Video(
        val nodeId: String,
        val row: Row.Video,
        val spec: VideoListSpec,
        val actions: List<LabelledActionSpec> = emptyList(),
        override val span: Int,
    ) : GridItem {
        override val key = "$nodeId/${row.key}"
        override val contentType = if (spec.layout == ListLayout.Grid) "video-grid" else "video-${spec.cardStyle}"
    }

    data class Carousel(
        val nodeId: String,
        val rows: List<Row.Video>,
        val spec: VideoListSpec,
        val actions: List<LabelledActionSpec> = emptyList()
    ) : GridItem {
        override val key = "carousel:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "carousel"
    }

    data class Channel(
        val nodeId: String,
        val row: Row.Channel,
        val spec: ChannelListSpec,
        val actions: List<LabelledActionSpec>,
    ) : GridItem {
        override val key = "$nodeId/${row.key}"
        override val span = GRID_TRACKS
        override val contentType = "channel-row"
    }

    data class ChannelCarousel(
        val nodeId: String,
        val rows: List<Row.Channel>,
        val spec: ChannelListSpec,
        val actions: List<LabelledActionSpec>,
    ) : GridItem {
        override val key = "channel-carousel:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "channel-carousel"
    }

    data class Playlist(
        val nodeId: String,
        val row: Row.Playlist,
        val spec: PlaylistListSpec,
        val actions: List<LabelledActionSpec>,
    ) : GridItem {
        override val key = "$nodeId/${row.key}"
        override val span = GRID_TRACKS
        override val contentType = "playlist-row"
    }

    data class CollectionCard(
        val nodeId: String,
        val row: Row.Collection,
        val spec: CollectionListSpec,
        val actions: List<LabelledActionSpec>,
        override val span: Int,
    ) : GridItem {
        override val key = "$nodeId/${row.key}"
        override val contentType = "collection-card"
    }

    data class Progress(
        val nodeId: String,
        val watched: Int,
        val total: Int,
        val spec: CollectionProgressSpec,
    ) : GridItem {
        override val key = "progress:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "progress"
    }

    data class StatItem(val nodeId: String, val value: String, val spec: StatSpec) : GridItem {
        override val key = "stat:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "stat"
    }

    data class DayBarsItem(val nodeId: String, val bars: List<DayBar>, val spec: DayBarsSpec) : GridItem {
        override val key = "daybars:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "daybars"
    }

    data class ButtonItem(val nodeId: String, val spec: ButtonSpec) : GridItem {
        override val key = "button:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "button"
    }

    data class Hint(
        val nodeId: String,
        val title: String,
        val message: String,
        val actionLabel: String?,
    ) : GridItem {
        override val key = "hint:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "hint"
    }

    /** A row or grid container (or anything under one), rendered without lazy layout. */
    data class Inline(val node: Node.Container) : GridItem {
        override val key = "inline:${node.id}"
        override val span = GRID_TRACKS
        override val contentType = "inline"
    }

    data class Leaf(val node: Node.Component) : GridItem {
        override val key = "leaf:${node.id}"
        override val span = GRID_TRACKS
        override val contentType = "leaf-${node.component}"
    }

    /** The top of a channel page, from the first row of a channel source. */
    data class ChannelHeaderItem(val nodeId: String, val row: Row.Channel, val spec: ChannelHeaderSpec) : GridItem {
        override val key = "channel:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "channel-header"
    }

    data class Empty(val nodeId: String, val message: String, val actionLabel: String?) : GridItem {
        override val key = "empty:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "empty"
    }

    data class Loading(val nodeId: String) : GridItem {
        override val key = "loading:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "loading"
    }

    data class Failure(val nodeId: String, val error: SourceError) : GridItem {
        override val key = "error:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "error"
    }

    data class LoadingMore(val nodeId: String) : GridItem {
        override val key = "more:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "loading-more"
    }
}

/** What the whole screen shows: the grid (optionally under a tab row), or a full-page state. */
sealed interface ScreenBody {
    data class Grid(
        val items: List<GridItem>,
        val paginatingNodeId: String?,
        val tabs: List<GridTab> = emptyList(),
        val selectedTabId: String? = null,
    ) : ScreenBody

    data object FullLoading : ScreenBody

    data class FullError(val error: SourceError) : ScreenBody

    data class FullEmpty(val nodeId: String, val message: String, val actionLabel: String?) : ScreenBody
}

/** Pure layout of a screen from its definition and data. Total for any decoded screen. */
object ScreenLayout {

    fun body(screen: Screen, sources: Map<String, SourceState>, selectedTabId: String? = null): ScreenBody {
        val root = screen.root
        val tabs = if (root is Node.Container && root.kind == ContainerKind.Tabs) {
            root.children.map { GridTab(it.id, (it as? Node.Container)?.title.orEmpty()) }
        } else {
            emptyList()
        }
        val selected = if (tabs.isEmpty()) null else tabs.firstOrNull { it.id == selectedTabId }?.id ?: tabs.first().id
        val content: Node = if (selected == null) {
            root
        } else {
            (root as Node.Container).children.firstOrNull { it.id == selected } ?: root
        }
        // The tab row already names the selected section, so its own header is left out.
        val blocks = when {
            selected != null && content is Node.Container && content.kind == ContainerKind.Section -> content.children
            content is Node.Container && content.kind == ContainerKind.Column -> content.children
            else -> listOf(content)
        }
        // A section that hides until it has rows keeps its place while it loads: whatever comes
        // after it waits, so it never appears above content the user is already looking at.
        val items = mutableListOf<GridItem>()
        val shown = mutableListOf<Node>()
        var waitingOn: Node? = null
        for (block in blocks) {
            if (isPending(block, sources)) {
                waitingOn = block
                break
            }
            shown += block
            items += flatten(block, sources)
        }
        if (waitingOn != null) {
            if (items.none { it !is GridItem.Header }) return ScreenBody.FullLoading
            items += GridItem.Loading(waitingOn.id)
        }
        val paginating = content.paginatingList()?.takeIf { list -> shown.any { it.contains(list) } }
        // A screen with an input (a search field, filter chips) keeps it on screen: its loading
        // and error states go under the input instead of replacing the page.
        val keepsInputs = shown.any { it.hasInput() }
        if (paginating != null) {
            val state = sources[paginating.id] ?: SourceState()
            val spec = VideoListSpec.of(paginating)
            if (state.rows.isEmpty() && !state.idle) {
                val inlineState = items.any { it.nodeId() == paginating.id }
                when {
                    state.isInitialLoading && keepsInputs -> if (!inlineState &&
                        items.none { it is GridItem.Loading }
                    ) {
                        items += GridItem.Loading(paginating.id)
                    }

                    state.isInitialLoading -> return ScreenBody.FullLoading

                    state.error != null && keepsInputs -> if (!inlineState) items += GridItem.Failure(paginating.id, state.error!!)

                    state.error != null -> return ScreenBody.FullError(state.error!!)

                    items.all { (it is GridItem.Empty && it.nodeId == paginating.id) || it is GridItem.Header } ->
                        return ScreenBody.FullEmpty(paginating.id, spec.emptyMessage, spec.emptyAction?.label)
                }
            }
        }
        return ScreenBody.Grid(items, paginating?.id, tabs, selected)
    }

    fun flatten(node: Node, sources: Map<String, SourceState>): List<GridItem> = when (node) {
        is Node.Component -> component(node, sources)

        is Node.Container -> when (node.kind) {
            ContainerKind.Column -> node.children.flatMap { flatten(it, sources) }

            ContainerKind.Section -> {
                if (isEmpty(node, sources)) {
                    emptyList()
                } else {
                    listOf(GridItem.Header(node.id, node.title.orEmpty())) + node.children.flatMap { flatten(it, sources) }
                }
            }

            ContainerKind.Row, ContainerKind.Grid ->
                if (isEmpty(node, sources)) emptyList() else listOf(GridItem.Inline(node))

            // A tabs container is only legal as a root, where body() selects one section.
            ContainerKind.Tabs -> emptyList()
        }
    }

    private fun component(node: Node.Component, sources: Map<String, SourceState>): List<GridItem> {
        val state = sources[node.id] ?: SourceState()
        return when (node.component) {
            ComponentNames.VIDEO_LIST -> videoList(node, state)

            ComponentNames.CHANNEL_LIST -> channelList(node, state)

            ComponentNames.PLAYLIST_LIST -> playlistList(node, state)

            ComponentNames.COLLECTION_LIST -> collectionList(node, state)

            ComponentNames.COLLECTION_PROGRESS -> {
                val rows = state.rows.filterIsInstance<Row.Video>()
                val counted = rows.filter { it.countsInProgress() }
                val watched = counted.count { it.watchState == WatchState.Completed }
                // Moments only, or a folder of channels: nothing to finish, so "0 of 0" is not shown.
                if (state.hasLoaded && counted.isEmpty()) return emptyList()
                listOf(GridItem.Progress(node.id, watched, counted.size, CollectionProgressSpec.of(node)))
            }

            ComponentNames.STAT -> StatSpec.of(node).let {
                listOf(GridItem.StatItem(node.id, WatchTimeText.stat(state.rows, it.measure), it))
            }

            ComponentNames.DAY_BARS -> DayBars.of(state.rows).let { bars ->
                if (bars.isEmpty()) emptyList() else listOf(GridItem.DayBarsItem(node.id, bars, DayBarsSpec.of(node)))
            }

            ComponentNames.BUTTON -> listOf(GridItem.ButtonItem(node.id, ButtonSpec.of(node)))

            ComponentNames.CHANNEL_HEADER -> {
                val row = state.rows.filterIsInstance<Row.Channel>().firstOrNull()
                when {
                    state.idle -> emptyList()
                    row != null -> listOf(GridItem.ChannelHeaderItem(node.id, row, ChannelHeaderSpec.of(node)))
                    state.isInitialLoading -> listOf(GridItem.Loading(node.id))
                    state.error != null -> listOf(GridItem.Failure(node.id, state.error!!))
                    else -> emptyList()
                }
            }

            ComponentNames.EMPTY_HINT -> {
                val show = node.data == null || (state.hasLoaded && !state.idle && state.rows.isEmpty())
                if (show) {
                    val spec = EmptyHintSpec.of(node)
                    listOf(GridItem.Hint(node.id, spec.title, spec.message, spec.action?.label))
                } else {
                    emptyList()
                }
            }

            else -> if (isEmpty(node, sources) && node.component == ComponentNames.TEXT) emptyList() else listOf(GridItem.Leaf(node))
        }
    }

    private fun videoList(node: Node.Component, state: SourceState): List<GridItem> {
        if (state.idle) return emptyList()
        val spec = VideoListSpec.of(node)
        val actions = node.itemActionSpecs()
        val all = state.rows.filterIsInstance<Row.Video>()
        val rows = if (spec.paginate) all else all.take(spec.maxItems)
        if (rows.isEmpty()) return withoutRows(node, state, spec.whenEmpty, spec.emptyMessage, spec.emptyAction?.label)
        val items: List<GridItem> = when (spec.layout) {
            ListLayout.Carousel -> listOf(GridItem.Carousel(node.id, rows, spec, actions))

            ListLayout.List -> rows.map { GridItem.Video(node.id, it, spec, actions, GRID_TRACKS) }.headed(node.id, spec)

            ListLayout.Grid ->
                rows.map { GridItem.Video(node.id, it, spec, actions, GRID_TRACKS / spec.columns.coerceIn(1, 4)) }.headed(node.id, spec)
        }
        return if (spec.paginate && state.isLoadingMore) items + GridItem.LoadingMore(node.id) else items
    }

    /**
     * What a list with nothing to show leaves in its place. A source can mix kinds of rows, and a
     * list that shows one kind says nothing about the others: "empty" is about the whole source.
     */
    private fun withoutRows(
        node: Node.Component,
        state: SourceState,
        whenEmpty: WhenEmpty,
        message: String,
        actionLabel: String? = null,
    ): List<GridItem> = when {
        whenEmpty == WhenEmpty.Hide || state.rows.isNotEmpty() -> emptyList()
        state.isInitialLoading -> listOf(GridItem.Loading(node.id))
        state.error != null -> listOf(GridItem.Failure(node.id, state.error!!))
        else -> listOf(GridItem.Empty(node.id, message, actionLabel))
    }

    /** Up to [maxItems] rows of one kind; all of them when the list pages and its source has no other kind. */
    private fun <T : Row> SourceState.limited(own: List<T>, paginate: Boolean, maxItems: Int): List<T> =
        if (paginate && own.size == rows.size) own else own.take(maxItems)

    /** The spinner at the end belongs to the list the new rows will join. */
    private fun SourceState.loadingMore(node: Node.Component, own: List<Row>, paginate: Boolean): List<GridItem> =
        if (paginate && isLoadingMore && own.size == rows.size) listOf(GridItem.LoadingMore(node.id)) else emptyList()

    /** The clock date headings are measured against; tests replace it. */
    internal var clock: () -> Long = System::currentTimeMillis

    private fun List<GridItem.Video>.headed(nodeId: String, spec: VideoListSpec): List<GridItem> =
        spec.groupByField?.let { grouped(nodeId, it, spec.numberGroups) } ?: dated(nodeId, spec)

    /**
     * One heading per value of [field], in the order the values first appear: an item added later joins
     * its group instead of starting it again at the end. Items without the field come last. Null when no
     * item has it.
     */
    private fun List<GridItem.Video>.grouped(nodeId: String, field: String, numbered: Boolean): List<GridItem>? {
        fun GridItem.Video.group() = row.fields[field]?.trim().orEmpty()
        if (all { it.group().isEmpty() }) return null
        val groups = groupBy { it.group() }.entries.sortedBy { it.key.isEmpty() }
        return groups.flatMapIndexed { index, (value, items) ->
            val label = when {
                value.isEmpty() -> "Other"
                numbered -> "${index + 1}. $value"
                else -> value
            }
            val note = if (value.isEmpty()) null else items.firstNotNullOfOrNull { it.row.fields[WHY]?.trim()?.ifEmpty { null } }
            val done = items.count { it.row.watchState == WatchState.Completed }
            listOf(GridItem.GroupHeader(nodeId, label, note, done, items.size)) + items
        }
    }

    /** The item field shown under its group's heading. */
    private const val WHY = "why"

    /** Puts a day heading before the first video of each day, when the list asks for it. */
    private fun List<GridItem.Video>.dated(nodeId: String, spec: VideoListSpec): List<GridItem> {
        if (!spec.groupByDate || none { it.row.watchedAt != null }) return this
        val now = clock()
        val zone = java.time.ZoneId.systemDefault()
        var previous: String? = null
        return flatMap { item ->
            val label = item.row.watchedAt?.let { DateGroups.label(it, now, zone) } ?: previous
            if (label != null && label != previous) {
                previous = label
                listOf(GridItem.DateHeader(nodeId, label), item)
            } else {
                listOf(item)
            }
        }
    }

    private fun channelList(node: Node.Component, state: SourceState): List<GridItem> {
        if (state.idle) return emptyList()
        val spec = ChannelListSpec.of(node)
        val actions = node.itemActionSpecs()
        val own = state.rows.filterIsInstance<Row.Channel>()
        val rows = state.limited(own, spec.paginate, spec.maxItems)
        if (rows.isEmpty()) return withoutRows(node, state, spec.whenEmpty, spec.emptyMessage)
        return if (spec.layout == ListLayout.Carousel) {
            listOf(GridItem.ChannelCarousel(node.id, rows, spec, actions))
        } else {
            rows.map { GridItem.Channel(node.id, it, spec, actions) } + state.loadingMore(node, own, spec.paginate)
        }
    }

    private fun playlistList(node: Node.Component, state: SourceState): List<GridItem> {
        if (state.idle) return emptyList()
        val spec = PlaylistListSpec.of(node)
        val actions = node.itemActionSpecs()
        val own = state.rows.filterIsInstance<Row.Playlist>()
        val rows = state.limited(own, spec.paginate, spec.maxItems)
        if (rows.isEmpty()) return withoutRows(node, state, spec.whenEmpty, spec.emptyMessage)
        return rows.map { GridItem.Playlist(node.id, it, spec, actions) } + state.loadingMore(node, own, spec.paginate)
    }

    private fun collectionList(node: Node.Component, state: SourceState): List<GridItem> {
        if (state.idle) return emptyList()
        val spec = CollectionListSpec.of(node)
        val actions = node.itemActionSpecs()
        val rows = state.rows.filterIsInstance<Row.Collection>().take(spec.maxItems)
        if (rows.isEmpty()) return withoutRows(node, state, spec.whenEmpty, spec.emptyMessage)
        val span = if (spec.layout == com.morphix.runtime.definition.CollectionListLayout.Grid) {
            GRID_TRACKS / spec.columns.coerceIn(1, 4)
        } else {
            GRID_TRACKS
        }
        return rows.map { GridItem.CollectionCard(node.id, it, spec, actions, span) }
    }

    /**
     * "Empty" for section hiding: renders nothing. A list with `whenEmpty = hide` and no rows
     * (including while loading) is empty; one that shows a message never is. Spacers are decoration
     * and blank texts say nothing, so neither keeps a section visible.
     */
    fun isEmpty(node: Node, sources: Map<String, SourceState>): Boolean = when (node) {
        is Node.Container -> node.children.all { isEmpty(it, sources) }

        is Node.Component -> if (sources[node.id]?.idle == true) {
            true
        } else {
            when (node.component) {
                ComponentNames.VIDEO_LIST -> {
                    val spec = VideoListSpec.of(node)
                    spec.whenEmpty == WhenEmpty.Hide &&
                        sources[node.id]?.rows.orEmpty().none { it is Row.Video }
                }

                ComponentNames.CHANNEL_LIST -> {
                    val spec = ChannelListSpec.of(node)
                    spec.whenEmpty == WhenEmpty.Hide &&
                        sources[node.id]?.rows.orEmpty().none { it is Row.Channel }
                }

                ComponentNames.PLAYLIST_LIST -> {
                    val spec = PlaylistListSpec.of(node)
                    spec.whenEmpty == WhenEmpty.Hide &&
                        sources[node.id]?.rows.orEmpty().none { it is Row.Playlist }
                }

                ComponentNames.COLLECTION_LIST -> {
                    val spec = CollectionListSpec.of(node)
                    spec.whenEmpty == WhenEmpty.Hide &&
                        sources[node.id]?.rows.orEmpty().none { it is Row.Collection }
                }

                ComponentNames.DAY_BARS -> sources[node.id]?.rows.orEmpty().none { it is Row.Day }

                ComponentNames.TEXT -> TextSpec.of(node).text.isBlank()

                ComponentNames.SPACER -> true

                else -> false
            }
        }
    }

    private fun Node.hasInput(): Boolean = when (this) {
        is Node.Component -> component == ComponentNames.SEARCH_BAR || component == ComponentNames.FILTER_CHIPS
        is Node.Container -> children.any { it.hasInput() }
    }

    private fun GridItem.nodeId(): String? = when (this) {
        is GridItem.Loading -> nodeId
        is GridItem.Failure -> nodeId
        is GridItem.Empty -> nodeId
        else -> null
    }

    /**
     * True while a list that hides when empty is still on its first load, so nobody yet knows
     * whether it will show. Only bound lists count: [sources] has an entry for each of them.
     */
    private fun isPending(node: Node, sources: Map<String, SourceState>): Boolean = when (node) {
        is Node.Container -> node.children.any { isPending(it, sources) }

        is Node.Component -> {
            val state = sources[node.id]
            val hides = when (node.component) {
                ComponentNames.VIDEO_LIST -> VideoListSpec.of(node).whenEmpty == WhenEmpty.Hide
                ComponentNames.CHANNEL_LIST -> ChannelListSpec.of(node).whenEmpty == WhenEmpty.Hide
                ComponentNames.PLAYLIST_LIST -> PlaylistListSpec.of(node).whenEmpty == WhenEmpty.Hide
                ComponentNames.COLLECTION_LIST -> CollectionListSpec.of(node).whenEmpty == WhenEmpty.Hide
                ComponentNames.DAY_BARS -> true
                else -> false
            }
            hides && state != null && state.isInitialLoading
        }
    }

    private fun Node.contains(target: Node): Boolean =
        this == target || (this is Node.Container && children.any { it.contains(target) })

    /**
     * The list whose end loads more. Lists of different rows may page over one source; the last of them stands for
     * all, because it is the one nearest the end of the screen.
     */
    private fun Node.paginatingList(): Node.Component? {
        var found: Node.Component? = null
        fun visit(node: Node, flattenable: Boolean) {
            when (node) {
                is Node.Component -> if (flattenable &&
                    found.let { it == null || (it.component != node.component && it.data == node.data) }
                ) {
                    val layout = node.pagingLayout()
                    if (layout != null && layout != ListLayout.Carousel) found = node
                }

                is Node.Container -> node.children.forEach {
                    visit(it, flattenable && node.kind != ContainerKind.Row && node.kind != ContainerKind.Grid)
                }
            }
        }
        visit(this, true)
        return found
    }
}
