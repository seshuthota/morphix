package com.morphix.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.VersionInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class VersionHistoryViewModel @Inject constructor(
    private val engine: DefinitionEngine,
) : ViewModel() {
    private val _versions = MutableStateFlow<List<VersionInfo>>(emptyList())
    val versions: StateFlow<List<VersionInfo>> = _versions

    val head: StateFlow<String?> = engine.state
        .map { it.head?.id }
        .stateIn(viewModelScope, SharingStarted.Eagerly, engine.state.value.head?.id)

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { _versions.value = engine.listVersions(100) }
    }

    fun restore(id: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val message = when (val result = engine.restore(id)) {
                is ApplyResult.Committed -> "Restored as ${result.versionId.take(8)}"
                is ApplyResult.Rejected -> "Restore failed: ${result.errors.first().message}"
            }
            refresh()
            onResult(message)
        }
    }
}

/** Native Version history. Every stored definition is listed; restoring commits a new version. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VersionHistoryScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VersionHistoryViewModel = hiltViewModel(),
    menu: @Composable () -> Unit = {},
) {
    val versions by viewModel.versions.collectAsStateWithLifecycle()
    val head by viewModel.head.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        snackbar.currentSnackbarData?.dismiss()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Version history") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { menu() },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(versions, key = { it.id }) { version ->
                VersionRow(
                    version = version,
                    isHead = version.id == head,
                    onRestore = {
                        viewModel.restore(version.id) { message ->
                            scope.launch { snackbar.showSnackbar(message) }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun VersionRow(version: VersionInfo, isHead: Boolean, onRestore: () -> Unit) {
    val stamp = remember(version.createdAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(version.createdAt))
    }
    Row(
        modifier = Modifier.fillMaxWidth().testTag("version:${version.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = (if (isHead) "▶ " else "") + version.summary,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = "$stamp · ${version.source.wire} · ${version.id.take(8)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = onRestore, enabled = !isHead) { Text("Restore") }
    }
}
