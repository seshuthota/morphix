package com.morphix.core.designsystem.image

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade

/**
 * The single image entry point of the design system.
 *
 * The app supplies the shared [coil3.ImageLoader] (and its OkHttp client) through Hilt, so this
 * composable never builds one. Callers own clipping and shape: a plain image is drawn inside
 * whatever bounds `modifier` defines.
 *
 * [targetSizePx] is an optional decode hint for small, fixed-size targets such as avatars. Leave it
 * `null` for thumbnails so Coil resolves the size from the layout constraints, which already is the
 * closest available YouTube resolution for the space the image will occupy.
 *
 * @param url remote image URL, or `null` to draw the neutral placeholder box.
 * @param contentDescription accessibility label, `null` for decorative images.
 * @param targetSizePx requested decode width in pixels.
 * @param targetHeightPx requested decode height in pixels, defaults to [targetSizePx].
 */
@Composable
fun MorphixAsyncImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    targetSizePx: Int? = null,
    targetHeightPx: Int? = null,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
) {
    if (url.isNullOrBlank()) {
        Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant))
        return
    }
    if (targetSizePx == null) {
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
            alignment = alignment,
        )
        return
    }
    val request = ImageRequest.Builder(LocalPlatformContext.current)
        .data(url)
        .size(width = targetSizePx, height = targetHeightPx ?: targetSizePx)
        .crossfade(false)
        .build()
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        alignment = alignment,
    )
}
