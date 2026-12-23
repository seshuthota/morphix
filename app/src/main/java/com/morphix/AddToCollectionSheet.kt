package com.morphix

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.model.BuiltInCollections
import com.morphix.runtime.definition.CollectionType
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.ui.itemCountText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AddToCollectionViewModel @Inject constructor(
    private val core: MorphixCore,
    engine: DefinitionEngine,
) : ViewModel() {
    val collections: StateFlow<List<Row.Collection>> = core
        .observe(Query(Sources.COLLECTIONS, sort = SortSpec("name"), limit = 100))
        .map { state -> (state as? QueryState.Data)?.rows?.filterIsInstance<Row.Collection>().orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Types the definition declares; empty means new collections stay untyped. */
    val types: StateFlow<List<CollectionType>> = engine.state
        .map { it.experience?.collectionTypes.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), engine.current?.collectionTypes.orEmpty())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun add(videoId: String, collectionId: String, parts: List<ChapterDraft>?, onDone: () -> Unit) {
        viewModelScope.launch {
            if (parts.isNullOrEmpty()) {
                when (val result = core.perform(Action.CollectionAddItem(collectionId = collectionId, videoId = videoId))) {
                    is ActionResult.Ok -> {
                        _message.value = "Added to collection"
                        onDone()
                    }

                    is ActionResult.Rejected -> _message.value = "Could not add: ${result.message}"
                }
            } else {
                addParts(collectionId, parts, onDone)
            }
        }
    }

    fun addChannel(channel: Row.Channel, collectionId: String, onDone: () -> Unit) {
        viewModelScope.launch { putChannel(channel, collectionId, onDone) }
    }

    private suspend fun putChannel(channel: Row.Channel, collectionId: String, onDone: () -> Unit) {
        val action = Action.CollectionAddChannel(collectionId, channel.id, channel.url, channel.name, channel.avatarUrl)
        when (val result = core.perform(action)) {
            is ActionResult.Ok -> {
                _message.value = "Added to folder"
                onDone()
            }

            is ActionResult.Rejected -> _message.value = "Could not add: ${result.message}"
        }
    }

    private suspend fun addParts(collectionId: String, parts: List<ChapterDraft>, onDone: () -> Unit) {
        for (part in parts) {
            val result = core.perform(
                Action.CollectionAddPart(
                    collectionId = collectionId,
                    videoId = part.videoId,
                    startMs = part.startMs,
                    endMs = part.endMs,
                    title = part.title,
                ),
            )
            if (result is ActionResult.Rejected && result.code != RejectCodes.ALREADY_DONE) {
                _message.value = "Could not add: ${result.message}"
                return
            }
        }
        _message.value = if (parts.size == 1) "Saved to collection" else "Saved ${parts.size} chapters"
        onDone()
    }

    fun createAndAdd(
        videoId: String,
        name: String,
        type: String?,
        parts: List<ChapterDraft>?,
        channel: Row.Channel?,
        onDone: () -> Unit,
    ) {
        val clean = name.trim()
        if (clean.isEmpty()) {
            _message.value = "Give the collection a name"
            return
        }
        viewModelScope.launch {
            when (val result = core.perform(Action.CollectionCreate(name = clean, type = type))) {
                is ActionResult.Ok -> {
                    val id = result.createdId
                    if (id == null) {
                        _message.value = "Collection created, but no id came back"
                    } else if (channel != null) {
                        putChannel(channel, id, onDone)
                    } else {
                        add(videoId, id, parts, onDone)
                    }
                }

                is ActionResult.Rejected -> _message.value = "Could not create: ${result.message}"
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

/** One chapter to save. [endMs] null is the last chapter when the video length is unknown. */
data class ChapterDraft(val videoId: String, val startMs: Long, val endMs: Long?, val title: String)

/** The sheet for a channel: the picked collection becomes a folder that holds it. */
@Composable
fun AddToFolderSheet(channel: Row.Channel, onDismiss: () -> Unit) =
    AddToCollectionSheet(videoId = "", onDismiss = onDismiss, channel = channel)

/**
 * Native "Add to collection" sheet (plan §4.4). Reachable from every video card's overflow menu
 * and from the video screen, so adding a video never depends on the definition.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToCollectionSheet(
    videoId: String,
    onDismiss: () -> Unit,
    parts: List<ChapterDraft>? = null,
    channel: Row.Channel? = null,
    viewModel: AddToCollectionViewModel = hiltViewModel(),
) {
    val all by viewModel.collections.collectAsStateWithLifecycle()
    val collections = if (channel == null) all else all.filterNot { it.id in BuiltInCollections.VIDEOS_ONLY }
    val types by viewModel.types.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            val heading = when {
                channel != null -> "Add ${channel.name} to a folder"
                parts == null -> "Add to collection"
                parts.size > 1 -> "Save all chapters"
                else -> "Save to collection"
            }
            Text(heading, style = MaterialTheme.typography.titleLarge)
            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            LazyColumn(Modifier.heightIn(max = 320.dp).padding(top = 8.dp)) {
                items(collections, key = { it.id }) { collection ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                if (channel != null) {
                                    viewModel.addChannel(channel, collection.id) { onDismiss() }
                                } else {
                                    viewModel.add(videoId, collection.id, parts) { onDismiss() }
                                }
                            }
                            .padding(vertical = 12.dp)
                            .testTag("collection-pick:${collection.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(collection.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                collection.itemCountText(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (types.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedType == null,
                        onClick = { selectedType = null },
                        label = { Text("No type") },
                    )
                    types.forEach { type ->
                        FilterChip(
                            selected = selectedType == type.id,
                            onClick = { selectedType = type.id },
                            label = { Text(type.name) },
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (channel == null) "New collection" else "New folder") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("collection-new-name"),
                )
                Button(
                    onClick = { viewModel.createAndAdd(videoId, name, selectedType, parts, channel) { onDismiss() } },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.testTag("collection-create"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.padding(top = 4.dp)) { Text("Cancel") }
        }
    }
}
