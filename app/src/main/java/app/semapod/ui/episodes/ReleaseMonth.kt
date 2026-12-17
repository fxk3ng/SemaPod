/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** A month as the release calendar shows it (S5-38): how many episodes came out on each of its days. */
data class ReleaseMonth(val month: YearMonth, val counts: Map<LocalDate, Int> = emptyMap()) {
    /** The latest day with a release: what a month shows until a day is picked. */
    val latest: LocalDate? get() = counts.keys.maxOrNull()

    companion object {
        /** Counts by the day on the listener's clock, not by UTC. */
        fun of(month: YearMonth, timesMs: List<Long>, zone: ZoneId) =
            ReleaseMonth(month, timesMs.groupingBy { day(it, zone) }.eachCount())

        fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

        /** From the start of [first] until before the start of the day after [last]; a day may have 23 or 25 hours. */
        fun span(first: LocalDate, last: LocalDate, zone: ZoneId): LongRange =
            startMs(first, zone) until startMs(last.plusDays(1), zone)

        private fun startMs(day: LocalDate, zone: ZoneId) = day.atStartOfDay(zone).toInstant().toEpochMilli()

        /** The weeks of [month], each starting on [weekStart]; null before its first day and after its last. */
        fun weeks(month: YearMonth, weekStart: DayOfWeek): List<List<LocalDate?>> {
            val week = DayOfWeek.entries.size
            val before = Math.floorMod(month.atDay(1).dayOfWeek.value - weekStart.value, week)
            val days = List(before) { null } + (1..month.lengthOfMonth()).map(month::atDay)
            return days.chunked(week) { it + List(week - it.size) { null } }
        }

        /** The months one can go to: from the first release to today's month, or further if a feed dates ahead. */
        fun reach(firstMs: Long?, lastMs: Long?, today: LocalDate, zone: ZoneId): ClosedRange<YearMonth> {
            val now = YearMonth.from(today)
            val first = firstMs?.let { YearMonth.from(day(it, zone)) } ?: now
            val last = lastMs?.let { YearMonth.from(day(it, zone)) } ?: now
            // A feed with a nonsense date must not open the way to the year 9999.
            val ahead = last.takeIf { ChronoUnit.MONTHS.between(now, it) <= MONTHS_AHEAD } ?: now
            return minOf(first, now)..maxOf(ahead, now)
        }

        private const val MONTHS_AHEAD = 12
    }
}

/** What the month grid shows, and where one can go from it. */
data class CalendarState(
    val month: ReleaseMonth,
    val today: LocalDate,
    /** The day whose episodes are listed. */
    val shown: LocalDate?,
    val reach: ClosedRange<YearMonth>,
)
