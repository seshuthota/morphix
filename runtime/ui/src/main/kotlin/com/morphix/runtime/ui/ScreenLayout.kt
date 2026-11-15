package com.morphix.runtime.ui

import com.morphix.core.api.Row
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.ListLayout
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.TextSpec
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.WhenEmpty
import com.morphix.runtime.engine.SourceState
import com.morphix.runtime.engine.key
import com.morphix.core.model.SourceError

/** The screen grid has 12 tracks so 1, 2, 3 and 4 columns all divide it evenly. */
const val GRID_TRACKS = 12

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

    data class Video(val nodeId: String, val row: Row.Video, val spec: VideoListSpec, override val span: Int) : GridItem {
        override val key = "$nodeId/${row.key}"
        override val contentType = if (spec.layout == ListLayout.Grid) "video-grid" else "video-${spec.cardStyle}"
    }

    data class Carousel(val nodeId: String, val rows: List<Row.Video>, val spec: VideoListSpec) : GridItem {
        override val key = "carousel:$nodeId"
        override val span = GRID_TRACKS
        override val contentType = "carousel"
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

/** What the whole screen shows: the grid, or a full-page state owned by the paginating list. */
sealed interface ScreenBody {
    data class Grid(val items: List<GridItem>, val paginatingNodeId: String?) : ScreenBody

    data object FullLoading : ScreenBody

    data class FullError(val error: SourceError) : ScreenBody

    data class FullEmpty(val nodeId: String, val message: String, val actionLabel: String?) : ScreenBody
}

/** Pure layout of a screen from its definition and data. Total for any decoded screen. */
object ScreenLayout {

    fun body(screen: Screen, sources: Map<String, SourceState>): ScreenBody {
        val paginating = screen.root.paginatingList()
        val items = flatten(screen.root, sources)
        if (paginating != null) {
            val state = sources[paginating.id] ?: SourceState()
            val spec = VideoListSpec.of(paginating)
            val rows = state.rows.filterIsInstance<Row.Video>()
            if (rows.isEmpty()) {
                when {
                    state.isInitialLoading -> return ScreenBody.FullLoading
                    state.error != null -> return ScreenBody.FullError(state.error!!)
                    items.all { it is GridItem.Empty && it.nodeId == paginating.id || it is GridItem.Header } ->
                        return ScreenBody.FullEmpty(paginating.id, spec.emptyMessage, spec.emptyAction?.label)
                }
            }
        }
        return ScreenBody.Grid(items, paginating?.id)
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
        }
    }

    private fun component(node: Node.Component, sources: Map<String, SourceState>): List<GridItem> {
        if (node.component != ComponentNames.VIDEO_LIST) {
            return if (isEmpty(node, sources) && node.component == ComponentNames.TEXT) emptyList() else listOf(GridItem.Leaf(node))
        }
        val spec = VideoListSpec.of(node)
        val state = sources[node.id] ?: SourceState()
        val all = state.rows.filterIsInstance<Row.Video>()
        val rows = if (spec.paginate) all else all.take(spec.maxItems)
        if (rows.isEmpty()) {
            if (spec.whenEmpty == WhenEmpty.Hide) return emptyList()
            return listOf(
                when {
                    state.isInitialLoading -> GridItem.Loading(node.id)
                    state.error != null -> GridItem.Failure(node.id, state.error!!)
                    else -> GridItem.Empty(node.id, spec.emptyMessage, spec.emptyAction?.label)
                },
            )
        }
        val items: List<GridItem> = when (spec.layout) {
            ListLayout.Carousel -> listOf(GridItem.Carousel(node.id, rows, spec))
            ListLayout.List -> rows.map { GridItem.Video(node.id, it, spec, GRID_TRACKS) }
            ListLayout.Grid -> rows.map { GridItem.Video(node.id, it, spec, GRID_TRACKS / spec.columns.coerceIn(1, 4)) }
        }
        return if (spec.paginate && state.isLoadingMore) items + GridItem.LoadingMore(node.id) else items
    }

    /**
     * "Empty" for section hiding: renders nothing. A list with `whenEmpty = hide` and no rows
     * (including while loading) is empty; one that shows a message never is. Spacers are decoration
     * and blank texts say nothing, so neither keeps a section visible.
     */
    fun isEmpty(node: Node, sources: Map<String, SourceState>): Boolean = when (node) {
        is Node.Container -> node.children.all { isEmpty(it, sources) }
        is Node.Component -> when (node.component) {
            ComponentNames.VIDEO_LIST -> {
                val spec = VideoListSpec.of(node)
                spec.whenEmpty == WhenEmpty.Hide &&
                    sources[node.id]?.rows.orEmpty().none { it is Row.Video }
            }
            ComponentNames.TEXT -> TextSpec.of(node).text.isBlank()
            ComponentNames.SPACER -> true
            ComponentNames.SEARCH_BAR -> false
            else -> true
        }
    }

    private fun Node.paginatingList(): Node.Component? {
        var found: Node.Component? = null
        fun visit(node: Node, flattenable: Boolean) {
            when (node) {
                is Node.Component -> if (found == null && flattenable &&
                    node.component == ComponentNames.VIDEO_LIST
                ) {
                    val spec = VideoListSpec.of(node)
                    if (spec.paginate && spec.layout != ListLayout.Carousel) found = node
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
