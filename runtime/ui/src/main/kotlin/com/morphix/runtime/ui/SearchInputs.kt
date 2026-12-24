package com.morphix.runtime.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.morphix.core.api.Row as DataRow
import com.morphix.core.designsystem.component.ChannelHeader
import com.morphix.core.designsystem.component.ChannelHeaderProps
import com.morphix.core.designsystem.component.FilterChipRow
import com.morphix.core.designsystem.component.FilterMenuChip
import com.morphix.core.model.ChannelSummary
import com.morphix.runtime.definition.ChannelHeaderSpec
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.FilterChipsSpec
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.SearchBarSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * What a SearchBar with `suggestions` shows under the field, and where submitted searches go. The
 * app provides it (recent searches in Room, YouTube's suggestions); without it the bar is plain.
 */
interface SearchAssist {
    val recent: Flow<List<String>>

    suspend fun suggestions(text: String): List<String>

    /** A search the user submitted: saved to recent searches (and the opt-in usage log). */
    fun submitted(text: String)

    fun removeRecent(text: String)

    fun clearRecent()

    object None : SearchAssist {
        override val recent: Flow<List<String>> = emptyFlow()

        override suspend fun suggestions(text: String): List<String> = emptyList()

        override fun submitted(text: String) = Unit

        override fun removeRecent(text: String) = Unit

        override fun clearRecent() = Unit
    }
}

val LocalSearchAssist = compositionLocalOf<SearchAssist> { SearchAssist.None }

/** Whether a screen's top bar slides away while scrolling down (the user's setting). */
val LocalHideBarsOnScroll = compositionLocalOf { true }

/** The params of the screen being rendered, so inputs show what they last wrote. */
val LocalScreenParams = compositionLocalOf<Map<String, String>> { emptyMap() }

/** True on a screen opened on top of another one, false on a tab. */
val LocalOpenedOnTop = compositionLocalOf { false }

private const val MAX_SHOWN = 8

@Composable
internal fun SearchBarField(node: Node.Component, spec: SearchBarSpec, actions: RenderActions, modifier: Modifier) {
    val assist = LocalSearchAssist.current
    val focusManager = LocalFocusManager.current
    val writes = spec.writes
    val written = writes?.let { LocalScreenParams.current[it] }.orEmpty()
    // Shows what the param holds: a search opened with text, or one written from elsewhere.
    var text by rememberSaveable(node.id, written) { mutableStateOf(written) }
    var focused by remember { mutableStateOf(false) }
    // Typing filters (the default) records nothing; a search that goes to YouTube is saved.
    val records = writes == null || spec.writeOnSubmit || spec.suggestions

    fun submit(value: String) {
        val query = value.trim()
        text = query
        focusManager.clearFocus()
        if (query.isNotEmpty() && records) assist.submitted(query)
        if (writes != null) actions.onParam(writes, query) else actions.onSearch(query)
    }

    // The search page is opened to type in it. Once: not again on the way back from a result.
    val focus = remember { FocusRequester() }
    val opensToType = LocalOpenedOnTop.current && spec.suggestions && writes != null
    var opened by rememberSaveable(node.id) { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (opensToType && !opened && written.isBlank()) focus.requestFocus()
        opened = true
    }

    Column(modifier = modifier.fillMaxWidth()) {
        TextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(spec.placeholder) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (text.isNotEmpty()) {
                    IconButton(onClick = { text = "" }, modifier = Modifier.testTag("search-clear:${node.id}")) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(text) }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Gutter, vertical = 8.dp)
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }
                .testTag("search:${node.id}")
        )
        if (writes != null && !spec.writeOnSubmit) {
            // Typing filters this screen; the delay keeps one query per short pause, not per key.
            LaunchedEffect(text, writes) {
                delay(250)
                actions.onParam(writes, text)
            }
        }
        // Recent searches before anything is searched (or while the field is empty and focused);
        // YouTube's suggestions while typing.
        if (spec.suggestions && (focused || written.isBlank())) {
            SearchSuggestions(
                nodeId = node.id,
                text = if (focused) text else "",
                assist = assist,
                onPick = ::submit
            )
        }
    }
}

@Composable
private fun SearchSuggestions(nodeId: String, text: String, assist: SearchAssist, onPick: (String) -> Unit) {
    val recent by remember(assist) { assist.recent }.collectAsState(initial = emptyList())
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(text) {
        if (text.isBlank()) {
            suggestions = emptyList()
        } else {
            delay(250)
            suggestions = runCatching { assist.suggestions(text.trim()) }.getOrDefault(emptyList())
        }
    }
    val colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    Column(modifier = Modifier.fillMaxWidth().testTag("search-assist:$nodeId")) {
        if (text.isBlank()) {
            if (recent.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent searches", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = assist::clearRecent) { Text("Clear") }
                }
            }
            recent.take(MAX_SHOWN).forEach { query ->
                ListItem(
                    headlineContent = { Text(query, maxLines = 1) },
                    leadingContent = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingContent = {
                        IconButton(onClick = { assist.removeRecent(query) }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Remove $query")
                        }
                    },
                    colors = colors,
                    modifier = Modifier.clickable { onPick(query) }.testTag("recent:$query")
                )
            }
        } else {
            suggestions.take(MAX_SHOWN).forEach { suggestion ->
                ListItem(
                    headlineContent = { Text(suggestion, maxLines = 1) },
                    leadingContent = { Icon(Icons.Filled.Search, contentDescription = null) },
                    colors = colors,
                    modifier = Modifier.clickable { onPick(suggestion) }.testTag("suggestion:$suggestion")
                )
            }
        }
    }
}

internal fun Node.isFilterMenu(): Boolean =
    this is Node.Component && component == ComponentNames.FILTER_CHIPS && FilterChipsSpec.of(this).menu.isNotEmpty()

@Composable
internal fun FilterMenu(node: Node.Component, spec: FilterChipsSpec, actions: RenderActions, modifier: Modifier = Modifier) {
    val writes = spec.writes ?: return
    val params = LocalScreenParams.current
    if (spec.options.isEmpty() || !spec.shows(params)) return
    FilterMenuChip(
        name = spec.menu,
        labels = spec.options.map { it.label },
        selectedIndex = spec.options.indexOfFirst { it.value == params[writes] }.coerceAtLeast(0),
        onSelect = { index -> actions.onParam(writes, spec.options[index].value) },
        modifier = modifier.testTag("chips:${node.id}")
    )
}

@Composable
internal fun FilterChipsField(node: Node.Component, spec: FilterChipsSpec, actions: RenderActions, modifier: Modifier) {
    val writes = spec.writes ?: return
    if (spec.options.isEmpty()) return
    val current = LocalScreenParams.current[writes]
    if (!spec.shows(LocalScreenParams.current)) return
    val selected = spec.options.indexOfFirst { it.value == current }
    if (spec.menu.isNotEmpty()) {
        FilterMenu(node, spec, actions, modifier.padding(horizontal = Gutter))
        return
    }
    FilterChipRow(
        labels = spec.options.map { it.label },
        selectedIndex = selected,
        onSelect = { index -> actions.onParam(writes, spec.options[index].value) },
        modifier = modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp).testTag("chips:${node.id}")
    )
}

@Composable
internal fun RenderedChannelHeader(nodeId: String, row: DataRow.Channel, spec: ChannelHeaderSpec, actions: RenderActions) {
    Column(modifier = Modifier.fillMaxWidth().testTag("channel-header:$nodeId")) {
        ChannelHeader(
            props = ChannelHeaderProps(
                showBanner = spec.showBanner && row.bannerUrl != null,
                // The screen's top bar has the back arrow.
                showBackButton = false,
                showSubscriberCount = spec.showSubscriberCount,
                showSubscribeButton = spec.showSubscribeButton
            ),
            channel = ChannelSummary(
                id = row.id,
                url = row.url,
                name = row.name,
                avatarUrl = row.avatarUrl,
                bannerUrl = row.bannerUrl,
                subscriberCount = row.subscriberCount,
                description = row.description.takeIf { spec.showDescription }
            ),
            isSubscribed = row.subscribedAt != null,
            onSubscribeClick = { actions.onToggleSubscription(row) },
            onAddToFolder = actions.onAddChannel?.let { add -> { add(row) } }
        )
    }
}
