package com.morphix.runtime.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Day headings for a list grouped by watch date, as YouTube's history shows them. */
internal object DateGroups {
    private val thisYear = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
    private val otherYear = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

    /** "Today", "Yesterday", a weekday within the last week, then "Nov 3" or "Nov 3, 2025". */
    fun label(at: Long, now: Long, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0 -> "Today"
            days == 1L -> "Yesterday"
            days < 7 -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            day.year == today.year -> day.format(thisYear)
            else -> day.format(otherYear)
        }
    }

    internal fun startOfDay(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()
}
