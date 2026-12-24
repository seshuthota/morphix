package com.morphix.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.morphix.core.model.SourceError

/** Centered indeterminate spinner for a block or a whole screen. */
@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
    }
}

/**
 * Actionable error view. Every [SourceError] maps to product wording plus a retry action, so the
 * "airplane mode / unavailable / age-restricted" cases never fall through to a blank screen.
 */
@Composable
fun ErrorState(
    error: SourceError,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val friendly = friendlyError(error)
    StateMessage(
        icon = Icons.Filled.Warning,
        title = friendly.title,
        message = friendly.body,
        actionLabel = "Retry",
        onAction = onRetry,
        modifier = modifier,
    )
}

/** Neutral empty view for a sheet, a feed or a search with no results. */
@Composable
fun EmptyState(
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    StateMessage(
        icon = null,
        title = title,
        message = message,
        actionLabel = actionLabel,
        onAction = onAction,
        modifier = modifier,
    )
}

private data class FriendlyError(val title: String, val body: String)

private fun friendlyError(error: SourceError): FriendlyError = when (error) {
    is SourceError.Network -> FriendlyError(
        title = "You're offline",
        body = "Check your connection and try again.",
    )

    is SourceError.ContentUnavailable -> FriendlyError(
        title = "Not available on YouTube",
        body = error.reason ?: "It may have been removed or made private.",
    )

    is SourceError.AgeRestricted -> FriendlyError(
        title = "Age-restricted",
        body = "This video needs a YouTube account and cannot be played here.",
    )

    is SourceError.GeoBlocked -> FriendlyError(
        title = "Not available in your country",
        body = "The uploader did not make this video available where you are.",
    )

    is SourceError.Captcha -> FriendlyError(
        title = "YouTube is asking for verification",
        body = "Open YouTube in a browser, solve the check, then retry here.",
    )

    is SourceError.ParsingFailed -> FriendlyError(
        title = "YouTube changed something",
        body = "Morphix could not read this page. Try again, and update the app if it keeps happening.",
    )

    is SourceError.Unknown -> FriendlyError(
        title = "Something went wrong",
        body = "Nothing was lost. Try again in a moment.",
    )
}

@Composable
private fun StateMessage(
    icon: ImageVector?,
    title: String,
    message: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = if (icon != null) 12.dp else 0.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (actionLabel != null && onAction != null) {
            PillButton(
                label = actionLabel,
                onClick = onAction,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
