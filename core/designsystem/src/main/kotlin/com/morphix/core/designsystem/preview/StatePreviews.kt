package com.morphix.core.designsystem.preview

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.component.EmptyState
import com.morphix.core.designsystem.component.ErrorState
import com.morphix.core.designsystem.component.LoadingState
import com.morphix.core.model.SourceError

@Preview(name = "State · Loading", widthDp = 360, heightDp = 200, showBackground = true)
@Composable
private fun LoadingStatePreview() {
    PreviewSurface {
        LoadingState(modifier = Modifier.padding(16.dp))
    }
}

@Preview(name = "State · Offline", widthDp = 360, heightDp = 260, showBackground = true)
@Composable
private fun ErrorStateOfflinePreview() {
    PreviewSurface {
        ErrorState(error = SourceError.Network, onRetry = {}, modifier = Modifier.padding(16.dp))
    }
}

@Preview(name = "State · Age restricted", widthDp = 360, heightDp = 260, showBackground = true)
@Composable
private fun ErrorStateAgeRestrictedPreview() {
    PreviewSurface {
        ErrorState(error = SourceError.AgeRestricted, onRetry = {}, modifier = Modifier.padding(16.dp))
    }
}

@Preview(name = "State · Extractors changed", widthDp = 360, heightDp = 260, showBackground = true)
@Composable
private fun ErrorStateParsingFailedPreview() {
    PreviewSurface {
        ErrorState(
            error = SourceError.ParsingFailed(detail = "watch page layout"),
            onRetry = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "State · Empty", widthDp = 360, heightDp = 260, showBackground = true)
@Composable
private fun EmptyStatePreview() {
    PreviewSurface {
        EmptyState(
            title = "No subscriptions yet",
            message = "Import your NewPipe subscriptions or subscribe to a channel to fill this feed.",
            actionLabel = "Import",
            onAction = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
