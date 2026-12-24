package com.morphix.runtime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.core.api.Row as DataRow
import com.morphix.core.api.WatchState
import com.morphix.core.api.toVideoItem
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.ChannelAvatar
import com.morphix.core.designsystem.component.ChannelRow
import com.morphix.core.designsystem.component.ChannelRowProps
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.designsystem.component.PlaylistRow
import com.morphix.core.designsystem.component.SectionHeader
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import com.morphix.core.designsystem.text.Formatters
import com.morphix.core.model.BuiltInCollections
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.PlaylistSummary
import com.morphix.runtime.definition.ButtonSpec
import com.morphix.runtime.definition.ButtonStyle
import com.morphix.runtime.definition.CardStyleSpec
import com.morphix.runtime.definition.ChannelListSpec
import com.morphix.runtime.definition.CollectionListLayout
import com.morphix.runtime.definition.CollectionListSpec
import com.morphix.runtime.definition.CollectionProgressSpec
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DayBarsSpec
import com.morphix.runtime.definition.EmptyHintSpec
import com.morphix.runtime.definition.FilterChipsSpec
import com.morphix.runtime.definition.LabelledActionSpec
import com.morphix.runtime.definition.ListLayout
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.PlaylistListSpec
import com.morphix.runtime.definition.ProgressStyle
import com.morphix.runtime.definition.SearchBarSpec
import com.morphix.runtime.definition.SpacerSize
import com.morphix.runtime.definition.SpacerSpec
import com.morphix.runtime.definition.StatMeasure
import com.morphix.runtime.definition.StatSpec
import com.morphix.runtime.definition.TextAlignSpec
import com.morphix.runtime.definition.TextSpec
import com.morphix.runtime.definition.TextStyleSpec
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.itemActionSpecs
import com.morphix.runtime.engine.SourceState
import kotlinx.coroutines.delay

/** Callbacks from rendered components back to the screen runtime. */
class RenderActions(
    val onItemClick: (nodeId: String, row: DataRow) -> Unit = { _, _ -> },
    val onItemAction: (nodeId: String, index: Int, row: DataRow) -> Unit = { _, _, _ -> },
    val onEmptyAction: (nodeId: String) -> Unit = {},
    val onButtonAction: (nodeId: String) -> Unit = {},
    val onSearch: (text: String) -> Unit = {},
    /** A SearchBar with `writes`: (param name, text) on this screen. */
    val onParam: (name: String, value: String) -> Unit = { _, _ -> },
    val onRetry: () -> Unit = {},
    val onSelectTab: (sectionId: String) -> Unit = {},
    /** Shows the newer lists waiting behind the "New videos" pill. */
    val onApplyUpdates: () -> Unit = {},
    /** The native "Add to collection" sheet; null hides the menu row. */
    val onAddToCollection: ((row: DataRow.Video) -> Unit)? = null,
    /** The same sheet for a channel ("Add to folder"); null hides the menu row and the header button. */
    val onAddChannel: ((row: DataRow.Channel) -> Unit)? = null,
    /** The playback queue: "Play next" ([next] true) or "Add to queue"; null hides both menu rows. */
    val onQueue: ((row: DataRow.Video, next: Boolean) -> Unit)? = null,
    /** The native rename and delete dialogs for a collection row; null hides both menu rows. */
    val onManageCollection: ((row: DataRow.Collection, change: CollectionChangeKind) -> Unit)? = null,
    /** Saves a card's note for a list with `noteField`. */
    val onSetNote: (nodeId: String, row: DataRow.Video, text: String) -> Unit = { _, _, _ -> },
    /** Ticks or unticks a saved part of a video; null hides the menu row. */
    val onMarkPart: ((nodeId: String, row: DataRow.Video, done: Boolean) -> Unit)? = null,
    /** Whether a list shows a collection's items. A video's chapter list has part rows too, but nothing saved. */
    val showsCollection: (nodeId: String) -> Boolean = { false },
    /** ChannelHeader's Subscribe / Subscribed button. */
    val onToggleSubscription: (row: DataRow.Channel) -> Unit = {},
    /** A section's title was held: opens the sheet that moves, renames or removes it. Null turns it off. */
    val onArrange: ((sectionId: String) -> Unit)? = null
)

/** What the user picked in a collection row's overflow menu. */
enum class CollectionChangeKind { Rename, Delete }

/** "1 item" or "12 items". A collection can hold parts of videos, so these are not called videos. */
fun DataRow.Collection.itemCountText(): String {
    val channels = if (channelCount == 1) "1 channel" else "$channelCount channels"
    val items = if (itemCount == 1) "1 item" else "$itemCount items"
    return when {
        channelCount == 0 -> items
        itemCount == 0 -> channels
        else -> "$channels, $items"
    }
}

internal val Gutter = 16.dp
private const val ADD_TO_FOLDER = "Add to folder"
private val CarouselCardWidth = 320.dp
private val CarouselTileWidth = 220.dp

internal fun VideoListSpec.cardProps(cornerRadius: androidx.compose.ui.unit.Dp): VideoCardProps = VideoCardProps(
    style = when {
        layout == ListLayout.Grid || cardStyle == CardStyleSpec.Tile -> CardStyle.Grid
        cardStyle == CardStyleSpec.Compact -> CardStyle.Compact
        cardStyle == CardStyleSpec.Large -> CardStyle.Large
        cardStyle == CardStyleSpec.Feed -> CardStyle.Feed
        else -> CardStyle.Standard
    },
    thumbnailRatio = thumbnailRatio.ratio,
    showDuration = showDuration,
    showViews = showViews,
    showUploadDate = showUploadDate,
    showChannelName = showChannelName,
    showChannelAvatar = showChannelAvatar,
    titleMaxLines = titleMaxLines,
    cornerRadius = cornerRadius
)

/**
 * The tick for a saved part, as a menu row. A moment has nothing to finish, a chapter that is not
 * saved has no tick, and a layout with its own `part.markDone` entry does not get a second one.
 */
private fun markPart(
    nodeId: String,
    row: DataRow.Video,
    actions: RenderActions,
    itemActions: List<LabelledActionSpec>
): Pair<String, () -> Unit>? {
    val mark = actions.onMarkPart ?: return null
    if (row.part?.endMs == null || !actions.showsCollection(nodeId)) return null
    if (itemActions.any { it.action.action == "part.markDone" }) return null
    val done = row.watchState == WatchState.Completed
    return (if (done) "Mark as not done" else "Mark as done") to { mark(nodeId, row, !done) }
}

/** `12:34–18:00` for a part, or just the start when it is a moment. */
internal fun partRange(part: com.morphix.core.api.Part): String {
    val start = Formatters.formatDurationMs(part.startMs) ?: "0:00"
    val end = part.endMs?.let { Formatters.formatDurationMs(it) }
    return if (end == null) start else "$start–$end"
}

/** How much of the bar on the thumbnail is filled: all of it for a video watched to the end. */
internal fun DataRow.Video.progress(): Float? {
    if (part == null && watchState == WatchState.Completed) return 1f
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
    itemActions: List<LabelledActionSpec> = emptyList(),
    /** A feed card in one of several columns; see [com.morphix.core.designsystem.component.VideoCardProps.inset]. */
    inset: Boolean = false
) {
    val tokens = LocalThemeTokens.current
    val addToCollection = actions.onAddToCollection
    val queue = actions.onQueue
    val hasMenu = spec.showMenu &&
        (itemActions.isNotEmpty() || addToCollection != null || queue != null || markPart(nodeId, row, actions, itemActions) != null)
    val noteKey = spec.noteField
    if (noteKey != null) {
        androidx.compose.foundation.layout.Column(modifier) {
            RenderedVideoCard(nodeId, row, spec, actions, Modifier, itemActions, inset, hasMenu)
            NoteLine(nodeId, row, note = row.fields[noteKey].orEmpty(), onSave = { text -> actions.onSetNote(nodeId, row, text) })
        }
    } else {
        RenderedVideoCard(nodeId, row, spec, actions, modifier, itemActions, inset, hasMenu)
    }
}

@Composable
private fun RenderedVideoCard(
    nodeId: String,
    row: DataRow.Video,
    spec: VideoListSpec,
    actions: RenderActions,
    modifier: Modifier,
    itemActions: List<LabelledActionSpec>,
    inset: Boolean,
    hasMenu: Boolean
) {
    val tokens = LocalThemeTokens.current
    val addToCollection = actions.onAddToCollection
    val queue = actions.onQueue
    val likes = com.morphix.core.designsystem.component.LocalVideoLikes.current
    val part = row.part
    val played = row.playedMs?.let { "Watched for ${Formatters.formatWatchTime(it)}" }
    VideoCard(
        props = spec.cardProps(tokens.cornerRadius).copy(reason = row.reason ?: played).let { if (inset) it.copy(inset = true) else it },
        video = row.toVideoItem(),
        onClick = { actions.onItemClick(nodeId, row) },
        progress = if (spec.showProgress) row.progress() else null,
        partCaption = part?.videoTitle,
        partBadge = part?.let { partRange(it) },
        partDone = part != null && row.watchState == WatchState.Completed,
        modifier = modifier.testTag("video:$nodeId:${row.id}"),
        menu = if (hasMenu) {
            {
                ItemOverflowMenu(
                    actions = itemActions,
                    onAction = { index -> actions.onItemAction(nodeId, index, row) },
                    onAddToCollection = addToCollection?.let { add -> { add(row) } },
                    extra = listOfNotNull(markPart(nodeId, row, actions, itemActions), likes?.entry(row.id)),
                    leading = queue?.let { enqueue ->
                        listOf("Play next" to { enqueue(row, true) }, "Add to queue" to { enqueue(row, false) })
                    }.orEmpty()
                )
            }
        } else {
            null
        }
    )
}

@Composable
internal fun RenderedCarousel(
    nodeId: String,
    rows: List<DataRow.Video>,
    spec: VideoListSpec,
    actions: RenderActions,
    itemActions: List<LabelledActionSpec> = emptyList()
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Gutter),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("carousel:$nodeId")
    ) {
        items(rows, key = { it.itemIdentity }, contentType = { "carousel-card" }) { row ->
            val width = if (spec.cardStyle == CardStyleSpec.Tile) CarouselTileWidth else CarouselCardWidth
            RenderedVideo(nodeId, row, spec, actions, Modifier.width(width), itemActions)
        }
    }
}

/** A card's overflow menu: the definition's itemActions, then the native Add to collection. */
@Composable
internal fun ItemOverflowMenu(
    actions: List<LabelledActionSpec>,
    onAction: (index: Int) -> Unit,
    onAddToCollection: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    testTag: String = "item-menu",
    /** Native rows after the definition's own, as label to handler. */
    extra: List<Pair<String, () -> Unit>> = emptyList(),
    /** Native rows before the definition's own (the queue), as label to handler. */
    leading: List<Pair<String, () -> Unit>> = emptyList()
) {
    if (actions.isEmpty() && onAddToCollection == null && extra.isEmpty() && leading.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        // A plain glyph beside the title, as on YouTube; the touch target is 32dp.
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable { open = true }
                .testTag(testTag),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "More",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            leading.forEach { (label, handler) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        handler()
                    }
                )
            }
            actions.forEachIndexed { index, action ->
                DropdownMenuItem(
                    text = { Text(action.label) },
                    onClick = {
                        open = false
                        onAction(index)
                    }
                )
            }
            if (onAddToCollection != null) {
                DropdownMenuItem(
                    text = { Text("Add to collection") },
                    onClick = {
                        open = false
                        onAddToCollection()
                    }
                )
            }
            extra.forEach { (label, handler) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        handler()
                    }
                )
            }
        }
    }
}

@Composable
internal fun RenderedChannel(
    nodeId: String,
    row: DataRow.Channel,
    spec: ChannelListSpec,
    actions: RenderActions,
    itemActions: List<LabelledActionSpec>
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp).testTag("channel:$nodeId:${row.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChannelRow(
            props = ChannelRowProps(
                showSubscriberCount = spec.showSubscriberCount && row.playedMs == null,
                caption = row.playedMs?.let { Formatters.formatWatchTime(it) }
            ),
            channel = ChannelSummary(
                id = row.id,
                url = row.url,
                name = row.name,
                avatarUrl = row.avatarUrl,
                subscriberCount = row.subscriberCount
            ),
            onClick = { actions.onItemClick(nodeId, row) },
            modifier = Modifier.weight(1f)
        )
        ItemOverflowMenu(
            actions = itemActions,
            onAction = { index -> actions.onItemAction(nodeId, index, row) },
            testTag = "item-menu:$nodeId:${row.id}",
            extra = listOfNotNull(actions.onAddChannel?.let { add -> ADD_TO_FOLDER to { add(row) } })
        )
    }
}

@Composable
internal fun RenderedPlaylist(
    nodeId: String,
    row: DataRow.Playlist,
    spec: PlaylistListSpec,
    actions: RenderActions,
    itemActions: List<LabelledActionSpec>
) {
    PlaylistRow(
        playlist = PlaylistSummary(row.id, row.url, row.title, row.thumbnailUrl, row.channelName, row.channelUrl, row.videoCount),
        onClick = { actions.onItemClick(nodeId, row) },
        showChannelName = spec.showChannelName,
        modifier = Modifier
            .padding(horizontal = Gutter, vertical = LocalThemeTokens.current.itemSpacing)
            .testTag("playlist:$nodeId:${row.id}"),
        menu = {
            ItemOverflowMenu(
                actions = itemActions,
                onAction = { index -> actions.onItemAction(nodeId, index, row) },
                testTag = "item-menu:$nodeId:${row.id}"
            )
        }
    )
}

@Composable
internal fun RenderedChannelCarousel(
    nodeId: String,
    rows: List<DataRow.Channel>,
    spec: ChannelListSpec,
    actions: RenderActions,
    itemActions: List<LabelledActionSpec>
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Gutter),
        horizontalArrangement = Arrangement.spacedBy(if (itemActions.isEmpty()) 8.dp else 12.dp),
        modifier = Modifier.testTag("channel-carousel:$nodeId")
    ) {
        items(rows, key = { it.id }) { row ->
            if (itemActions.isEmpty()) {
                // The subscriptions strip: an avatar with the name under it.
                Column(
                    modifier = Modifier.width(68.dp)
                        .clickable { actions.onItemClick(nodeId, row) }
                        .padding(vertical = 8.dp)
                        .testTag("channel:$nodeId:${row.id}"),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ChannelAvatar(url = row.avatarUrl, name = row.name, size = 56.dp)
                    Text(
                        text = row.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            } else {
                Box(Modifier.width(CarouselCardWidth)) {
                    RenderedChannel(nodeId, row, spec, actions, itemActions)
                }
            }
        }
    }
}

@Composable
internal fun RenderedCollection(
    nodeId: String,
    row: DataRow.Collection,
    spec: CollectionListSpec,
    actions: RenderActions,
    itemActions: List<LabelledActionSpec>,
    modifier: Modifier = Modifier
) {
    val click = Modifier.clickable { actions.onItemClick(nodeId, row) }
    val manage = actions.onManageCollection?.let { change ->
        listOfNotNull(
            "Rename" to { change(row, CollectionChangeKind.Rename) },
            // The core refuses to delete Liked and Moments, so the menu does not offer it.
            ("Delete" to { change(row, CollectionChangeKind.Delete) }).takeIf { !BuiltInCollections.isBuiltIn(row.id) }
        )
    }.orEmpty()
    if (spec.layout == CollectionListLayout.Grid) {
        Column(
            modifier = modifier.padding(4.dp).fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                .then(click).padding(12.dp)
                .testTag("collection:$nodeId:${row.id}")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                ItemOverflowMenu(
                    actions = itemActions,
                    onAction = { index -> actions.onItemAction(nodeId, index, row) },
                    testTag = "item-menu:$nodeId:${row.id}",
                    extra = manage
                )
            }
            if (spec.showCount) {
                Text(
                    text = row.itemCountText(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (spec.showProgress && row.hasProgress) {
                LinearProgressIndicator(
                    progress = { row.progress.toFloat() },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth().then(click).padding(horizontal = Gutter, vertical = 6.dp)
                .testTag("collection:$nodeId:${row.id}"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val detail = buildList {
                    if (spec.showCount) add(row.itemCountText())
                    if (spec.showProgress && row.hasProgress) add("${row.completedCount} watched")
                }.joinToString(" · ")
                if (detail.isNotEmpty()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            ItemOverflowMenu(
                actions = itemActions,
                onAction = { index -> actions.onItemAction(nodeId, index, row) },
                testTag = "item-menu:$nodeId:${row.id}",
                extra = manage
            )
        }
    }
}

@Composable
internal fun RenderedProgress(nodeId: String, watched: Int, total: Int, spec: CollectionProgressSpec) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).testTag("progress:$nodeId")
    ) {
        Text(
            text = if (spec.label.isBlank()) "$watched of $total watched" else "${spec.label}: $watched of $total",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        val fraction = if (total <= 0) 0f else watched.toFloat() / total
        when (spec.style) {
            ProgressStyle.Ring -> Row(
                modifier = Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(progress = { fraction }, modifier = Modifier.size(48.dp))
                Text(
                    text = "$watched / $total",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 12.dp)
                )
            }

            ProgressStyle.Bar -> LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
        }
    }
}

@Composable
internal fun RenderedStat(nodeId: String, value: String, spec: StatSpec) {
    val number = @Composable { modifier: Modifier ->
        Text(value, modifier, MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineSmall)
    }
    val label = @Composable { modifier: Modifier ->
        Text(spec.label, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).testTag("stat:$nodeId"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(statIcon(spec.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        if (spec.measure == StatMeasure.Count) {
            number(Modifier.padding(start = 12.dp))
            label(Modifier.padding(start = 8.dp))
        } else {
            // "5 h 40 min" leaves no room for a label beside it when two stats share a row.
            Column(Modifier.padding(start = 12.dp)) {
                number(Modifier)
                label(Modifier)
            }
        }
    }
}

private fun statIcon(name: String) = when (name) {
    "play" -> Icons.Filled.PlayArrow
    "channel" -> Icons.Filled.Person
    "collection" -> Icons.AutoMirrored.Filled.List
    "list" -> Icons.AutoMirrored.Filled.List
    else -> Icons.Filled.Star
}

@Composable
internal fun RenderedButton(nodeId: String, spec: ButtonSpec, actions: RenderActions) {
    val onClick = { actions.onButtonAction(nodeId) }
    val modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).testTag("button:$nodeId")
    when (spec.style) {
        ButtonStyle.Filled -> Button(onClick = onClick, modifier = modifier) { Text(spec.label) }
        ButtonStyle.Outlined -> OutlinedButton(onClick = onClick, modifier = modifier) { Text(spec.label) }
        ButtonStyle.Text -> TextButton(onClick = onClick, modifier = modifier) { Text(spec.label) }
    }
}

@Composable
internal fun RenderedHint(nodeId: String, title: String, message: String, actionLabel: String?, actions: RenderActions) {
    EmptyState(
        title = title.ifBlank { "Nothing here yet" },
        message = message,
        actionLabel = actionLabel,
        onAction = actionLabel?.let { { actions.onEmptyAction(nodeId) } },
        modifier = Modifier.testTag("hint:$nodeId")
    )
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
                color = if (spec.style ==
                    TextStyleSpec.Caption
                ) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                textAlign = when (spec.align) {
                    TextAlignSpec.Start -> TextAlign.Start
                    TextAlignSpec.Center -> TextAlign.Center
                    TextAlignSpec.End -> TextAlign.End
                },
                modifier = modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp).testTag("text:${node.id}")
            )
        }

        ComponentNames.SPACER -> Spacer(
            modifier.height(
                when (SpacerSpec.of(node).size) {
                    SpacerSize.S -> 8.dp
                    SpacerSize.M -> 16.dp
                    SpacerSize.L -> 32.dp
                }
            ).testTag("spacer:${node.id}")
        )

        ComponentNames.SEARCH_BAR -> SearchBarField(node, SearchBarSpec.of(node), actions, modifier)

        ComponentNames.FILTER_CHIPS -> FilterChipsField(node, FilterChipsSpec.of(node), actions, modifier)

        else -> Unit // Unknown components render nothing; the validator keeps them out.
    }
}

/** Holding a section's title opens its arrange sheet; a tap does nothing, so it is not announced as a button. */
@Composable
private fun Modifier.arrangeOnHold(sectionId: String, actions: RenderActions): Modifier {
    val open = actions.onArrange ?: return this
    val current by rememberUpdatedState(open)
    val haptics = LocalHapticFeedback.current
    return pointerInput(sectionId) {
        detectTapGestures(
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                current(sectionId)
            }
        )
    }.semantics {
        onLongClick(label = "Arrange") {
            current(sectionId)
            true
        }
    }
}

@Composable
internal fun RenderedGridItem(item: GridItem, actions: RenderActions) {
    val spacing = LocalThemeTokens.current.itemSpacing
    when (item) {
        is GridItem.Header -> SectionHeader(
            title = item.title,
            modifier = Modifier.padding(top = 8.dp).testTag("section:${item.nodeId}").arrangeOnHold(item.nodeId, actions)
        )

        is GridItem.DateHeader -> Text(
            text = item.label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                .testTag("date:${item.label}")
        )

        is GridItem.GroupHeader -> Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)
                .testTag("group:${item.label}")
        ) {
            Text(text = item.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            item.note?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                text = "${item.done} of ${item.total} done",
                style = MaterialTheme.typography.labelMedium,
                color = if (item.done == item.total) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        is GridItem.Video -> {
            // The feed card runs edge to edge and carries its own insets and bottom gap; in a
            // multi-column feed (landscape) it becomes a rounded card in a padded cell.
            val feedColumn = item.spec.cardStyle == CardStyleSpec.Feed && item.spec.layout == ListLayout.List && item.span < GRID_TRACKS
            val padding = when {
                item.spec.layout == ListLayout.Grid -> Modifier.padding(horizontal = 6.dp, vertical = spacing)
                feedColumn -> Modifier.padding(horizontal = 8.dp).padding(bottom = spacing)
                item.spec.cardStyle == CardStyleSpec.Feed -> Modifier.padding(bottom = spacing - 4.dp)
                else -> Modifier.padding(horizontal = Gutter, vertical = spacing)
            }
            RenderedVideo(item.nodeId, item.row, item.spec, actions, padding, item.actions, inset = feedColumn)
        }

        is GridItem.Carousel -> RenderedCarousel(item.nodeId, item.rows, item.spec, actions, item.actions)

        is GridItem.Channel -> RenderedChannel(item.nodeId, item.row, item.spec, actions, item.actions)

        is GridItem.ChannelCarousel -> RenderedChannelCarousel(item.nodeId, item.rows, item.spec, actions, item.actions)

        is GridItem.Playlist -> RenderedPlaylist(item.nodeId, item.row, item.spec, actions, item.actions)

        is GridItem.CollectionCard -> RenderedCollection(item.nodeId, item.row, item.spec, actions, item.actions)

        is GridItem.Progress -> RenderedProgress(item.nodeId, item.watched, item.total, item.spec)

        is GridItem.StatItem -> RenderedStat(item.nodeId, item.value, item.spec)

        is GridItem.DayBarsItem -> RenderedDayBars(item.nodeId, item.bars, item.spec)

        is GridItem.ButtonItem -> RenderedButton(item.nodeId, item.spec, actions)

        is GridItem.Hint -> RenderedHint(item.nodeId, item.title, item.message, item.actionLabel, actions)

        is GridItem.Inline -> RenderedInline(item.node, actions)

        is GridItem.Leaf -> RenderedLeaf(item.node, actions)

        is GridItem.ChannelHeaderItem -> RenderedChannelHeader(item.nodeId, item.row, item.spec, actions)

        is GridItem.Empty -> EmptyState(
            title = "Nothing here",
            message = item.message,
            actionLabel = item.actionLabel,
            onAction = item.actionLabel?.let { { actions.onEmptyAction(item.nodeId) } },
            modifier = Modifier.testTag("empty:${item.nodeId}")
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
            // Filter menus are as wide as their words; in equal thirds "This month" would be cut short.
            ContainerKind.Row -> if (node.children.all { it.isFilterMenu() }) {
                Row(
                    modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Gutter).testTag("row:${node.id}"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    node.children.forEach { child -> if (child is Node.Component) FilterMenu(child, FilterChipsSpec.of(child), actions) }
                }
            } else {
                Row(modifier.fillMaxWidth().testTag("row:${node.id}")) {
                    node.children.forEach { child ->
                        Column(Modifier.weight(1f)) { RenderedInline(child, actions) }
                    }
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
                SectionHeader(
                    title = node.title.orEmpty(),
                    modifier = Modifier.testTag("section:${node.id}").arrangeOnHold(node.id, actions)
                )
                node.children.forEach { RenderedInline(it, actions) }
            }

            ContainerKind.Tabs -> Unit
        }

        is Node.Component -> when (node.component) {
            ComponentNames.VIDEO_LIST -> InlineVideoList(node, sources[node.id] ?: SourceState(), actions, modifier)

            ComponentNames.CHANNEL_LIST -> {
                val spec = ChannelListSpec.of(node)
                val state = sources[node.id] ?: SourceState()
                val rows = state.rows.filterIsInstance<DataRow.Channel>().take(spec.maxItems)
                Column(modifier.fillMaxWidth()) {
                    rows.forEach { RenderedChannel(node.id, it, spec, actions, node.itemActionSpecs()) }
                }
            }

            ComponentNames.PLAYLIST_LIST -> {
                val spec = PlaylistListSpec.of(node)
                val rows = sources[node.id]?.rows.orEmpty().filterIsInstance<DataRow.Playlist>().take(spec.maxItems)
                Column(modifier.fillMaxWidth()) {
                    rows.forEach { RenderedPlaylist(node.id, it, spec, actions, node.itemActionSpecs()) }
                }
            }

            ComponentNames.COLLECTION_LIST -> {
                val spec = CollectionListSpec.of(node)
                val state = sources[node.id] ?: SourceState()
                val rows = state.rows.filterIsInstance<DataRow.Collection>().take(spec.maxItems)
                Column(modifier.fillMaxWidth()) {
                    rows.forEach { RenderedCollection(node.id, it, spec, actions, node.itemActionSpecs()) }
                }
            }

            ComponentNames.COLLECTION_PROGRESS -> {
                val rows = (sources[node.id] ?: SourceState()).rows.filterIsInstance<DataRow.Video>()
                val counted = rows.filter { it.countsInProgress() }
                // Moments only: there is nothing to finish, so "0 of 0" is not shown.
                if (rows.isEmpty() || counted.isNotEmpty()) {
                    RenderedProgress(
                        node.id,
                        counted.count { it.watchState == WatchState.Completed },
                        counted.size,
                        CollectionProgressSpec.of(node),
                    )
                }
            }

            ComponentNames.STAT ->
                StatSpec.of(node).let { RenderedStat(node.id, WatchTimeText.stat(sources[node.id]?.rows.orEmpty(), it.measure), it) }

            ComponentNames.DAY_BARS ->
                RenderedDayBars(node.id, DayBars.of(sources[node.id]?.rows.orEmpty()), DayBarsSpec.of(node))

            ComponentNames.BUTTON ->
                RenderedButton(node.id, ButtonSpec.of(node), actions)

            ComponentNames.EMPTY_HINT -> {
                val state = sources[node.id] ?: SourceState()
                val show = node.data == null || (state.hasLoaded && state.rows.isEmpty())
                if (show) {
                    val spec = EmptyHintSpec.of(node)
                    RenderedHint(node.id, spec.title, spec.message, spec.action?.label, actions)
                }
            }

            else -> RenderedLeaf(node, actions, modifier)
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
    val itemActions = node.itemActionSpecs()
    when (spec.layout) {
        ListLayout.Carousel -> RenderedCarousel(node.id, rows, spec, actions, itemActions)

        ListLayout.List -> Column(modifier.fillMaxWidth()) {
            rows.forEach { RenderedVideo(node.id, it, spec, actions, Modifier.padding(horizontal = 8.dp, vertical = spacing), itemActions) }
        }

        ListLayout.Grid -> Column(modifier.fillMaxWidth()) {
            val columns = spec.columns.coerceIn(1, 4)
            rows.chunked(columns).forEach { chunk ->
                Row(Modifier.fillMaxWidth()) {
                    chunk.forEach { row ->
                        Column(Modifier.weight(1f)) {
                            RenderedVideo(node.id, row, spec, actions, Modifier.padding(4.dp), itemActions)
                        }
                    }
                    repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** A collection item's note under its card (`noteField`): tap to add or edit it. */
@Composable
private fun NoteLine(nodeId: String, row: DataRow.Video, note: String, onSave: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Text(
        text = note.ifBlank { "Add a note" },
        style = MaterialTheme.typography.bodySmall,
        color = if (note.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { editing = true }
            .padding(horizontal = Gutter, vertical = 6.dp)
            .testTag("note:$nodeId:${row.id}")
    )
    if (editing) {
        var text by remember { mutableStateOf(note) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Note") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= MAX_NOTE) text = it },
                    placeholder = { Text("What to remember about this video") },
                    modifier = Modifier.testTag("note-input")
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    onSave(text)
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { editing = false }) { Text("Cancel") } }
        )
    }
}

private const val MAX_NOTE = 500
