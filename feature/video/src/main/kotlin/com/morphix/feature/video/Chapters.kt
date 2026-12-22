package com.morphix.feature.video

import com.morphix.core.model.Chapter
import com.morphix.core.model.coveredMs
import com.morphix.core.model.partIsDone
import java.util.Locale

/** One chapter the user asked to save, with the end the next chapter or the video supplies. */
data class ChapterSave(val startMs: Long, val endMs: Long?, val title: String)

/** The next chapter's start, or the video's length when this is the last chapter. */
fun Chapter.toSave(chapters: List<Chapter>, durationSec: Long?): ChapterSave {
    val index = chapters.indexOfFirst { it.startMs == startMs }
    val end = chapters.getOrNull(index + 1)?.startMs ?: durationSec?.times(1_000L)
    return ChapterSave(startMs, end, title)
}

/** How many description timestamps the chips under the description show. The full list is uncapped. */
const val DESCRIPTION_CHAPTER_CHIPS = 12

/** `m:ss` or `h:mm:ss`, matching the timestamp style used in descriptions. */
fun formatTimestamp(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val rest = safe % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, rest)
    }
}

/**
 * Chapters whose own stretch is 90% played, plus starts ticked by hand.
 * A jump into a later chapter does not mark the ones it skipped. Fewer than two chapters mark nothing.
 */
fun doneChapterStarts(
    chapters: List<Chapter>,
    spans: List<Pair<Long, Long>>,
    durationMs: Long?,
    handDone: Set<Long> = emptySet(),
): Set<Long> {
    if (chapters.size < 2) return emptySet()
    return chapters.mapIndexedNotNull { index, chapter ->
        val end = chapters.getOrNull(index + 1)?.startMs ?: durationMs
        val played = end != null && partIsDone(coveredMs(spans, chapter.startMs, end), chapter.startMs, end)
        if (played || chapter.startMs in handDone) chapter.startMs else null
    }.toSet()
}

/** The chapter a position falls in, or null before the first chapter starts. Chapters are in start order. */
fun chapterAt(chapters: List<Chapter>, positionMs: Long): Chapter? =
    chapters.lastOrNull { it.startMs <= positionMs }

/**
 * Where "previous chapter" goes: restart the current chapter when the position is more than
 * [restartWindowMs] into it, otherwise go back to the previous chapter (or the start).
 */
fun previousChapterTarget(chapters: List<Chapter>, positionMs: Long, restartWindowMs: Long = 3_000L): Long {
    if (chapters.isEmpty()) return 0L
    val index = chapters.indexOfLast { it.startMs <= positionMs }
    if (index < 0) return 0L
    val start = chapters[index].startMs
    return if (positionMs - start > restartWindowMs) start else chapters.getOrNull(index - 1)?.startMs ?: 0L
}

/**
 * Index of the chapters block in the video page's scrolling list, or null when that block is not
 * shown. Must stay in step with the items [VideoScreen] actually emits.
 */
internal fun chaptersListIndex(
    sections: List<VideoSectionId>,
    chapterCount: Int,
    descriptionInline: Boolean,
    queueSize: Int,
    relatedSize: Int,
): Int? {
    if (chapterCount < 2 || VideoSectionId.Chapters !in sections) return null
    var index = 0
    for (section in sections) {
        if (section == VideoSectionId.Chapters) return index
        index += when (section) {
            VideoSectionId.Player -> 0
            VideoSectionId.Description -> if (descriptionInline) 1 else 0
            VideoSectionId.Related -> (if (queueSize > 0) 1 + queueSize else 0) + relatedSize
            VideoSectionId.VideoInfo, VideoSectionId.Comments -> 1
            VideoSectionId.Chapters -> 0
        }
    }
    return null
}
