package com.morphix.assistant

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.morphix.core.api.toVideoItem
import com.morphix.core.designsystem.component.CardStyle
import com.morphix.core.designsystem.component.VideoCard
import com.morphix.core.designsystem.component.VideoCardProps
import kotlinx.coroutines.flow.first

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
fun AssistantSheet(
    onDismiss: () -> Unit,
    /** Opens straight into the model settings (from Settings → Assistant model). */
    openModel: Boolean = false,
    /** Text to start the request with, such as the section it is about. */
    draft: String = "",
    /** A proposal is now shown in the app; the sheet has to get out of the way. */
    onPreview: () -> Unit = onDismiss,
    /** Starts previewing a saved layout by id; false when it cannot be opened. */
    onPreviewLayout: (String) -> Boolean = { false },
    /** Opens a video from an answer; the sheet closes. */
    onOpenVideo: (String) -> Unit = {},
    /** Goes to a time in a video, from an answer about it; the sheet closes. */
    onOpenAt: (videoId: String, positionMs: Long) -> Unit = { _, _ -> },
    /** Title of the video in the player, to offer questions about it. */
    playingTitle: String? = null,
    /** Opened to ask about that video rather than to change the app. */
    aboutVideo: Boolean = false,
    viewModel: AssistantViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    // Starts with the cursor at the end of the draft.
    val input = rememberSaveable(draft, saver = TextFieldState.Saver) { TextFieldState(draft) }
    val asksAboutVideo = aboutVideo && playingTitle != null
    var modelDialog by rememberSaveable { mutableStateOf(openModel) }
    var memoryDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.entries.size, state.busy) {
        val last = state.entries.size + (if (state.busy) 1 else 0) - 1
        // While the sheet slides up the list has another height, and the last card's buttons ended up below it.
        snapshotFlow { sheetState.currentValue }.first { it != SheetValue.Hidden }
        if (last >= 0) listState.animateScrollToItem(last)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // Read inside the sheet: it is a window of its own, with its own focus and keyboard.
        val focus = LocalFocusManager.current
        val field = remember { FocusRequester() }
        // A request that is begun waits to be finished: the keyboard is up, with the cursor at its end.
        LaunchedEffect(draft) { if (draft.isNotEmpty()) field.requestFocus() }

        fun send(text: String) {
            viewModel.send(text)
            input.clearText()
            // Closes the keyboard: the answer needs the room, and its buttons are at the bottom.
            focus.clearFocus()
        }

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
                TextButton(onClick = { memoryDialog = true }, modifier = Modifier.testTag("assistant-memory")) { Text("Memory") }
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
                if (!state.model.isConfigured) {
                    item { NoModelCard(onAdd = { modelDialog = true }) }
                }
                if (state.entries.isEmpty()) {
                    item {
                        Text(
                            if (asksAboutVideo) {
                                "Ask me anything about “$playingTitle”. I read its captions to answer."
                            } else {
                                "Tell me how you want the app to look or behave. I'll show you the change before anything happens."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.entries, key = { it.id }) { entry ->
                    when (entry) {
                        is AssistantEntry.User -> Bubble(AnnotatedString(entry.text), mine = true)

                        is AssistantEntry.Reply -> ReplyRow(
                            entry,
                            onPreviewLayout = { if (onPreviewLayout(it)) onPreview() else viewModel.layoutGone(entry.id) },
                            onOpenVideo = onOpenVideo,
                            onOpenAt = onOpenAt,
                            onQueue = { viewModel.queueAll(entry.id) },
                        )

                        is AssistantEntry.Remembered -> RememberedLine(entry, onForget = { viewModel.forgetNote(entry.noteId) })

                        is AssistantEntry.Change -> ChangeCard(
                            entry,
                            canUndo = entry.versionId != null && entry.versionId == state.headId,
                            onPreview = { if (viewModel.preview(entry.id)) onPreview() },
                            onUndo = { viewModel.undo(entry.id) },
                            onApply = { viewModel.apply(entry.id) },
                            onDiscard = { viewModel.discard(entry.id) },
                        )
                    }
                }
                if (state.busy) {
                    item { CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 2.dp) }
                }
            }

            val suggestions = buildList {
                if (playingTitle != null && (asksAboutVideo || state.entries.isEmpty())) addAll(VIDEO_QUESTIONS)
                if (!asksAboutVideo && state.entries.isEmpty()) addAll(EXAMPLES)
            }
            if (suggestions.isNotEmpty() && !state.busy) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    suggestions.forEach { example ->
                        SuggestionChip(onClick = { send(example) }, label = { Text(example) })
                    }
                }
            }

            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    state = input,
                    modifier = Modifier.weight(1f).focusRequester(field).testTag("assistant-input"),
                    placeholder = { Text(if (asksAboutVideo) "Ask about this video" else "What should change?") },
                    inputTransformation = InputTransformation.maxLength(MAX_INPUT),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    onKeyboardAction = { send(input.text.toString()) },
                )
                IconButton(
                    onClick = { send(input.text.toString()) },
                    enabled = input.text.isNotBlank() && !state.busy,
                    modifier = Modifier.testTag("assistant-send"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }

    if (memoryDialog) {
        MemoryDialog(notes = state.memory, onForget = viewModel::forgetNote, onDismiss = { memoryDialog = false })
    }

    if (modelDialog) {
        ModelDialog(
            settings = state.model,
            checkingId = state.checkingProfile,
            onSave = { id, name, baseUrl, model, apiKey ->
                viewModel.saveProfile(id, name, baseUrl, model, apiKey)
            },
            onSelect = viewModel::selectProfile,
            onRemove = viewModel::removeProfile,
            onProbe = viewModel::probe,
            onDismiss = { modelDialog = false },
        )
    }
}

/**
 * Shown while no AI model is set up: the scripted demo only knows a few fixed requests, so the
 * way to a real Assistant is one tap away instead of behind the small Model button.
 */
@Composable
private fun NoModelCard(onAdd: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("assistant-no-model"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Set up an AI model", style = MaterialTheme.typography.titleSmall)
            Text(
                "Without one, the Assistant is a demo that answers only a few fixed requests. Add any " +
                    "OpenAI-compatible provider with its address, model name and key.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onAdd, modifier = Modifier.testTag("assistant-no-model-add")) { Text("Add a model") }
        }
    }
}

/** The sentinel "editing" value for the add form; a saved profile's id is always non-blank. */
private const val NEW_PROFILE = ""

/**
 * The model dialog: a list of saved profiles, which one is active, and a check of what each can do.
 * The key field never shows a stored key; leaving it empty keeps the one already saved.
 */
@Composable
private fun ModelDialog(
    settings: ModelSettings,
    checkingId: String?,
    onSave: (id: String?, name: String, baseUrl: String, model: String, apiKey: String?) -> Unit,
    onSelect: (String?) -> Unit,
    onRemove: (String) -> Unit,
    onProbe: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }
    val existing = settings.profiles.firstOrNull { it.id == editing }
    val title = when (editing) {
        null -> "Assistant model"
        NEW_PROFILE -> "New model"
        else -> "Edit model"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (editing == null) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = !settings.isConfigured,
                            onClick = { onSelect(null) },
                            modifier = Modifier.testTag("model-scripted"),
                        )
                        Column(Modifier.weight(1f)) {
                            Text("Scripted demo", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "No network. Answers a few fixed requests.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (settings.profiles.isNotEmpty()) {
                        HorizontalDivider()
                        settings.profiles.forEach { profile ->
                            ProfileRow(
                                profile = profile,
                                active = settings.activeId == profile.id,
                                checking = checkingId == profile.id,
                                onSelect = { onSelect(profile.id) },
                                onCheck = { onProbe(profile.id) },
                                onEdit = { editing = profile.id },
                            )
                        }
                    }
                    TextButton(onClick = { editing = NEW_PROFILE }, modifier = Modifier.testTag("model-add")) {
                        Text("Add a model")
                    }
                    Text(
                        "Each request sends the active endpoint your message, the app's current layout " +
                            "definition and what the assistant looks up: collection names and counts, and " +
                            "up to five titles when it previews a list. When you ask about a video, that includes its " +
                            "captions. Keys are encrypted on this device and " +
                            "are not in backups. Checking a model sends it a few short test requests.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                ModelForm(
                    profile = existing,
                    onSave = { name, baseUrl, model, apiKey ->
                        onSave(existing?.id, name, baseUrl, model, apiKey)
                        editing = null
                    },
                    onDelete = existing?.let { profile -> { confirmRemove = profile.id } },
                )
            }
        },
        confirmButton = {
            if (editing == null) {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (editing != null) {
                TextButton(onClick = { editing = null }) { Text("Cancel") }
            }
        },
    )

    confirmRemove?.let { id ->
        val name = settings.profiles.firstOrNull { it.id == id }?.label ?: "this model"
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Delete $name?") },
            text = {
                Text("Its endpoint and saved key are removed from this device. The scripted demo is used if it was the active model.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(id)
                        confirmRemove = null
                        editing = null
                    },
                    modifier = Modifier.testTag("model-delete-confirm"),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProfileRow(
    profile: ModelProfileSettings,
    active: Boolean,
    checking: Boolean,
    onSelect: () -> Unit,
    onCheck: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = active, onClick = onSelect)
            Column(Modifier.weight(1f)) {
                Text(profile.label, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${profile.model} via ${profile.host}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val probe = profile.probe
                Text(
                    when {
                        checking -> "Checking what the model can do…"
                        probe == null -> "Not checked yet"
                        else -> probe.line()
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!checking && probe != null && !probe.ready) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("model-probe-${profile.id}"),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCheck, enabled = !checking) {
                Text(
                    if (checking) {
                        "Checking…"
                    } else if (profile.probe == null) {
                        "Check"
                    } else {
                        "Re-check"
                    }
                )
            }
            TextButton(onClick = onEdit) { Text("Edit") }
        }
    }
}

@Composable
private fun ModelForm(
    profile: ModelProfileSettings?,
    onSave: (name: String, baseUrl: String, model: String, apiKey: String?) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by rememberSaveable(profile?.id) { mutableStateOf(profile?.name.orEmpty()) }
    var baseUrl by rememberSaveable(profile?.id) { mutableStateOf(profile?.baseUrl.orEmpty()) }
    var model by rememberSaveable(profile?.id) { mutableStateOf(profile?.model.orEmpty()) }
    var apiKey by remember(profile?.id) { mutableStateOf("") }
    var removeKey by rememberSaveable(profile?.id) { mutableStateOf(false) }
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("model-profile-name"),
        )
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Base URL (OpenAI-compatible)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("model-url"),
        )
        if (baseUrl.trim().startsWith("http://")) {
            Text(
                "Plain HTTP is for a local endpoint on your own network only. An API key sent over it " +
                    "would be readable on that network.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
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
            label = {
                Text(
                    when {
                        profile?.hasKey == true && !removeKey -> "API key (saved; leave empty to keep)"
                        profile?.hasKey == true -> "New API key"
                        else -> "API key (leave empty if none)"
                    },
                )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().testTag("model-key"),
        )
        if (profile?.hasKey == true) {
            TextButton(onClick = { removeKey = !removeKey }, modifier = Modifier.testTag("model-remove-key")) {
                Text(if (removeKey) "Keep the saved key" else "Remove the saved key")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (onDelete != null) {
                TextButton(onClick = onDelete, modifier = Modifier.testTag("model-delete")) { Text("Delete") }
            } else {
                Spacer(Modifier)
            }
            TextButton(
                enabled = baseUrl.isNotBlank() && model.isNotBlank(),
                onClick = {
                    onSave(
                        name,
                        baseUrl,
                        model,
                        when {
                            removeKey -> ""
                            apiKey.isBlank() -> null
                            else -> apiKey
                        },
                    )
                },
                modifier = Modifier.testTag("model-save"),
            ) { Text("Save") }
        }
    }
}

@Composable
internal fun ReplyRow(
    entry: AssistantEntry.Reply,
    onPreviewLayout: (String) -> Unit,
    onOpenVideo: (String) -> Unit,
    onQueue: () -> Unit,
    onOpenAt: (videoId: String, positionMs: Long) -> Unit = { _, _ -> },
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val linkColor = MaterialTheme.colorScheme.primary
        val text = remember(entry.text, entry.about, linkColor) {
            answerText(entry.text, entry.about, linkColor) { id, positionMs -> onOpenAt(id, positionMs) }
        }
        Bubble(text, mine = false, isError = entry.isError)
        entry.layoutId?.let { id ->
            OutlinedButton(onClick = { onPreviewLayout(id) }, modifier = Modifier.testTag("layout-preview")) { Text("Preview") }
        }
        entry.videos.forEach { video ->
            VideoCard(
                props = VideoCardProps(style = CardStyle.Compact),
                video = video.toVideoItem(),
                onClick = { onOpenVideo(video.id) },
                modifier = Modifier.testTag("answer-video:${video.id}"),
            )
        }
        if (entry.videos.isNotEmpty()) {
            OutlinedButton(onClick = onQueue, enabled = entry.queued == null, modifier = Modifier.testTag("answer-queue")) {
                Text(entry.queued ?: if (entry.videos.size == 1) "Add to queue" else "Add all to queue")
            }
        }
    }
}

@Composable
private fun Bubble(text: AnnotatedString, mine: Boolean, isError: Boolean = false) {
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
private fun ChangeCard(
    entry: AssistantEntry.Change,
    canUndo: Boolean,
    onPreview: () -> Unit,
    onUndo: () -> Unit,
    onApply: () -> Unit,
    onDiscard: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("change-card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when {
                    entry.isDefinition && entry.isData -> "Proposed layout and data change"
                    entry.isPlayer -> "Proposed playback action"
                    entry.isData -> "Proposed change to your library"
                    else -> "Proposed change"
                },
                style = MaterialTheme.typography.labelMedium
            )
            Text(entry.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (entry.requirements.isNotEmpty()) {
                Text(
                    "Your request",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                entry.requirements.forEach { requirement ->
                    val (mark, words) = when (requirement.status) {
                        com.morphix.agent.RequirementStatus.Done ->
                            "✓" to requirement.text

                        com.morphix.agent.RequirementStatus.Unsupported ->
                            "✕" to "${requirement.text} — not possible here: ${requirement.reason ?: "no reason given"}"

                        com.morphix.agent.RequirementStatus.NeedsUser ->
                            "?" to "${requirement.text} — needs your input"

                        com.morphix.agent.RequirementStatus.Already ->
                            "✓" to "${requirement.text} — already so${requirement.reason?.let { ": $it" }.orEmpty()}"
                    }
                    Text(
                        "$mark $words",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("requirement:${requirement.id}"),
                    )
                }
            }
            if (entry.steps.isEmpty()) {
                // A long list would push the buttons out of sight.
                var allLines by rememberSaveable(entry.id) { mutableStateOf(entry.lines.size <= MAX_LINES + 1) }
                (if (allLines) entry.lines else entry.lines.take(MAX_LINES)).forEach {
                    Text("• $it", style = MaterialTheme.typography.bodySmall)
                }
                if (!allLines) {
                    TextButton(onClick = { allLines = true }, modifier = Modifier.testTag("change-all-lines")) {
                        Text("Show ${entry.lines.size - MAX_LINES} more")
                    }
                }
            } else {
                entry.steps.forEach { step ->
                    Text(
                        buildString {
                            append(if (step.ok) "✓ " else "✗ ")
                            append(step.label)
                            step.failure?.let { append(": $it") }
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            entry.warnings.forEach {
                Text("Note: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            when (entry.status) {
                ChangeStatus.Pending -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDiscard, modifier = Modifier.testTag("change-discard")) { Text("Discard") }
                    if (entry.isDefinition) {
                        OutlinedButton(onClick = onPreview, modifier = Modifier.testTag("change-preview")) { Text("Preview") }
                    }
                    Button(onClick = onApply, modifier = Modifier.testTag("change-apply")) { Text("Apply") }
                }

                ChangeStatus.Applying -> Text("Applying…", style = MaterialTheme.typography.labelLarge)

                ChangeStatus.Applied -> Text(
                    when {
                        entry.isDefinition && entry.isData ->
                            "Applied. Undo takes back the layout only; what changed in your library stays."

                        entry.isDefinition -> "Applied."

                        entry.isPlayer -> "Done."

                        entry.isData -> "Done. You can edit the collection in Library."

                        else -> "Applied."
                    },
                    style = MaterialTheme.typography.labelLarge
                )

                ChangeStatus.Undone -> Text(
                    if (entry.steps.any { it.ok }) "Layout undone. The data changes stay." else "Undone.",
                    style = MaterialTheme.typography.labelLarge,
                )

                ChangeStatus.Discarded -> Text("Discarded. Nothing changed.", style = MaterialTheme.typography.labelLarge)

                ChangeStatus.Failed -> {
                    val partial = entry.layoutApplied || entry.steps.any { it.ok }
                    Text(
                        when {
                            !partial -> "Could not apply: ${entry.failure ?: "the app has changed since this was proposed."}"

                            entry.isDefinition ->
                                "Partly done: ${entry.failure}. The layout is kept; the steps that ran are not undone."

                            else -> "Stopped partway: ${entry.failure}"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (canUndo && (entry.status == ChangeStatus.Applied || entry.status == ChangeStatus.Failed)) {
                TextButton(onClick = onUndo, modifier = Modifier.align(Alignment.End).testTag("change-undo")) { Text("Undo") }
            }
        }
    }
}

private const val MAX_INPUT = 500

private val VIDEO_QUESTIONS = listOf("Summarise this video", "What are the main points?", "Explain what was just said")

/** Lines of a proposed change shown before "Show more". */
private const val MAX_LINES = 4

/** "Remembered: …" in the chat, with Forget; struck through once the note is deleted. */
@Composable
private fun RememberedLine(entry: AssistantEntry.Remembered, onForget: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("remembered:${entry.noteId}"),
    ) {
        Text(
            text = if (entry.forgotten) "Forgotten: ${entry.text}" else "Remembered: ${entry.text}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.tertiary,
            textDecoration = if (entry.forgotten) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
            modifier = Modifier.weight(1f),
        )
        if (!entry.forgotten) TextButton(onClick = onForget) { Text("Forget") }
    }
}

/** Everything the Assistant remembers, each with Delete. Notes are sent to the model with requests. */
@Composable
private fun MemoryDialog(notes: List<com.morphix.agent.MemoryNote>, onForget: (String) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory") },
        text = {
            Column(Modifier.testTag("memory-dialog")) {
                Text(
                    "Notes the Assistant keeps about you. They are sent to the model with each request; delete any of them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (notes.isEmpty()) {
                    Text("Nothing remembered yet.", modifier = Modifier.padding(top = 12.dp))
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(notes, key = { it.id }) { note ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(note.text, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onForget(note.id) }, modifier = Modifier.testTag("memory-delete:${note.id}")) {
                                Text("Delete")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
