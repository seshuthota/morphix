package com.morphix.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.morphix.core.model.parseChapters
import com.morphix.core.model.parseTimestamp

private val linkPattern = Regex("(https?://[^\\s]+)|((?:\\d{1,2}:)?\\d{1,2}:\\d{2})")

@Composable
fun DescriptionSection(
    description: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onTimestampClick: (Int) -> Unit,
) {
    if (description.isBlank()) return
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(description, linkColor, onTimestampClick) {
        linkify(description, linkColor, onTimestampClick)
    }
    val long = description.length > 220
    val chapters = remember(description) { parseChapters(description, max = DESCRIPTION_CHAPTER_CHIPS) }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        if (chapters.size >= 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chapters.forEach { chapter ->
                    AssistChip(
                        onClick = { onTimestampClick((chapter.startMs / 1_000L).toInt()) },
                        label = {
                            Text(
                                text = "${formatTimestamp((chapter.startMs / 1_000L).toInt())}  ${chapter.title}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.widthIn(max = 240.dp),
                    )
                }
            }
        }
        // A tinted card that opens in place, like the YouTube description box.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(enabled = long, onClick = onToggleExpanded)
                .padding(12.dp),
        ) {
            Text(
                text = annotated,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (long) {
                Text(
                    text = if (expanded) "Show less" else "Show more",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

private fun linkify(
    text: String,
    linkColor: androidx.compose.ui.graphics.Color,
    onTimestampClick: (Int) -> Unit,
): AnnotatedString {
    val style = TextLinkStyles(
        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
    )
    return buildAnnotatedString {
        var cursor = 0
        linkPattern.findAll(text).forEach { match ->
            if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
            val value = match.value
            if (value.startsWith("http")) {
                withLink(LinkAnnotation.Url(value, style)) { append(value) }
            } else {
                val seconds = parseTimestamp(value)
                if (seconds != null) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "seek:$seconds",
                            styles = style,
                            linkInteractionListener = { onTimestampClick(seconds) },
                        ),
                    ) {
                        append(value)
                    }
                } else {
                    append(value)
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}
