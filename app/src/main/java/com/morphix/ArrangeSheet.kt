package com.morphix

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.runtime.definition.Arrange
import com.morphix.runtime.definition.ArrangeEdit
import com.morphix.runtime.definition.ArrangeGroup
import com.morphix.runtime.definition.ArrangeSection
import com.morphix.runtime.definition.ComponentRegistry
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.DefinitionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The engine preview key of an arrangement in progress. */
internal const val ARRANGE_PREVIEW = "arrange"

/** What to arrange: a screen, the tab it shows, and the section whose title was held. */
internal data class ArrangeTarget(val screenId: String, val tabId: String?, val sectionId: String?) : java.io.Serializable

/**
 * Collects the edits made in the sheet. Each one is drawn at once as a preview; closing the sheet
 * saves them together, so one Undo takes the whole arrangement back.
 */
@HiltViewModel
class ArrangeViewModel @Inject constructor(private val engine: DefinitionEngine) : ViewModel() {
    private var target: ArrangeTarget? = null
    private var edits: List<ArrangeEdit> = emptyList()

    private val _groups = MutableStateFlow<List<ArrangeGroup>>(emptyList())
    val groups: StateFlow<List<ArrangeGroup>> = _groups

    internal fun open(target: ArrangeTarget) {
        // The same sheet after a rotation keeps what was done so far.
        if (this.target == target && (edits.isEmpty() || engine.state.value.preview?.key == ARRANGE_PREVIEW)) {
            show()
            return
        }
        this.target = target
        edits = emptyList()
        show()
    }

    fun edit(edit: ArrangeEdit) {
        val next = edits + edit
        if (engine.preview(ARRANGE_PREVIEW, patch(next), summary(next)) is PatchResult.Applied) edits = next
        show()
    }

    /** False when the name cannot be used. */
    fun rename(sectionId: String, title: String): Boolean {
        val edit = engine.state.value.shown?.let { Arrange.rename(it, sectionId, title) } ?: return false
        edit(edit)
        return true
    }

    fun cancel() {
        engine.endPreview(ARRANGE_PREVIEW)
        reset()
    }

    fun save() {
        val made = edits
        reset()
        if (made.isEmpty()) return
        viewModelScope.launch {
            engine.apply(patch(made), VersionSource.Manual, summary(made))
            engine.endPreview(ARRANGE_PREVIEW)
        }
    }

    private fun reset() {
        target = null
        edits = emptyList()
    }

    private fun patch(edits: List<ArrangeEdit>) = Patch(edits.flatMap { it.ops })

    private fun summary(edits: List<ArrangeEdit>) = edits.singleOrNull()?.summary ?: "Arrange sections"

    private fun show() {
        val at = target ?: return
        _groups.value = engine.state.value.shown?.let { Arrange.groups(it, at.screenId, at.tabId) }.orEmpty()
    }
}

/** Moves, renames, restyles and removes the sections of a screen, with the screen itself in view above. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArrangeSheet(
    target: ArrangeTarget,
    onClose: () -> Unit,
    onAsk: (sectionTitle: String) -> Unit,
    viewModel: ArrangeViewModel = hiltViewModel(),
) {
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    LaunchedEffect(target) { viewModel.open(target) }
    var expanded by rememberSaveable(target) { mutableStateOf(target.sectionId) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = {
            viewModel.save()
            onClose()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The point is to see the screen change.
        scrimColor = Color.Transparent,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).testTag("arrange-sheet"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Arrange", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        viewModel.cancel()
                        onClose()
                    },
                    modifier = Modifier.testTag("arrange-cancel"),
                ) { Text("Cancel") }
                Button(
                    onClick = {
                        viewModel.save()
                        onClose()
                    },
                    modifier = Modifier.testTag("arrange-done"),
                ) { Text("Done") }
            }
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                if (groups.isEmpty()) {
                    Text(
                        "This screen has no sections to arrange. The Assistant can change the rest of it.",
                        Modifier.padding(vertical = 16.dp)
                    )
                }
                groups.forEach { group ->
                    if (groups.size > 1) {
                        Text(
                            if (group.isTabs) "Tabs at the top" else "On this tab",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    group.sections.forEach { section ->
                        SectionRow(
                            section = section,
                            expanded = expanded == section.id,
                            onToggle = { expanded = section.id.takeIf { expanded != section.id } },
                            onEdit = viewModel::edit,
                            onRename = { renaming = section.id },
                            onAsk = {
                                viewModel.save()
                                onAsk(section.title)
                            },
                        )
                    }
                }
            }
        }
    }

    val renamed = groups.flatMap { it.sections }.firstOrNull { it.id == renaming }
    if (renamed != null) {
        RenameDialog(
            current = renamed.title,
            onRename = { viewModel.rename(renamed.id, it) },
            onDismiss = { renaming = null },
        )
    }
}

@Composable
private fun SectionRow(
    section: ArrangeSection,
    expanded: Boolean,
    onToggle: () -> Unit,
    onEdit: (ArrangeEdit) -> Unit,
    onRename: () -> Unit,
    onAsk: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("arrange:${section.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onToggle, modifier = Modifier.weight(1f)) {
                Text(section.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                Icon(
                    // Not a chevron: those move the section.
                    Icons.Filled.Tune,
                    contentDescription = if (expanded) "Hide options" else "Options",
                    tint = if (expanded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { section.up?.let(onEdit) }, enabled = section.up != null) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move ${section.title} up")
            }
            IconButton(onClick = { section.down?.let(onEdit) }, enabled = section.down != null) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move ${section.title} down")
            }
        }
        if (!expanded) return@Column
        Column(Modifier.padding(start = 12.dp)) {
            if (section.staysLast) {
                Text(
                    "This list goes on without an end, so it stays last.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (section.cardStyles.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    section.cardStyles.forEach { style ->
                        FilterChip(
                            selected = section.cardStyle == style.name,
                            onClick = { if (section.cardStyle != style.name) onEdit(style.edit) },
                            label = { Text(style.label) },
                            modifier = Modifier.testTag("arrange-style:${style.name}"),
                        )
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = onRename) { Text("Rename") }
                section.remove?.let { edit -> TextButton(onClick = { onEdit(edit) }) { Text("Remove") } }
                TextButton(onClick = onAsk) { Text("Ask the Assistant") }
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onRename: (String) -> Boolean, onDismiss: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename section") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(ComponentRegistry.MAX_SECTION_TITLE) },
                singleLine = true,
                modifier = Modifier.imePadding().testTag("arrange-name"),
            )
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { if (title.trim() == current || onRename(title)) onDismiss() },
            ) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
