package com.morphix.ml.segments

import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToLong

/** One caption cue. Times are milliseconds into the video. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** Where one cue sits in the joined transcript. */
data class CueRange(val startCodePoint: Int, val endCodePoint: Int, val startMs: Long, val endMs: Long)

/**
 * The normalized cues joined by single spaces, with each cue's code-point range so a span of
 * characters maps back to playback time.
 */
class Transcript(val text: String, val cues: List<CueRange>) {
    val length: Int = text.codePointCount(0, text.length)
    private val cueEnds = IntArray(cues.size) { cues[it].endCodePoint }

    /** Playback time at code point [character]; an end boundary leans on the cue before a gap. */
    fun timeAt(character: Int, endBoundary: Boolean): Long {
        if (cues.isEmpty()) return 0
        val bounded = character.coerceIn(0, length)
        var low = 0
        var high = cueEnds.lastIndex
        while (low < high) {
            val middle = (low + high) ushr 1
            if (bounded < cueEnds[middle]) high = middle else low = middle + 1
        }
        var range = cues[low]
        if (endBoundary && bounded <= range.startCodePoint && low > 0) range = cues[low - 1]
        val span = (range.endCodePoint - range.startCodePoint).coerceAtLeast(1)
        val fraction = ((bounded - range.startCodePoint).toDouble() / span).coerceIn(0.0, 1.0)
        return (range.startMs + fraction * (range.endMs - range.startMs)).roundToLong()
    }

    companion object {
        fun of(cues: List<Cue>): Transcript {
            val text = StringBuilder()
            val ranges = mutableListOf<CueRange>()
            var cursor = 0
            for (cue in cues.sortedBy { it.startMs }) {
                val normalized = normalizeCaption(cue.text)
                if (normalized.isEmpty()) continue
                if (text.isNotEmpty()) {
                    text.append(' ')
                    cursor++
                }
                val start = cursor
                text.append(normalized)
                cursor += normalized.codePointCount(0, normalized.length)
                ranges += CueRange(start, cursor, cue.startMs, maxOf(cue.endMs, cue.startMs))
            }
            return Transcript(text.toString(), ranges)
        }
    }
}

/**
 * The text form the model was trained on: lowercase, single spaces, links as `URL_TOKEN` and
 * numbers as `NUMBER_TOKEN`.
 */
fun normalizeCaption(text: String): String {
    val lowered = text.replace(WHITESPACE, " ").trim().lowercase(Locale.ROOT)
    val replaced = lowered.replace(URL, "URL_TOKEN").replace(NUMBER, "NUMBER_TOKEN")
    val placeholders = replaced.replace(PLACEHOLDER) { it.value.uppercase(Locale.ROOT) }
    return Normalizer.normalize(placeholders, Normalizer.Form.NFC)
}

// No (?U) flag: Android's ICU regex engine rejects it (and is Unicode-aware already).
private val WHITESPACE = Regex("\\s+")
private val URL = Regex("(?i)\\b(?:https?://|www\\.)\\S+|\\b\\S+\\.(?:com|net|org)\\S*")
private val NUMBER = Regex("\\b\\d+(?:[.,:]\\d+)*\\b")
private val PLACEHOLDER = Regex("(?i)\\b(?:url_token|number_token)\\b")

/** Cues from a WebVTT file. Tags are dropped, and a line repeated from the cue before is skipped. */
fun parseWebVtt(source: String): List<Cue> {
    val cues = mutableListOf<Cue>()
    var previousLines = emptyList<String>()
    val blocks = source.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n{2,}"))
    for (block in blocks) {
        val lines = block.lines()
        val timing = lines.indexOfFirst { "-->" in it }
        if (timing < 0) continue
        val parts = lines[timing].split("-->")
        val start = vttTime(parts[0].trim()) ?: continue
        val end = vttTime(parts[1].trim().substringBefore(' ')) ?: continue
        val textLines = lines.drop(timing + 1)
            .map { decodeEntities(it.replace(TAG, "")).trim() }
            .filter { it.isNotEmpty() }
        // Auto-generated captions repeat the previous line before adding the next one.
        val fresh = textLines.filterNot { it in previousLines }
        previousLines = textLines
        if (fresh.isEmpty()) continue
        cues += Cue(start, end, fresh.joinToString(" "))
    }
    return cues
}

private val TAG = Regex("<[^>]*>")

/** The entities YouTube emits in caption text. `&amp;` is decoded last so `&amp;lt;` stays literal. */
private fun decodeEntities(text: String): String = text
    .replace("&nbsp;", " ")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&#x27;", "'")
    .replace("&amp;", "&")

private fun vttTime(value: String): Long? {
    val parts = value.split(':')
    val seconds = parts.lastOrNull()?.replace(',', '.')?.toDoubleOrNull() ?: return null
    val minutes = parts.getOrNull(parts.size - 2)?.toLongOrNull() ?: 0
    val hours = if (parts.size >= 3) parts[parts.size - 3].toLongOrNull() ?: return null else 0
    return ((hours * 3600 + minutes * 60) * 1000 + seconds * 1000).roundToLong()
}
