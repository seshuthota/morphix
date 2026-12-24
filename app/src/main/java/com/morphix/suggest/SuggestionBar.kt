package com.morphix.suggest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.morphix.runtime.definition.Suggestion

/** One change the app offers from how it is used, above the bottom bar of the start screen. */
@Composable
internal fun SuggestionBar(suggestion: Suggestion, onPreview: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.testTag("suggestion-bar")) {
        Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
            Text("${suggestion.title}?", style = MaterialTheme.typography.titleSmall)
            Text(suggestion.reason, style = MaterialTheme.typography.bodySmall)
            Row(
                Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("Not now") }
                Button(onClick = onPreview) { Text("Preview") }
            }
        }
    }
}
