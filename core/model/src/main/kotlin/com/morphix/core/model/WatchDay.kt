package com.morphix.core.model

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** The day something counts for. It ends at 04:00, so a late evening is one day. As days since 1970. */
object WatchDay {
    private const val STARTS_AT_HOUR = 4L

    /** A day counts as watched, and keeps a streak going, from this much play. */
    const val COUNTS_FROM_MS = 60_000L

    fun of(at: LocalDateTime): Long = at.minusHours(STARTS_AT_HOUR).toLocalDate().toEpochDay()

    fun of(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        of(LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), zone))
}
