package com.morphix.debug

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.ExperienceCodec
import com.morphix.runtime.definition.PatchCodec
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.EngineState
import com.morphix.runtime.engine.UndoResult
import com.morphix.runtime.engine.VersionInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class ExperienceDebugUi(
    val errors: List<DefinitionError> = emptyList(),
    val warnings: List<DefinitionError> = emptyList(),
    val message: String? = null,
    val versions: List<VersionInfo> = emptyList(),
)

@HiltViewModel
class ExperienceDebugViewModel @Inject constructor(
    private val engine: DefinitionEngine,
) : ViewModel() {
    val engineState: StateFlow<EngineState> = engine.state

    private val _ui = MutableStateFlow(ExperienceDebugUi())
    val ui: StateFlow<ExperienceDebugUi> = _ui

    init {
        refreshVersions()
    }

    fun apply(json: String, summary: String) {
        viewModelScope.launch {
            when (val result = engine.applyJson(json, VersionSource.Manual, summary.ifBlank { "Debug patch" }, request = json)) {
                is ApplyResult.Committed -> _ui.value = _ui.value.copy(
                    errors = emptyList(),
                    warnings = result.warnings,
                    message = buildString {
                        append("Committed ${result.versionId.take(8)}")
                        if (result.warnings.isNotEmpty()) append(" (${result.warnings.size} warnings)")
                    },
                )
                is ApplyResult.Rejected -> _ui.value = _ui.value.copy(errors = result.errors, warnings = emptyList(), message = "Rejected (${result.errors.size} errors)")
            }
            refreshVersions()
        }
    }

    fun undo() {
        viewModelScope.launch {
            val message = when (val result = engine.undoLast()) {
                is UndoResult.Undone -> "Undid: ${result.summary}"
                UndoResult.NothingToUndo -> "Nothing to undo"
                is UndoResult.Failed -> "Undo failed: ${result.errors.first().message}"
            }
            _ui.value = _ui.value.copy(message = message, errors = emptyList(), warnings = emptyList())
            refreshVersions()
        }
    }

    fun reset() {
        viewModelScope.launch {
            engine.resetToDefault()
            _ui.value = _ui.value.copy(message = "Reset to default", errors = emptyList(), warnings = emptyList())
            refreshVersions()
        }
    }

    fun refreshVersions() {
        viewModelScope.launch { _ui.value = _ui.value.copy(versions = engine.listVersions(20)) }
    }
}

/** Debug-only panel: hand-written patches, structured errors, head/version list, Undo, Reset. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExperienceDebugScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ExperienceDebugViewModel = hiltViewModel(),
) {
    val engine by viewModel.engineState.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var patch by rememberSaveable { mutableStateOf(PatchCodec.encodePretty(DemoPatches.hideShorts)) }
    var summary by rememberSaveable { mutableStateOf(DemoPatches.all.first().first) }
    var showDefinition by rememberSaveable { mutableStateOf(false) }

    // Settings theme changes and the shell's Undo also move the head.
    LaunchedEffect(engine.head?.id) { viewModel.refreshVersions() }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Experience debug") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val head = engine.head
            Text("Head", style = MaterialTheme.typography.titleSmall)
            Text(
                text = head?.let { "${it.id.take(8)} · ${it.source.wire} · ${it.summary}\nparent ${it.parentId?.take(8) ?: "none"}" } ?: "not loaded",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("debug-head"),
            )
            engine.loadReport?.let {
                Text("Load: ${it::class.simpleName}", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = viewModel::undo, enabled = engine.canUndo) { Text("Undo") }
                OutlinedButton(onClick = viewModel::reset) { Text("Reset to default") }
                TextButton(onClick = { showDefinition = !showDefinition }) { Text(if (showDefinition) "Hide JSON" else "Show JSON") }
            }
            ui.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("debug-message")) }

            HorizontalDivider()
            Text("Demo patches", style = MaterialTheme.typography.titleSmall)
            // Wrapped, so every patch is visible without a sideways scroll.
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DemoPatches.all.forEach { (name, demo) ->
                    AssistChip(
                        onClick = {
                            patch = PatchCodec.encodePretty(demo)
                            summary = name
                        },
                        label = { Text(name) },
                    )
                }
            }
            OutlinedTextField(
                value = summary,
                onValueChange = { summary = it },
                label = { Text("Summary") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = patch,
                onValueChange = { patch = it },
                label = { Text("Patch JSON") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("debug-patch"),
            )
            Button(onClick = { viewModel.apply(patch, summary) }, modifier = Modifier.testTag("debug-apply")) { Text("Apply patch") }
            ui.errors.forEach { error ->
                Text(
                    text = "${error.code} @ ${error.targetId}\n${error.message}\nhint: ${error.hint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            ui.warnings.forEach { warning ->
                Text(
                    text = "warning ${warning.code} @ ${warning.targetId}\n${warning.message}\nhint: ${warning.hint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("debug-warning"),
                )
            }

            HorizontalDivider()
            Text("Versions (newest first)", style = MaterialTheme.typography.titleSmall)
            val format = SimpleDateFormat("HH:mm:ss", Locale.US)
            ui.versions.forEach { version ->
                val marker = if (version.id == head?.id) "▶ " else "   "
                Text(
                    text = "$marker${format.format(Date(version.createdAt))} ${version.id.take(8)} ${version.source.wire} · ${version.summary}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
            if (showDefinition) {
                HorizontalDivider()
                Text(
                    text = engine.experience?.let(ExperienceCodec::encodePretty).orEmpty(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                )
            }
        }
    }
}
