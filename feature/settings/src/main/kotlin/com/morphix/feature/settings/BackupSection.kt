package com.morphix.feature.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import java.text.DateFormat
import java.util.Date

private fun formatTime(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))

/**
 * Backup: an automatic copy in Downloads/Morphix (kept when the app's data is cleared), a copy
 * anywhere, and restore from a file.
 */
@Composable
internal fun BackupSection(
    state: BackupUi,
    busy: Boolean,
    onBackUpNow: () -> Unit,
    onSaveCopy: () -> Unit,
    onRestore: () -> Unit
) {
    SettingsSection("Backup")
    ListItem(
        headlineContent = { Text("Automatic backup") },
        supportingContent = {
            Text(
                when {
                    !state.loaded -> "Downloads/Morphix"
                    state.savedAt == null -> "Not backed up yet. Morphix saves a copy to Downloads/Morphix when you leave the app."
                    else -> "Last saved ${formatTime(state.savedAt)} to Downloads/Morphix. It stays there if the app's data is cleared."
                }
            )
        },
        trailingContent = { TextButton(onClick = onBackUpNow, enabled = !busy) { Text("Back up now") } }
    )
    ListItem(
        headlineContent = { Text("Save a copy") },
        supportingContent = { Text("Subscriptions, history, collections, layout and settings. Your AI model key is never included.") },
        trailingContent = { TextButton(onClick = onSaveCopy, enabled = !busy) { Text("Save") } }
    )
    ListItem(
        headlineContent = { Text("Restore from a backup") },
        supportingContent = { Text("Replaces what is on this phone, then restarts Morphix") },
        trailingContent = { TextButton(onClick = onRestore, enabled = !busy) { Text("Restore") } }
    )
}

@Composable
internal fun RestoreConfirmDialog(createdAt: Long, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore this backup?") },
        text = {
            Text(
                "Everything on this phone (subscriptions, history, collections, layout and settings) is " +
                    "replaced by the backup from ${formatTime(createdAt)}. Morphix restarts to finish."
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Restore") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
