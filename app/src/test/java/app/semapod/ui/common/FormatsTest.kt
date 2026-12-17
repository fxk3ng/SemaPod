/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class FormatsTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private fun at(y: Int, m: Int, d: Int, h: Int = 12) =
        ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun daysCountByCalendarDayInTheListenersZone() {
        val now = at(2026, 12, 7, h = 0) // just after midnight
        assertEquals(DayAgo.Today, DayAgo.of(at(2026, 12, 7, h = 0), now, zone))
        assertEquals(DayAgo.Yesterday, DayAgo.of(at(2026, 12, 6, h = 23), now, zone))
        assertEquals(DayAgo.ThisWeek(LocalDate.of(2026, 12, 1)), DayAgo.of(at(2026, 12, 1), now, zone))
        assertEquals(DayAgo.ThisYear(LocalDate.of(2026, 11, 30)), DayAgo.of(at(2026, 11, 30), now, zone))
        assertEquals(DayAgo.Older(LocalDate.of(2025, 12, 30)), DayAgo.of(at(2025, 12, 30), now, zone))
        assertEquals(DayAgo.Today, DayAgo.of(at(2026, 12, 8), now, zone)) // a feed's clock ahead of ours
    }

    @Test
    fun durationsRoundToWholeMinutes() {
        assertEquals(HumanDuration(1, 52), humanDuration(112 * 60_000L))
        assertEquals(HumanDuration(0, 1), humanDuration(10_000))
        assertEquals(HumanDuration(2, 0), humanDuration(2 * 3_600_000L + 20_000))
        assertEquals(HumanDuration(0, 45), humanDuration(44 * 60_000L + 31_000))
    }
}
