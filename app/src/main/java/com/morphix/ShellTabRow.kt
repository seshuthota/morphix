package com.morphix

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.LocalThemeTokens
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Limits
import com.morphix.runtime.definition.NavLabels
import com.morphix.runtime.definition.NavTab
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.OwnFeed
import com.morphix.runtime.definition.TabIcon

/** One entry of the row at the top: a tab, or with [section] one of the start screen's inner tabs. */
internal data class TopPlace(val tab: NavTab, val section: String?, val label: String, val icon: TabIcon?) {
    val key: String = if (icon != null) tab.id else "${tab.id}/$section"
}

/**
 * The row at the top. The start screen's inner tabs are in it, so that screen needs no second row
 * below it: [start] itself opens the first of them, the others follow the last tab.
 */
internal fun topPlaces(experience: Experience, start: NavTab, startScreen: String): List<TopPlace> {
    val root = experience.screen(startScreen)?.root as? Node.Container
    val sections = root?.takeIf { it.kind == ContainerKind.Tabs }?.children.orEmpty()
    return experience.navigation.tabs.map { tab ->
        TopPlace(tab, if (tab.id == start.id) sections.firstOrNull()?.id else null, tab.label, tab.icon)
    } + sections.drop(1).map { section ->
        TopPlace(start, section.id, (section as? Node.Container)?.title ?: section.id, icon = null)
    }
}

/**
 * The tabs, as a row of names that scrolls sideways, with an accent line under the open one. "+" at
 * its start asks for a new feed. [scroll] is shared by the screens that show the row, so it stays
 * where it is when another tab opens; the open tab is always brought into view.
 */
@Composable
internal fun ShellTabRow(
    places: List<TopPlace>,
    selectedKey: String?,
    labels: NavLabels,
    onSelect: (TopPlace) -> Unit,
    /** Null while a change is being previewed. */
    onAdd: (() -> Unit)?,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    val bounds = remember { mutableStateMapOf<String, IntRange>() }
    val open = bounds[selectedKey]
    LaunchedEffect(selectedKey, open, scroll.viewportSize, scroll.maxValue) {
        if (open == null || scroll.viewportSize == 0) return@LaunchedEffect
        val centred = (open.first + open.last - scroll.viewportSize) / 2
        scroll.animateScrollTo(centred.coerceIn(0, scroll.maxValue))
    }
    Row(
        modifier = modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(scroll).padding(horizontal = 4.dp).testTag("top-tabs"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onAdd != null) {
            Box(
                Modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onAdd).padding(horizontal = 12.dp).testTag("add-feed"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Add,
                    contentDescription = "New feed",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        places.forEach { place ->
            val selected = place.key == selectedKey
            val tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            val showIcon = place.icon != null && labels != NavLabels.Always
            val showName = !showIcon || (labels == NavLabels.Selected && selected)
            Box(
                Modifier.fillMaxHeight()
                    .onPlaced { at ->
                        val start = at.positionInParent().x.toInt()
                        bounds[place.key] = start..start + at.size.width
                    }
                    .clickable(role = Role.Tab, onClick = { onSelect(place) })
                    .semantics { this.selected = selected }
                    .testTag("nav-tab:${place.key}")
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (showIcon) {
                        Icon(
                            imageVector = if (selected) place.icon.vector() else place.icon.outlined(),
                            contentDescription = place.label.takeIf { !showName },
                            tint = tint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    if (showName) {
                        Text(place.label, style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1)
                    }
                }
                if (selected) {
                    Box(
                        Modifier.matchParentSize().padding(top = 41.dp)
                            .background(LocalThemeTokens.current.accent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                    )
                }
            }
        }
    }
}

/** At the top of a feed the user had made: say what it should find, name it, or take it away. */
@Composable
internal fun OwnFeedActions(feed: OwnFeed, onChange: () -> Unit, onRename: (String) -> Unit, onRemove: (() -> Unit)?) {
    var renaming by rememberSaveable(feed.source) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
    ) {
        TextButton(onClick = onChange, modifier = Modifier.testTag("feed-change")) { Text("Change feed") }
        TextButton(onClick = { renaming = true }, modifier = Modifier.testTag("feed-rename")) { Text("Rename") }
        if (onRemove != null) TextButton(onClick = onRemove, modifier = Modifier.testTag("feed-remove")) { Text("Remove") }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(feed.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename feed") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(Limits.MAX_TAB_LABEL) },
                    singleLine = true,
                    modifier = Modifier.testTag("feed-name"),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        renaming = false
                        onRename(name)
                    },
                ) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

private fun TabIcon.outlined(): ImageVector = when (this) {
    TabIcon.Home -> Icons.Outlined.Home
    TabIcon.Search -> Icons.Outlined.Search
    TabIcon.Library -> Icons.Outlined.VideoLibrary
    TabIcon.List -> Icons.AutoMirrored.Outlined.List
    TabIcon.Star -> Icons.Outlined.StarBorder
    TabIcon.Favorite -> Icons.Outlined.FavoriteBorder
    TabIcon.Person -> Icons.Outlined.Person
    TabIcon.Settings -> Icons.Outlined.Settings
    TabIcon.Trending -> Icons.Outlined.Whatshot
    TabIcon.Subscriptions -> Icons.Outlined.Subscriptions
    TabIcon.History -> Icons.Outlined.History
    TabIcon.Explore -> Icons.Outlined.Explore
    TabIcon.Bookmark -> Icons.Outlined.BookmarkBorder
    TabIcon.School -> Icons.Outlined.School
    TabIcon.Music -> Icons.Outlined.MusicNote
    TabIcon.Game -> Icons.Outlined.SportsEsports
    TabIcon.Playlist -> Icons.AutoMirrored.Outlined.PlaylistPlay
    TabIcon.Clock -> Icons.Outlined.Schedule
}
