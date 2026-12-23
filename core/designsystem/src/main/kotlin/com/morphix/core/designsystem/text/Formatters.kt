package com.morphix.core.designsystem.text

import kotlin.math.roundToInt

/**
 * Pure text formatting for counts, durations and relative times.
 *
 * Everything here is locale independent and free of Android/Compose dependencies, so screens,
 * previews and unit tests all see identical output.
 */
object Formatters {

    private const val SECOND_MS = 1_000L
    private const val MINUTE_MS = 60L * SECOND_MS
    private const val HOUR_MS = 60L * MINUTE_MS
    private const val DAY_MS = 24L * HOUR_MS

    /**
     * Compact count for tight spaces: `999`, `1.2K`, `3.4M`, `1.2B`.
     *
     * Values below one thousand are printed as-is, values above are truncated (never rounded up)
     * to one decimal so a badge never claims more than the real number. Negative or `null` input
     * yields `null` so callers can drop the segment entirely.
     */
    fun formatCount(value: Long?): String? {
        if (value == null || value < 0L) return null
        return when {
            value < 1_000L -> groupDigits(value)
            value < 1_000_000L -> compact(value, 1_000L, "K")
            value < 1_000_000_000L -> compact(value, 1_000_000L, "M")
            else -> compact(value, 1_000_000_000L, "B")
        }
    }

    /** Count with thousands separators, for contexts that want the exact number (`1,234`). */
    fun formatExactCount(value: Long?): String? {
        if (value == null || value < 0L) return null
        return groupDigits(value)
    }

    /**
     * Clock style duration: `0:07`, `1:05`, `1:02:03`.
     *
     * Returns `null` when no duration is known; negative values clamp to `0:00`.
     */
    fun formatDuration(seconds: Long?): String? {
        if (seconds == null) return null
        val total = seconds.coerceAtLeast(0L)
        val hours = total / 3_600L
        val minutes = (total % 3_600L) / 60L
        val remainingSeconds = total % 60L
        return if (hours > 0L) {
            "$hours:${minutes.twoDigits()}:${remainingSeconds.twoDigits()}"
        } else {
            "$minutes:${remainingSeconds.twoDigits()}"
        }
    }

    /** Convenience wrapper around [formatDuration] for millisecond inputs. */
    fun formatDurationMs(millis: Long?): String? {
        if (millis == null) return null
        return formatDuration(millis.coerceAtLeast(0L) / SECOND_MS)
    }

    /** Time spent watching: `3 h 20 min`, `45 min`, and `under 1 min` for a little. */
    fun formatWatchTime(millis: Long): String {
        val minutes = millis.coerceAtLeast(0L) / MINUTE_MS
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            millis <= 0L -> "0 min"
            minutes == 0L -> "under 1 min"
            hours == 0L -> "$minutes min"
            rest == 0L -> "$hours h"
            else -> "$hours h $rest min"
        }
    }

    /**
     * Relative age such as `just now`, `5 minutes ago`, `3 days ago`, `2 years ago`.
     *
     * [fallbackText] is returned for a missing (`null`/non-positive) timestamp, which is what the
     * feed uses for entries that only carry a pre-formatted date string.
     */
    fun formatRelativeTime(
        epochMillis: Long?,
        fallbackText: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? {
        if (epochMillis == null || epochMillis <= 0L) return fallbackText
        val elapsed = nowMillis - epochMillis
        if (elapsed < MINUTE_MS) return "just now"
        val minutes = elapsed / MINUTE_MS
        if (minutes < 60L) return ago(minutes, "minute")
        val hours = elapsed / HOUR_MS
        if (hours < 24L) return ago(hours, "hour")
        val days = elapsed / DAY_MS
        if (days < 7L) return ago(days, "day")
        if (days < 30L) return ago(days / 7L, "week")
        if (days < 365L) return ago(days / 30L, "month")
        return ago(days / 365L, "year")
    }

    /** `No views`, `1 view`, `1.2K views`. `null` when the count is unknown. */
    fun formatViews(viewCount: Long?): String? = when {
        viewCount == null || viewCount < 0L -> null
        viewCount == 0L -> "No views"
        viewCount == 1L -> "1 view"
        else -> "${formatCount(viewCount)} views"
    }

    /** `1 subscriber`, `1.2M subscribers`. `null` when the count is unknown or zero. */
    fun formatSubscribers(subscriberCount: Long?): String? = when {
        subscriberCount == null || subscriberCount <= 0L -> null
        subscriberCount == 1L -> "1 subscriber"
        else -> "${formatCount(subscriberCount)} subscribers"
    }

    /** Playback speed: `1x`, `1.5x`, `0.75x`. */
    fun formatSpeed(speed: Float): String {
        val safeSpeed = if (speed.isFinite()) speed.coerceAtLeast(0f) else 1f
        val hundredths = (safeSpeed * 100f).roundToInt()
        val whole = hundredths / 100
        val fraction = hundredths % 100
        return when {
            fraction == 0 -> "${whole}x"
            fraction % 10 == 0 -> "$whole.${fraction / 10}x"
            else -> "$whole.${fraction.toString().padStart(2, '0')}x"
        }
    }

    private fun compact(value: Long, divisor: Long, suffix: String): String {
        val whole = value / divisor
        val fraction = (value % divisor) * 10L / divisor
        return if (fraction == 0L) "$whole$suffix" else "$whole.$fraction$suffix"
    }

    private fun groupDigits(value: Long): String {
        val digits = value.toString()
        val builder = StringBuilder(digits.length + digits.length / 3)
        digits.forEachIndexed { index, digit ->
            if (index > 0 && (digits.length - index) % 3 == 0) builder.append(',')
            builder.append(digit)
        }
        return builder.toString()
    }

    private fun Long.twoDigits(): String = if (this < 10L) "0$this" else toString()

    private fun ago(count: Long, unit: String): String =
        if (count == 1L) "1 $unit ago" else "$count ${unit}s ago"
}
