package com.morphix.core.designsystem.preview

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.designsystem.ThemeProps
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.CommentItem
import com.morphix.core.model.PlaybackInfo
import com.morphix.core.model.VideoItem

/**
 * Fixtures used by `@Preview` functions only. Nothing in the app should read from this object: real
 * screens always receive data from their feature ViewModel.
 */
internal object PreviewSamples {

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private val now = System.currentTimeMillis()

    val video = VideoItem(
        id = "dQw4w9WgXcQ",
        url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        title = "Building a Compose design system that survives the next rewrite",
        channelId = "UC2-sample",
        channelName = "Morphix Labs",
        channelUrl = "https://www.youtube.com/@morphixlabs",
        durationSec = 754,
        uploadedAt = now - 3 * DAY_MS,
        viewCount = 1_284_512,
        isShort = false,
    )

    val shortVideo = video.copy(
        id = "short-1",
        title = "One trick for faster thumbnails",
        isShort = true,
        durationSec = 28,
        viewCount = 94_300,
        uploadedAt = now - 2 * DAY_MS,
    )

    val liveVideo = video.copy(
        id = "live-1",
        title = "Live: patching the extractor",
        isLive = true,
        durationSec = null,
        viewCount = 8_240,
        uploadedAt = null,
        uploadDateText = "Streamed 2 hours ago",
    )

    val channel = ChannelSummary(
        id = "UC2-sample",
        url = "https://www.youtube.com/@morphixlabs",
        name = "Morphix Labs",
        subscriberCount = 184_000,
        isVerified = true,
    )

    val comment = CommentItem(
        id = "c1",
        author = "Ada Lovelace",
        text = "The props object approach is exactly what we needed. Every presentation option " +
            "now lives in one place, so a screen can swap between the compact and standard card " +
            "without touching the component itself. Jump to 12:30 if you want to see the diff.",
        likeCount = 1_204,
        publishedText = "2 weeks ago",
        replyCount = 14,
        isHearted = true,
        isPinned = true,
        timestampSeconds = 750,
    )

    val playback = PlaybackInfo(
        videoId = video.id,
        title = video.title,
        channelName = video.channelName,
        isPlaying = true,
        isReady = true,
        positionMs = 91_000,
        durationMs = 754_000,
        bufferedMs = 400_000,
    )
}

/** Wraps a preview in the app theme with dynamic color disabled, so previews stay deterministic. */
@Composable
internal fun PreviewSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    MorphixTheme(props = ThemeProps(dynamicColor = false)) {
        Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            content()
        }
    }
}
