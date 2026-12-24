package com.morphix.assistant

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import com.morphix.agent.TimedVideo
import com.morphix.core.model.parseTimestamp

private val MARKS = Regex("""\*\*(.+?)\*\*|(?<![\d:])(?:\d{1,2}:)?\d{1,3}:\d{2}(?![\d:])""")
private val HEADING = Regex("""^#{1,6}\s+(.+)$""", RegexOption.MULTILINE)
private val BULLET = Regex("""^(\s*)[*-]\s+""", RegexOption.MULTILINE)

/**
 * An answer as the user sees it: bold words and bullets instead of their marks, and in an answer
 * [about] a video every time inside it is a link that calls [onOpenAt].
 */
internal fun answerText(
    text: String,
    about: TimedVideo?,
    linkColor: Color,
    onOpenAt: (videoId: String, positionMs: Long) -> Unit,
): AnnotatedString {
    val plain = text.replace(HEADING, "**$1**").replace(BULLET, "$1• ")
    return buildAnnotatedString { marked(plain, about, linkColor, onOpenAt) }
}

private fun AnnotatedString.Builder.marked(
    text: String,
    about: TimedVideo?,
    linkColor: Color,
    onOpenAt: (videoId: String, positionMs: Long) -> Unit,
) {
    var cursor = 0
    MARKS.findAll(text).forEach { match ->
        append(text.substring(cursor, match.range.first))
        cursor = match.range.last + 1
        val bold = match.groupValues[1]
        val seconds = parseTimestamp(match.value)
        when {
            // A time may stand inside bold words.
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { marked(bold, about, linkColor, onOpenAt) }

            about != null && seconds != null && seconds <= about.durationSec -> withLink(
                LinkAnnotation.Clickable(
                    tag = "time:$seconds",
                    styles = TextLinkStyles(SpanStyle(color = linkColor, fontWeight = FontWeight.SemiBold)),
                    linkInteractionListener = { onOpenAt(about.id, seconds * 1_000L) },
                ),
            ) { append(match.value) }

            else -> append(match.value)
        }
    }
    append(text.substring(cursor))
}
