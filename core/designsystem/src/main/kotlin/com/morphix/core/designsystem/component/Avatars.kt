package com.morphix.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.morphix.core.designsystem.image.MorphixAsyncImage

/**
 * Circular channel image with an initial-letter fallback.
 *
 * Shared by cards, rows, headers and comments so every avatar in the app has the same size
 * semantics and the same decode budget.
 */
@Composable
fun ChannelAvatar(
    url: String?,
    name: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    borderColor: Color? = null,
) {
    val sizePx = with(LocalDensity.current) { size.roundToPx() }
    val base = modifier
        .size(size)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .let {
            if (borderColor != null) {
                it.border(width = size / 24, color = borderColor, shape = CircleShape)
            } else {
                it
            }
        }
    Box(modifier = base, contentAlignment = Alignment.Center) {
        val initial = name?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
        if (initial != null) {
            Text(
                text = initial,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Without a picture the image draws its own plain box, which would cover the letter.
        if (!url.isNullOrBlank()) {
            MorphixAsyncImage(
                url = url,
                contentDescription = name,
                modifier = Modifier.size(size),
                targetSizePx = sizePx,
            )
        }
    }
}
