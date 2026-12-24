package com.morphix.layouts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date

/** The user's named layouts: save this one, look at another in the app, or tidy the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LayoutsSheet(onClose: () -> Unit, onPreview: () -> Unit, viewModel: LayoutsViewModel) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val problem by viewModel.problem.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = {
            viewModel.clearProblem()
            onClose()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LayoutsContent(
            rows = rows,
            problem = problem,
            exists = viewModel::exists,
            onSave = viewModel::save,
            onPreview = { if (viewModel.preview(it)) onPreview() },
            onRename = viewModel::rename,
            onDelete = viewModel::delete,
        )
    }
}

@Composable
internal fun LayoutsContent(
    rows: List<LayoutRow>,
    problem: String?,
    exists: (name: String) -> Boolean,
    onSave: (name: String) -> Unit,
    onPreview: (id: String) -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onDelete: (id: String) -> Unit,
) {
    var saving by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag("layouts-sheet")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Layouts", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = { saving = true }, modifier = Modifier.testTag("layout-save")) { Text("Save this one") }
        }
        Text(
            "A layout is the whole look: tabs, sections, theme, video page and automations. Your videos, history and " +
                "collections stay the same in all of them.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(rows, key = { it.id }) { row ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("layout:${row.id}")) {
                    Column(Modifier.weight(1f)) {
                        Text(row.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(
                            when {
                                !row.readable -> "Cannot be opened by this version"
                                row.inUse -> "In use"
                                else -> "Saved ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(row.savedAt))}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (row.readable && !row.inUse) {
                        OutlinedButton(onClick = { onPreview(row.id) }) { Text("Preview") }
                    }
                    RowMenu(
                        name = row.name,
                        // Nothing to bring up to date when it is the same already.
                        onUpdate = { onSave(row.name) }.takeIf { !row.inUse },
                        onRename = { renaming = row.id },
                        onDelete = { deleting = row.id },
                    )
                }
            }
        }
    }

    if (saving) {
        NameDialog(
            title = "Save this layout",
            initial = "",
            confirm = { saveChoice(it, exists).first },
            note = { saveChoice(it, exists).second },
            onConfirm = onSave,
            onDismiss = { saving = false },
        )
    }
    rows.firstOrNull { it.id == renaming }?.let { row ->
        NameDialog(
            title = "Rename layout",
            initial = row.name,
            confirm = { "Rename" },
            note = { null },
            onConfirm = { onRename(row.id, it) },
            onDismiss = { renaming = null },
        )
    }
    rows.firstOrNull { it.id == deleting }?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${row.name}?") },
            text = { Text("The saved layout is gone for good. What you see now does not change.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(row.id)
                        deleting = null
                    },
                    modifier = Modifier.testTag("layout-delete-confirm"),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The button and the note of the save dialog for the typed [name]. */
internal fun saveChoice(name: String, exists: (String) -> Boolean): Pair<String, String?> =
    if (exists(name)) "Replace" to "Replaces the layout saved as ${name.trim()}." else "Save" to null

@Composable
private fun RowMenu(name: String, onUpdate: (() -> Unit)?, onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Options for $name") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOfNotNull(
                onUpdate?.let { "Replace with what I have now" to it },
                "Rename" to onRename,
                "Delete" to onDelete,
            ).forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        action()
                    },
                )
            }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirm: (String) -> String,
    note: (String) -> String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(SavedLayoutStore.MAX_NAME) },
                label = { Text("Name") },
                supportingText = note(name)?.let { { Text(it) } },
                singleLine = true,
                modifier = Modifier.testTag("layout-name"),
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onConfirm(name)
                    onDismiss()
                },
                modifier = Modifier.testTag("layout-name-confirm"),
            ) { Text(confirm(name)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
