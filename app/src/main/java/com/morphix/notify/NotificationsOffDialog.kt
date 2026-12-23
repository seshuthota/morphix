package com.morphix.notify

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import com.morphix.runtime.definition.Experience

/** Whether an automation that is switched on shows notifications. */
internal fun Experience.notifies(): Boolean = workflows.any { workflow ->
    workflow.enabled && workflow.actions.any { it.action == "notify" }
}

/**
 * Asked for a notification while Android blocks them: say so when the automation is added, since
 * nothing would arrive and nothing would tell why. Not repeated at every start.
 */
@Composable
fun NotificationsOffDialog(experience: Experience?) {
    val context = LocalContext.current
    var before by remember { mutableStateOf<Boolean?>(null) }
    var open by remember { mutableStateOf(false) }
    val notifies = experience?.notifies()
    LaunchedEffect(notifies) {
        if (before == false && notifies == true && !NotificationManagerCompat.from(context).areNotificationsEnabled()) open = true
        if (notifies != null) before = notifies
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Notifications are off") },
        text = { Text("Android blocks notifications from Morphix, so this automation cannot show any until you allow them.") },
        confirmButton = {
            TextButton(
                onClick = {
                    open = false
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
            ) { Text("Open settings") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Not now") } },
    )
}
