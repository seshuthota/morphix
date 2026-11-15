package com.morphix.runtime.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.morphix.core.api.Row as DataRow
import com.morphix.core.api.WatchState
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.model.VideoItem
import com.morphix.runtime.definition.CardStyleSpec
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.ListLayout
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.SearchBarSpec
import com.morphix.runtime.definition.SpacerSize
import com.morphix.runtime.definition.SpacerSpec
import com.morphix.runtime.definition.TextAlignSpec
import com.morphix.runtime.definition.TextSpec
import com.morphix.runtime.definition.TextStyleSpec
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.engine.SourceState

/** Callbacks from rendered components back to the screen runtime. */
class RenderActions(
    val onItemClick: (nodeId: String, row: DataRow) -> Unit = { _, _ -> },
    val onEmptyAction: (nodeId: String) -> Unit = {},
    val onSearch: (text: String) -> Unit = {},
    val onRetry: () -> Unit = {},
)

private val Gutter = 16.dp
private val CarouselCardWidth = 320.dp

internal fun VideoListSpec.cardProps(cornerRadius: androidx.compose.ui.unit.Dp): VideoCardProps = VideoCardProps(
    style = when {
        layout == ListLayout.Grid -> CardStyle.Grid
        cardStyle == CardStyleSpec.Compact -> CardStyle.Compact
        cardStyle == CardStyleSpec.Large -> CardStyle.Large
        else -> CardStyle.Standard
    },
    thumbnailRatio = thumbnailRatio.ratio,
    showDuration = showDuration,
    showViews = showViews,
    showUploadDate = showUploadDate,
    showChannelName = showChannelName,
    showChannelAvatar = showChannelAvatar,
    titleMaxLines = titleMaxLines,
    cornerRadius = cornerRadius,
)

internal fun DataRow.Video.toVideoItem() = VideoItem(
    id = id,
    url = url,
    title = title,
    channelId = channelId,
    channelName = channelName,
    channelUrl = channelUrl,
    channelAvatarUrl = channelAvatarUrl,
    thumbnailUrl = thumbnailUrl,
    durationSec = durationSec,
    uploadedAt = uploadedAt,
    viewCount = viewCount,
    isShort = isShort,
    isLive = isLive,
)

internal fun DataRow.Video.progress(): Float? {
    val duration = durationSec?.takeIf { it > 0 } ?: return null
    if (watchState != WatchState.InProgress || positionMs <= 0) return null
    return (positionMs / 1000f / duration).coerceIn(0f, 1f)
}

@Composable
internal fun RenderedVideo(
    nodeId: String,
    row: DataRow.Video,
    spec: VideoListSpec,
    actions: RenderActions,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalThemeTokens.current
    VideoCard(
        props = spec.cardProps(tokens.cornerRadius),
        video = row.toVideoItem(),
        onClick = { actions.onItemClick(nodeId, row) },
        progress = if (spec.showProgress) row.progress() else null,
        modifier = modifier.testTag("video:$nodeId:${row.id}"),
    )
}

@Composable
internal fun RenderedCarousel(
    nodeId: String,
    rows: List<DataRow.Video>,
    spec: VideoListSpec,
    actions: RenderActions,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Gutter),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("carousel:$nodeId"),
    ) {
        items(rows, key = { it.id }, contentType = { "carousel-card" }) { row ->
            RenderedVideo(nodeId, row, spec, actions, Modifier.width(CarouselCardWidth))
        }
    }
}

@Composable
internal fun RenderedLeaf(node: Node.Component, actions: RenderActions, modifier: Modifier = Modifier) {
    when (node.component) {
        ComponentNames.TEXT -> {
            val spec = TextSpec.of(node)
            Text(
                text = spec.text,
                style = when (spec.style) {
                    TextStyleSpec.Title -> MaterialTheme.typography.titleLarge
                    TextStyleSpec.Body -> MaterialTheme.typography.bodyMedium
                    TextStyleSpec.Caption -> MaterialTheme.typography.bodySmall
                },
                color = if (spec.style == TextStyleSpec.Caption) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                textAlign = when (spec.align) {
                    TextAlignSpec.Start -> TextAlign.Start
                    TextAlignSpec.Center -> TextAlign.Center
                    TextAlignSpec.End -> TextAlign.End
                },
                modifier = modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp).testTag("text:${node.id}"),
            )
        }
        ComponentNames.SPACER -> Spacer(
            modifier.height(
                when (SpacerSpec.of(node).size) {
                    SpacerSize.S -> 8.dp
                    SpacerSize.M -> 16.dp
                    SpacerSize.L -> 32.dp
                },
            ).testTag("spacer:${node.id}"),
        )
        ComponentNames.SEARCH_BAR -> SearchBarField(node, SearchBarSpec.of(node), actions, modifier)
        else -> Unit // Unknown components render nothing; the validator keeps them out.
    }
}

@Composable
private fun SearchBarField(node: Node.Component, spec: SearchBarSpec, actions: RenderActions, modifier: Modifier) {
    var text by rememberSaveable(node.id) { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text(spec.placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { actions.onSearch(text) }),
        modifier = modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).testTag("search:${node.id}"),
    )
}

@Composable
internal fun RenderedGridItem(item: GridItem, actions: RenderActions) {
    val spacing = LocalThemeTokens.current.itemSpacing
    when (item) {
        is GridItem.Header -> SectionHeader(title = item.title, modifier = Modifier.padding(top = 8.dp).testTag("section:${item.nodeId}"))
        is GridItem.Video -> {
            val horizontal = if (item.spec.layout == ListLayout.Grid) 6.dp else Gutter
            RenderedVideo(item.nodeId, item.row, item.spec, actions, Modifier.padding(horizontal = horizontal, vertical = spacing))
        }
        is GridItem.Carousel -> RenderedCarousel(item.nodeId, item.rows, item.spec, actions)
        is GridItem.Inline -> RenderedInline(item.node, actions)
        is GridItem.Leaf -> RenderedLeaf(item.node, actions)
        is GridItem.Empty -> EmptyState(
            title = "Nothing here",
            message = item.message,
            actionLabel = item.actionLabel,
            onAction = item.actionLabel?.let { { actions.onEmptyAction(item.nodeId) } },
            modifier = Modifier.testTag("empty:${item.nodeId}"),
        )
        is GridItem.Loading -> LoadingState(Modifier.testTag("loading:${item.nodeId}"))
        is GridItem.Failure -> ErrorState(item.error, onRetry = actions.onRetry, modifier = Modifier.testTag("error:${item.nodeId}"))
        is GridItem.LoadingMore -> LoadingState(Modifier.testTag("more:${item.nodeId}"))
    }
}

/** Data for inline content, provided by the screen so [GridItem.Inline] stays a pure key. */
internal val LocalSources = androidx.compose.runtime.staticCompositionLocalOf<Map<String, SourceState>> { emptyMap() }

/**
 * Non-lazy rendering for content under a row or grid container. Lists are bounded by `maxItems`
 * (pagination is not allowed here), so the inline content has a finite height.
 */
@Composable
internal fun RenderedInline(node: Node, actions: RenderActions, modifier: Modifier = Modifier) {
    val sources = LocalSources.current
    if (ScreenLayout.isEmpty(node, sources)) return
    when (node) {
        is Node.Container -> when (node.kind) {
            ContainerKind.Row -> Row(modifier.fillMaxWidth().testTag("row:${node.id}")) {
                node.children.forEach { child ->
                    Column(Modifier.weight(1f)) { RenderedInline(child, actions) }
                }
            }
            ContainerKind.Grid -> Column(modifier.fillMaxWidth().testTag("grid:${node.id}")) {
                val columns = (node.columns ?: 2).coerceIn(1, 4)
                node.children.chunked(columns).forEach { chunk ->
                    Row(Modifier.fillMaxWidth()) {
                        chunk.forEach { child -> Column(Modifier.weight(1f)) { RenderedInline(child, actions) } }
                        repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            ContainerKind.Column -> Column(modifier.fillMaxWidth()) {
                node.children.forEach { RenderedInline(it, actions) }
            }
            ContainerKind.Section -> Column(modifier.fillMaxWidth()) {
                SectionHeader(title = node.title.orEmpty(), modifier = Modifier.testTag("section:${node.id}"))
                node.children.forEach { RenderedInline(it, actions) }
            }
        }
        is Node.Component -> if (node.component == ComponentNames.VIDEO_LIST) {
            InlineVideoList(node, sources[node.id] ?: SourceState(), actions, modifier)
        } else {
            RenderedLeaf(node, actions, modifier)
        }
    }
}

@Composable
private fun InlineVideoList(node: Node.Component, state: SourceState, actions: RenderActions, modifier: Modifier) {
    val spec = VideoListSpec.of(node)
    val rows = state.rows.filterIsInstance<DataRow.Video>().take(spec.maxItems)
    if (rows.isEmpty()) {
        // Same item the flattened path would show.
        ScreenLayout.flatten(node, mapOf(node.id to state)).forEach { RenderedGridItem(it, actions) }
        return
    }
    val spacing = LocalThemeTokens.current.itemSpacing
    when (spec.layout) {
        ListLayout.Carousel -> RenderedCarousel(node.id, rows, spec, actions)
        ListLayout.List -> Column(modifier.fillMaxWidth()) {
            rows.forEach { RenderedVideo(node.id, it, spec, actions, Modifier.padding(horizontal = 8.dp, vertical = spacing)) }
        }
        ListLayout.Grid -> Column(modifier.fillMaxWidth()) {
            val columns = spec.columns.coerceIn(1, 4)
            rows.chunked(columns).forEach { chunk ->
                Row(Modifier.fillMaxWidth()) {
                    chunk.forEach { row ->
                        Column(Modifier.weight(1f)) {
                            RenderedVideo(node.id, row, spec, actions, Modifier.padding(4.dp))
                        }
                    }
                    repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
