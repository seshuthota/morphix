package com.morphix.core.designsystem.text

import com.morphix.core.model.VideoItem

/**
 * Video specific strings derived from a [VideoItem].
 *
 * Kept apart from [Formatters] because it knows the domain model: every card style and the
 * mini player build their labels from the same helpers, so the wording never drifts between
 * screens.
 */
object VideoUiText {

    /** Joins the enabled metadata segments with ` · `: `1.2M views · 3 days ago`. */
    fun subtitle(
        video: VideoItem,
        showViews: Boolean,
        showUploadDate: Boolean,
    ): String? {
        val parts = buildList {
            if (showViews) {
                Formatters.formatViews(video.viewCount)?.let { add(it) }
            }
            if (showUploadDate) {
                Formatters.formatRelativeTime(video.uploadedAt, video.uploadDateText)?.let { add(it) }
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    /** Duration badge text, or `null` for live streams and videos without a known duration. */
    fun durationLabel(video: VideoItem): String? {
        if (video.isLive) return null
        return Formatters.formatDuration(video.durationSec)
    }
}
