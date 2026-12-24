package com.morphix

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morphix.runtime.definition.ChangedPlaces
import com.morphix.runtime.definition.ChangedScreen

/**
 * Stays on screen while a proposed change is only being tried out: what it is, where else to look,
 * and the way out. In inverse colours, so it reads as the app talking about itself, whatever theme
 * the change brings.
 */
@Composable
internal fun PreviewBar(
    summary: String,
    hint: String?,
    screens: List<ChangedScreen>,
    onOpen: (String) -> Unit,
    /** Opens the video that is playing; null when there is none or it is already open. */
    onOpenVideo: (() -> Unit)?,
    onBack: () -> Unit,
    onKeep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.inverseSurface, contentColor = colors.inverseOnSurface, modifier = Modifier.testTag("preview-bar")) {
        Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)) {
            Text(
                "Preview, not saved yet",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(summary, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val textColors = ButtonDefaults.textButtonColors(contentColor = colors.inversePrimary)
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    screens.forEach { screen ->
                        TextButton(
                            onClick = { onOpen(screen.id) },
                            colors = textColors,
                            modifier = Modifier.testTag("preview-open:${screen.id}"),
                        ) { Text("See ${screen.title}", maxLines = 1) }
                    }
                    onOpenVideo?.let {
                        TextButton(onClick = it, colors = textColors, modifier = Modifier.testTag("preview-open-video")) {
                            Text("See video page", maxLines = 1)
                        }
                    }
                }
                TextButton(onClick = onBack, colors = textColors, modifier = Modifier.testTag("preview-back")) { Text("Go back") }
                Button(
                    onClick = onKeep,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.inversePrimary, contentColor = colors.inverseSurface),
                    modifier = Modifier.testTag("preview-keep"),
                ) { Text("Keep") }
            }
        }
    }
}

/** The screen a preview opens on; null to stay, when [here] already shows the change or nothing can open. */
internal fun ChangedPlaces.firstToOpen(here: String?): ChangedScreen? {
    val openable = screens.filter { it.opensAlone }
    openable.firstOrNull { it.added }?.let { return it }
    if (screens.any { it.id == here }) return null
    return openable.firstOrNull()
}

/** What the user cannot see from where they are, in a sentence or two; null when there is nothing to add. */
internal fun ChangedPlaces.hint(here: String?, onVideoPage: Boolean, changesData: Boolean): String? = buildList {
    val elsewhere = screens.filter { !it.opensAlone && it.id != here }
    if (elsewhere.isNotEmpty()) add("Also changes ${elsewhere.joinToString { it.title }}: open one to see it.")
    if (videoPage && !onVideoPage) add("Open a video to see its page.")
    if (background) {
        add(
            if (nothingVisible) {
                "Nothing to see yet: it starts working once you keep it."
            } else {
                "Some of it starts working only once you keep it."
            },
        )
    }
    if (changesData) add("Collections are changed only once you keep it.")
}.joinToString(" ").ifEmpty { null }
