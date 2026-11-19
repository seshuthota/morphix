package com.morphix

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.runtime.definition.NavLabels
import com.morphix.runtime.definition.NavTab
import com.morphix.runtime.definition.TabIcon

/**
 * The bottom bar, in the plain video-app style: no pill behind the selected tab, which shows a
 * filled icon in the text colour while the others are outlined. Kept low, like YouTube's; without
 * labels it is lower still.
 */
@Composable
fun ShellBottomBar(
    tabs: List<NavTab>,
    selectedId: String,
    labels: NavLabels,
    onSelect: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().height(if (labels == NavLabels.Never) 44.dp else 52.dp)) {
                tabs.forEach { item ->
                    val selected = item.id == selectedId
                    val showLabel = labels == NavLabels.Always || (labels == NavLabels.Selected && selected)
                    val tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = false, radius = 36.dp),
                                role = Role.Tab,
                                onClick = { onSelect(item) },
                            )
                            .semantics { this.selected = selected }
                            .testTag("nav-tab:${item.id}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (selected) item.icon.vector() else item.icon.outlined(),
                            contentDescription = item.label,
                            tint = tint,
                            modifier = Modifier.size(24.dp),
                        )
                        if (showLabel) {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = tint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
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
