package com.morphix

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/**
 * The shell's always-reachable safety net (plan §4.6). It sits on every top-level screen, so a
 * definition can lose its Library tab, or any tab, without locking the user out of Settings, Undo
 * or Reset.
 */
@Composable
fun ShellOverflowMenu(
    canUndo: Boolean,
    onAssistant: () -> Unit,
    /** Null where search is already on screen. */
    onSearch: (() -> Unit)? = null,
    /** Null on screens the definition does not draw, and while a change is being previewed. */
    onArrange: (() -> Unit)? = null,
    /** Null while a change is being previewed. */
    onLayouts: (() -> Unit)? = null,
    onSettings: () -> Unit,
    onUndo: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    if (onSearch != null) {
        IconButton(onClick = onSearch, modifier = Modifier.testTag("search-button")) {
            Icon(Icons.Filled.Search, contentDescription = "Search")
        }
    }
    // The assistant is the point of the app, so it gets its own button rather than a menu row.
    IconButton(onClick = onAssistant, modifier = Modifier.testTag("assistant-button")) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = "Assistant")
    }
    Box(modifier) {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("shell-menu")) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Assistant") },
                onClick = {
                    open = false
                    onAssistant()
                },
            )
            if (onArrange != null) {
                DropdownMenuItem(
                    text = { Text("Arrange this screen") },
                    onClick = {
                        open = false
                        onArrange()
                    },
                )
            }
            if (onLayouts != null) {
                DropdownMenuItem(
                    text = { Text("Layouts") },
                    onClick = {
                        open = false
                        onLayouts()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Settings") },
                onClick = {
                    open = false
                    onSettings()
                },
            )
            DropdownMenuItem(
                text = { Text("Undo last change") },
                enabled = canUndo,
                onClick = {
                    open = false
                    onUndo()
                },
            )
            DropdownMenuItem(
                text = { Text("Reset to default") },
                onClick = {
                    open = false
                    confirmReset = true
                },
            )
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset to default?") },
            text = {
                Text(
                    "Your layout goes back to the built-in one. Undo last change brings your layout back. Your collections, history and subscriptions are not touched."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        onReset()
                    },
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("Cancel") }
            },
        )
    }
}
