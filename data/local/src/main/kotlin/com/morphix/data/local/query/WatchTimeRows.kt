package com.morphix.data.local.query

import com.morphix.core.api.Row
import com.morphix.core.api.WatchPeriod
import com.morphix.core.model.WatchDay

/** The time one video was played on one day, with what is known about the video. */
internal data class WatchedOnDay(val day: Long, val playedMs: Long, val video: Row.Video)

/** Adds up [WatchedOnDay] entries into the rows of the watch time sources. */
internal object WatchTimeRows {

    /** Channels by time, longest first. A video whose channel is unknown is in none. */
    fun channels(entries: List<WatchedOnDay>, limit: Int): List<Row.Channel> {
        // Not every entry knows the channel's id (a handle URL has none), so a name can stand for it.
        val idByName = entries.mapNotNull { (_, _, video) ->
            video.channelId?.let { id -> video.channelName?.key()?.let { it to id } }
        }.toMap()
        return entries.groupBy { (_, _, video) ->
            video.channelId ?: video.channelName?.key()?.let { idByName[it] ?: it }
        }.mapNotNull { (key, group) ->
            if (key == null) return@mapNotNull null
            val videos = group.map { it.video }
            val url = videos.firstNotNullOfOrNull { it.channelUrl }
                ?: videos.firstNotNullOfOrNull { it.channelId }?.let { "https://www.youtube.com/channel/$it" }
                ?: return@mapNotNull null
            Row.Channel(
                id = key,
                url = url,
                name = videos.firstNotNullOfOrNull { it.channelName } ?: return@mapNotNull null,
                avatarUrl = videos.firstNotNullOfOrNull { it.channelAvatarUrl },
                playedMs = group.sumOf { it.playedMs },
            )
        }.sortedByDescending { it.playedMs }.take(limit)
    }

    /**
     * Every day of [period] up to [today], oldest first, also the days without play. No rows at all
     * when there is nothing to show: no play in the period and no streak.
     */
    fun days(entries: List<WatchedOnDay>, period: WatchPeriod, today: Long): List<Row.Day> {
        val byDay = entries.groupBy { it.day }
        val played = byDay.mapValues { (_, group) -> group.sumOf { it.playedMs } }
        fun streakUpTo(day: Long): Int {
            val counts = { at: Long -> (played[at] ?: 0L) >= WatchDay.COUNTS_FROM_MS }
            var at = if (day == today && !counts(day)) day - 1 else day
            var streak = 0
            while (counts(at)) {
                streak++
                at--
            }
            return streak
        }
        val rows = (today - period.days + 1..today).map { day ->
            Row.Day(
                day = day,
                playedMs = played[day] ?: 0L,
                videoCount = byDay[day].orEmpty().distinctBy { it.video.id }.size,
                streak = streakUpTo(day),
            )
        }
        return if (rows.all { it.playedMs == 0L } && rows.last().streak == 0) emptyList() else rows
    }

    private fun String.key(): String? = trim().lowercase().takeIf { it.isNotEmpty() }
}
