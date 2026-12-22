package com.morphix.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** What the user liked, and how to like a video or take it back. The shell provides it to every screen. */
@Immutable
class VideoLikes(val ids: Set<String>, val set: (videoId: String, liked: Boolean) -> Unit) {
    /** The menu row for one video. */
    fun entry(videoId: String): Pair<String, () -> Unit> {
        val liked = videoId in ids
        return (if (liked) "Remove like" else "Like") to { set(videoId, !liked) }
    }
}

/** Null where there is nothing to like with, such as previews; the buttons are then left out. */
val LocalVideoLikes = compositionLocalOf<VideoLikes?> { null }

/**
 * The ⋮ menu beside a video card's title on native screens (video page, search, channel), as label
 * to handler. Renders nothing when [entries] is empty.
 */
@Composable
fun VideoItemMenu(entries: List<Pair<String, () -> Unit>>, testTag: String = "queue-menu") {
    if (entries.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(32.dp).testTag(testTag)) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "More",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entries.forEach { (label, handler) ->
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

/** The usual entries for a video: the queue first, then "Add to collection" and "Like". Null hides a row. */
fun videoMenuEntries(
    videoId: String,
    onQueue: ((videoId: String, next: Boolean) -> Unit)?,
    onAddToCollection: ((videoId: String) -> Unit)?,
    likes: VideoLikes? = null,
): List<Pair<String, () -> Unit>> = buildList {
    onQueue?.let { enqueue ->
        add("Play next" to { enqueue(videoId, true) })
        add("Add to queue" to { enqueue(videoId, false) })
    }
    onAddToCollection?.let { save -> add("Add to collection" to { save(videoId) }) }
    likes?.let { add(it.entry(videoId)) }
}
