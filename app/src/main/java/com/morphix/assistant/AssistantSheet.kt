package com.morphix.assistant

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val EXAMPLES = listOf(
    "Hide Shorts",
    "Make the feed compact",
    "Dark teal theme",
    "Start videos at 1.5x",
    "Hide comments",
)

/**
 * The assistant, reachable from the shell menu on every screen. The user types a request; the
 * agent answers in words or with a change card. A change is applied only by tapping Apply.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantSheet(onDismiss: () -> Unit, viewModel: AssistantViewModel = hiltViewModel(),) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf("") }
    var modelDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.entries.size, state.busy) {
        val last = state.entries.size + (if (state.busy) 1 else 0) - 1
        if (last >= 0) listState.animateScrollToItem(last)
    }

    fun send(text: String) {
        viewModel.send(text)
        input = ""
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .testTag("assistant-sheet"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Assistant", style = MaterialTheme.typography.titleLarge)
                    Text(
                        state.modelNote,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.testTag("assistant-model-note"),
                    )
                }
                TextButton(onClick = { modelDialog = true }, modifier = Modifier.testTag("assistant-model")) { Text("Model") }
                if (state.entries.isNotEmpty()) {
                    TextButton(onClick = viewModel::clear, enabled = !state.busy) { Text("Clear") }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(min = 120.dp)
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.entries.isEmpty()) {
                    item {
                        Text(
                            "Tell me how you want the app to look or behave. I'll show you the change before anything happens.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.entries, key = { it.id }) { entry ->
                    when (entry) {
                        is AssistantEntry.User -> Bubble(entry.text, mine = true)

                        is AssistantEntry.Reply -> Bubble(entry.text, mine = false, isError = entry.isError)

                        is AssistantEntry.Change -> ChangeCard(
                            entry,
                            onApply = { viewModel.apply(entry.id) },
                            onDiscard = { viewModel.discard(entry.id) },
                        )
                    }
                }
                if (state.busy) {
                    item { CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 2.dp) }
                }
            }

            if (state.entries.isEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EXAMPLES.forEach { example ->
                        SuggestionChip(onClick = { send(example) }, label = { Text(example) })
                    }
                }
            }

            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(MAX_INPUT) },
                    modifier = Modifier.weight(1f).testTag("assistant-input"),
                    placeholder = { Text("What should change?") },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send(input) }),
                )
                IconButton(
                    onClick = { send(input) },
                    enabled = input.isNotBlank() && !state.busy,
                    modifier = Modifier.testTag("assistant-send"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }

    if (modelDialog) {
        ModelDialog(
            settings = state.model,
            onSave = { baseUrl, model, apiKey ->
                viewModel.saveModel(baseUrl, model, apiKey)
                modelDialog = false
            },
            onUseScripted = {
                viewModel.useScriptedModel()
                modelDialog = false
            },
            onDismiss = { modelDialog = false },
        )
    }
}

/**
 * Where the assistant's requests go. The key field never shows a stored key; leaving it empty
 * keeps the one already saved.
 */
@Composable
private fun ModelDialog(
    settings: ModelSettings,
    onSave: (baseUrl: String, model: String, apiKey: String?) -> Unit,
    onUseScripted: () -> Unit,
    onDismiss: () -> Unit,
) {
    var baseUrl by rememberSaveable { mutableStateOf(settings.baseUrl) }
    var model by rememberSaveable { mutableStateOf(settings.model) }
    var apiKey by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assistant model") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL (OpenAI-compatible)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("model-url"),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("model-name"),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (settings.hasKey) "API key (saved; leave empty to keep)" else "API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("model-key"),
                )
                Text(
                    "With a model set, each request sends this endpoint your message, the app's current " +
                        "layout definition, and what the assistant looks up: collection names and counts, " +
                        "and up to five titles when it previews a list. The key is stored encrypted on this " +
                        "device and is not included in backups.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = baseUrl.isNotBlank() && model.isNotBlank(),
                onClick = { onSave(baseUrl, model, apiKey.ifBlank { null }) },
                modifier = Modifier.testTag("model-save"),
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (settings.isConfigured) {
                    TextButton(onClick = onUseScripted, modifier = Modifier.testTag("model-scripted")) { Text("Use demo") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun Bubble(text: String, mine: Boolean, isError: Boolean = false) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = when {
                isError -> MaterialTheme.colorScheme.errorContainer
                mine -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ChangeCard(entry: AssistantEntry.Change, onApply: () -> Unit, onDiscard: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("change-card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when {
                    entry.isPlayer -> "Proposed playback action"
                    entry.isData -> "Proposed change to your collections"
                    else -> "Proposed change"
                },
                style = MaterialTheme.typography.labelMedium
            )
            Text(entry.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            entry.lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            entry.warnings.forEach {
                Text("Note: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            when (entry.status) {
                ChangeStatus.Pending -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDiscard, modifier = Modifier.testTag("change-discard")) { Text("Discard") }
                    Button(onClick = onApply, modifier = Modifier.testTag("change-apply")) {
                        Text(if (entry.isData) "Confirm" else "Apply")
                    }
                }

                ChangeStatus.Applied -> Text(
                    when {
                        entry.isPlayer -> "Done."
                        entry.isData -> "Done. You can edit the collection in Library."
                        else -> "Applied. Undo is in the menu."
                    },
                    style = MaterialTheme.typography.labelLarge
                )

                ChangeStatus.Discarded -> Text("Discarded. Nothing changed.", style = MaterialTheme.typography.labelLarge)

                ChangeStatus.Failed -> Text(
                    "Could not apply: ${entry.failure ?: "the app has changed since this was proposed."}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private const val MAX_INPUT = 500
