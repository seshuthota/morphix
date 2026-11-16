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

    /**
     * The feed card's meta line, as in the YouTube app: "▷ 1.1K  17h ago", with no dots. A live
     * stream's count is viewers, so it reads "1.2K watching".
     */
    fun feedSubtitle(
        video: VideoItem,
        showViews: Boolean,
        showUploadDate: Boolean,
    ): String? {
        val parts = buildList {
            if (showViews) {
                Formatters.formatCount(video.viewCount)?.let { add(if (video.isLive) "$it watching" else "▷ $it") }
            }
            if (showUploadDate && !video.isLive) {
                Formatters.formatRelativeTime(video.uploadedAt, video.uploadDateText)?.let { add(it) }
            }
        }
        // Each part keeps its own words together, so a wrap falls between parts ("5 / days ago" never).
        return if (parts.isEmpty()) null else parts.joinToString("  ") { it.replace(' ', '\u00A0') }
    }

    /** Duration badge text, or `null` for live streams and videos without a known duration. */
    fun durationLabel(video: VideoItem): String? {
        if (video.isLive) return null
        return Formatters.formatDuration(video.durationSec)
    }
}
