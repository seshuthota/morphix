package com.morphix.core.designsystem.text

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FormattersTest {

    private val now = 1_700_000_000_000L
    private val minute = 60L * 1_000L
    private val hour = 60L * minute
    private val day = 24L * hour

    @Test
    fun `formatCount compacts thousands millions and billions`() {
        assertNull(Formatters.formatCount(null))
        assertNull(Formatters.formatCount(-5L))
        assertEquals("0", Formatters.formatCount(0L))
        assertEquals("999", Formatters.formatCount(999L))
        assertEquals("1K", Formatters.formatCount(1_000L))
        assertEquals("1.2K", Formatters.formatCount(1_234L))
        assertEquals("999.9K", Formatters.formatCount(999_999L))
        assertEquals("1.2M", Formatters.formatCount(1_284_512L))
        assertEquals("3.4M", Formatters.formatCount(3_400_000L))
        assertEquals("1.2B", Formatters.formatCount(1_200_000_000L))
    }

    @Test
    fun `formatExactCount groups digits with commas`() {
        assertNull(Formatters.formatExactCount(null))
        assertEquals("0", Formatters.formatExactCount(0L))
        assertEquals("999", Formatters.formatExactCount(999L))
        assertEquals("1,234", Formatters.formatExactCount(1_234L))
        assertEquals("1,234,567", Formatters.formatExactCount(1_234_567L))
    }

    @Test
    fun `formatDuration renders minutes or hours with zero padded seconds`() {
        assertNull(Formatters.formatDuration(null))
        assertEquals("0:00", Formatters.formatDuration(0L))
        assertEquals("0:00", Formatters.formatDuration(-4L))
        assertEquals("0:07", Formatters.formatDuration(7L))
        assertEquals("1:05", Formatters.formatDuration(65L))
        assertEquals("12:34", Formatters.formatDuration(754L))
        assertEquals("59:59", Formatters.formatDuration(3_599L))
        assertEquals("1:02:03", Formatters.formatDuration(3_723L))
    }

    @Test
    fun `formatDurationMs converts milliseconds`() {
        assertNull(Formatters.formatDurationMs(null))
        assertEquals("1:05", Formatters.formatDurationMs(65_000L))
        assertEquals("1:02:03", Formatters.formatDurationMs(3_723_000L))
    }

    @Test
    fun `formatRelativeTime picks the largest sensible unit`() {
        assertNull(Formatters.formatRelativeTime(null, nowMillis = now))
        assertEquals("3 days ago", Formatters.formatRelativeTime(null, "3 days ago", now))
        assertEquals("just now", Formatters.formatRelativeTime(now - 30_000L, nowMillis = now))
        assertEquals("1 minute ago", Formatters.formatRelativeTime(now - minute, nowMillis = now))
        assertEquals("5 minutes ago", Formatters.formatRelativeTime(now - 5 * minute, nowMillis = now))
        assertEquals("2 hours ago", Formatters.formatRelativeTime(now - 2 * hour, nowMillis = now))
        assertEquals("1 day ago", Formatters.formatRelativeTime(now - day, nowMillis = now))
        assertEquals("3 days ago", Formatters.formatRelativeTime(now - 3 * day, nowMillis = now))
        assertEquals("1 week ago", Formatters.formatRelativeTime(now - 10 * day, nowMillis = now))
        assertEquals("3 weeks ago", Formatters.formatRelativeTime(now - 25 * day, nowMillis = now))
        assertEquals("1 month ago", Formatters.formatRelativeTime(now - 45 * day, nowMillis = now))
        assertEquals("11 months ago", Formatters.formatRelativeTime(now - 340 * day, nowMillis = now))
        assertEquals("1 year ago", Formatters.formatRelativeTime(now - 400 * day, nowMillis = now))
        assertEquals("3 years ago", Formatters.formatRelativeTime(now - 1_200 * day, nowMillis = now))
    }

    @Test
    fun `formatRelativeTime treats future timestamps as just now`() {
        assertEquals("just now", Formatters.formatRelativeTime(now + 10_000L, nowMillis = now))
    }

    @Test
    fun `formatViews handles zero one and compact counts`() {
        assertNull(Formatters.formatViews(null))
        assertNull(Formatters.formatViews(-1L))
        assertEquals("No views", Formatters.formatViews(0L))
        assertEquals("1 view", Formatters.formatViews(1L))
        assertEquals("2 views", Formatters.formatViews(2L))
        assertEquals("1.2K views", Formatters.formatViews(1_234L))
    }

    @Test
    fun `formatSubscribers hides unknown and zero counts`() {
        assertNull(Formatters.formatSubscribers(null))
        assertNull(Formatters.formatSubscribers(0L))
        assertEquals("1 subscriber", Formatters.formatSubscribers(1L))
        assertEquals("184K subscribers", Formatters.formatSubscribers(184_000L))
    }

    @Test
    fun `formatSpeed trims trailing zeros`() {
        assertEquals("1x", Formatters.formatSpeed(1f))
        assertEquals("0.5x", Formatters.formatSpeed(0.5f))
        assertEquals("0.75x", Formatters.formatSpeed(0.75f))
        assertEquals("1.25x", Formatters.formatSpeed(1.25f))
        assertEquals("2x", Formatters.formatSpeed(2f))
    }
}
