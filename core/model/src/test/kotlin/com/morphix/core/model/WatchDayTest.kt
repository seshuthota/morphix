package com.morphix.core.model

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WatchDayTest {
    @Test
    fun `a day ends at four in the morning`() {
        val monday = LocalDate.of(2026, 12, 21).toEpochDay()
        assertEquals(monday, WatchDay.of(LocalDateTime.of(2026, 12, 21, 4, 0)))
        assertEquals(monday, WatchDay.of(LocalDateTime.of(2026, 12, 22, 3, 59)))
        assertEquals(monday + 1, WatchDay.of(LocalDateTime.of(2026, 12, 22, 4, 0)))
    }
}
