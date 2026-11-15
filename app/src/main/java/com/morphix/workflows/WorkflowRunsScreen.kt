package com.morphix.workflows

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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class WorkflowRunsViewModel @Inject constructor(
    private val store: WorkflowRunStore,
) : ViewModel() {
    private val _runs = MutableStateFlow<List<WorkflowRunRecord>>(emptyList())
    val runs: StateFlow<List<WorkflowRunRecord>> = _runs

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { _runs.value = store.recent(WorkflowRunStore.MAX_RUNS) }
    }

    fun clear() {
        viewModelScope.launch {
            store.clear()
            refresh()
        }
    }
}

/** Native workflow run log: what ran, what was skipped and why. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowRunsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
    viewModel: WorkflowRunsViewModel = hiltViewModel(),
) {
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Workflow runs") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (runs.isNotEmpty()) {
                        TextButton(onClick = viewModel::clear, modifier = Modifier.testTag("workflow-runs-clear")) {
                            Text("Clear")
                        }
                    }
                    menu()
                },
            )
        },
    ) { padding ->
        if (runs.isEmpty()) {
            EmptyState(
                title = "No workflow runs yet",
                message = "Workflows log here when a matching event arrives.",
                modifier = Modifier.fillMaxSize().padding(padding).testTag("workflow-runs-empty"),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(runs, key = { it.id }) { run -> RunRow(run) }
            }
        }
    }
}

@Composable
private fun RunRow(run: WorkflowRunRecord) {
    val stamp = remember(run.at) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(run.at))
    }
    Column(
        Modifier.fillMaxWidth().testTag("workflow-run:${run.id}"),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(run.workflowName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                run.outcome.wire,
                style = MaterialTheme.typography.labelMedium,
                color = when (run.outcome) {
                    WorkflowOutcome.Ran -> MaterialTheme.colorScheme.primary
                    WorkflowOutcome.Skipped -> MaterialTheme.colorScheme.onSurfaceVariant
                    WorkflowOutcome.Failed -> MaterialTheme.colorScheme.error
                    WorkflowOutcome.Blocked -> MaterialTheme.colorScheme.tertiary
                },
            )
        }
        Text(
            text = "$stamp · ${run.trigger} · depth ${run.depth} · ${run.workflowId}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = run.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
