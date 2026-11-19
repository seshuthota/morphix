package com.morphix.core.designsystem.image

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter

/**
 * A video thumbnail sharp at its drawn size. List results carry YouTube's small thumbnails
 * (320×180 or 336×188); a card wider than [SMALL_MAX_PX] asks for the 1280×720 one instead and
 * falls back to the original when a video has none.
 */
@Composable
fun VideoThumbnailImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    BoxWithConstraints(modifier) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val sharp = remember(url, widthPx) { if (widthPx > SMALL_MAX_PX) YouTubeThumbnails.large(url) else null }
        var failed by remember(sharp) { mutableStateOf(false) }
        val shown = if (sharp != null && !failed) sharp else url
        if (shown.isNullOrBlank()) {
            MorphixAsyncImage(url = null, contentDescription = null, modifier = Modifier.matchParentSize())
        } else {
            AsyncImage(
                model = shown,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = contentScale,
                onState = { if (it is AsyncImagePainter.State.Error && shown == sharp) failed = true }
            )
        }
    }
}

private const val SMALL_MAX_PX = 400

/** YouTube's fixed thumbnail URLs. */
object YouTubeThumbnails {
    private val videoPath = Regex("""ytimg\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/""")

    /** The 1280×720 thumbnail for the same video, or null when [url] is not a YouTube one. */
    fun large(url: String?): String? {
        val id = url?.let { videoPath.find(it)?.groupValues?.get(1) } ?: return null
        if (url.contains("/maxresdefault.") || (url.contains("/hq720.") && !url.contains('?'))) return url
        return "https://i.ytimg.com/vi/$id/hq720.jpg"
    }
}
