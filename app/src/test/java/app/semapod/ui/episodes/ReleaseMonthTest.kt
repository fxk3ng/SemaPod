/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class ReleaseMonthTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 12, 12)

    private fun ms(utc: String) = Instant.parse(utc).toEpochMilli()

    @Test
    fun anEpisodeBelongsToTheDayOnTheListenersClock() {
        val month = ReleaseMonth.of(
            YearMonth.of(2026, 12),
            listOf(ms("2026-12-11T23:30:00Z"), ms("2026-12-12T22:59:59Z"), ms("2026-12-12T23:00:00Z")),
            berlin,
        )
        assertEquals(mapOf(today to 2, today.plusDays(1) to 1), month.counts)
        assertEquals(today.plusDays(1), month.latest)
        assertNull(ReleaseMonth(YearMonth.of(2026, 12)).latest)
    }

    @Test
    fun theDaysOfTheClockChangeHaveTheirRealLength() {
        fun hours(day: LocalDate) = ReleaseMonth.span(day, day, berlin).let { (it.last + 1 - it.first) / 3_600_000 }
        assertEquals(
            listOf(23L, 24L, 25L),
            listOf("2026-03-29", "2026-12-12", "2026-10-25").map {
                hours(LocalDate.parse(it))
            },
        )
    }

    @Test
    fun weeksStartWhereTheCountryStartsThem() {
        val month = YearMonth.of(2026, 12) // the 1st is a Tuesday
        val monday = ReleaseMonth.weeks(month, DayOfWeek.MONDAY)
        val sunday = ReleaseMonth.weeks(month, DayOfWeek.SUNDAY)
        assertEquals(listOf(null, 1, 2, 3, 4, 5, 6), monday.first().map { it?.dayOfMonth })
        assertEquals(listOf(null, null, 1, 2, 3, 4, 5), sunday.first().map { it?.dayOfMonth })
        (monday + sunday).forEach { assertEquals(7, it.size) }
        assertEquals((1..31).toList(), monday.flatten().filterNotNull().map { it.dayOfMonth })
        assertEquals(4, ReleaseMonth.weeks(YearMonth.of(2027, 2), DayOfWeek.MONDAY).size) // exactly four weeks
    }

    @Test
    fun oneCanGoFromTheFirstReleaseToThisMonthOrAnnouncedOnes() {
        val now = YearMonth.of(2026, 12)
        val first = ms("2019-05-04T10:00:00Z")
        assertEquals(YearMonth.of(2019, 5)..now, ReleaseMonth.reach(first, ms("2026-11-02T10:00:00Z"), today, berlin))
        assertEquals(
            YearMonth.of(2027, 1),
            ReleaseMonth.reach(first, ms("2027-01-02T10:00:00Z"), today, berlin).endInclusive,
        )
        assertEquals(now, ReleaseMonth.reach(first, ms("2999-01-02T10:00:00Z"), today, berlin).endInclusive)
        assertEquals(now..now, ReleaseMonth.reach(null, null, today, berlin))
    }
}
