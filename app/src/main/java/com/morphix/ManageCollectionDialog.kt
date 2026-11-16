package com.morphix

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Row
import com.morphix.runtime.ui.CollectionChangeKind
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class ManageCollectionViewModel @Inject constructor(
    private val core: MorphixCore,
) : ViewModel() {
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun rename(collectionId: String, name: String, onDone: () -> Unit) =
        run(Action.CollectionRename(collectionId, name.trim()), "Could not rename", onDone)

    fun delete(collectionId: String, onDone: () -> Unit) =
        run(Action.CollectionDelete(collectionId), "Could not delete", onDone)

    fun clearError() {
        _error.value = null
    }

    private fun run(action: Action, failure: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val result = core.perform(action)) {
                is ActionResult.Ok -> onDone()
                is ActionResult.Rejected -> _error.value = "$failure: ${result.message}"
            }
        }
    }
}

/**
 * Native rename and delete for a collection, opened from a collection row's overflow menu. Like
 * "Add to collection", it never depends on the definition, so a collection can always be managed.
 */
@Composable
fun ManageCollectionDialog(
    collection: Row.Collection,
    change: CollectionChangeKind,
    onDismiss: () -> Unit,
    viewModel: ManageCollectionViewModel = hiltViewModel(),
) {
    val error by viewModel.error.collectAsStateWithLifecycle()
    LaunchedEffect(collection.id, change) { viewModel.clearError() }
    when (change) {
        CollectionChangeKind.Rename -> {
            // The whole name starts selected, so typing replaces it and one tap edits it instead.
            var field by remember(collection.id) {
                mutableStateOf(TextFieldValue(collection.name, TextRange(0, collection.name.length)))
            }
            val focus = remember { FocusRequester() }
            LaunchedEffect(collection.id) { focus.requestFocus() }
            val clean = field.text.trim()
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Rename collection") },
                text = {
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it },
                        label = { Text("Name") },
                        singleLine = true,
                        isError = error != null,
                        supportingText = error?.let { message -> { Text(message) } },
                        modifier = Modifier.focusRequester(focus).testTag("collection-rename-name"),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = { viewModel.rename(collection.id, clean, onDismiss) },
                        enabled = clean.isNotEmpty() && clean != collection.name,
                        modifier = Modifier.testTag("collection-rename-confirm"),
                    ) { Text("Rename") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            )
        }

        CollectionChangeKind.Delete -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete \"${collection.name}\"?") },
            text = {
                val videos = if (collection.itemCount == 1) "1 video" else "${collection.itemCount} videos"
                Text(
                    error ?: "This removes the collection and its list of $videos. It cannot be undone. " +
                        "The videos and your watch history stay.",
                    color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.delete(collection.id, onDismiss) },
                    modifier = Modifier.testTag("collection-delete-confirm"),
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}
