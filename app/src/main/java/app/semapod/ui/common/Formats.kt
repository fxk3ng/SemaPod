/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import app.semapod.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** How far back a day lies, for "Today", "Yesterday", a weekday, or a date (S1-21). */
sealed interface DayAgo {
    data object Today : DayAgo

    data object Yesterday : DayAgo

    /** Within the last week: the weekday reads faster than a date. */
    data class ThisWeek(val date: LocalDate) : DayAgo

    data class ThisYear(val date: LocalDate) : DayAgo

    data class Older(val date: LocalDate) : DayAgo

    companion object {
        fun of(epochMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): DayAgo {
            val day = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val days = today.toEpochDay() - day.toEpochDay()
            return when {
                days <= 0 -> Today
                days == 1L -> Yesterday
                days < WEEK -> ThisWeek(day)
                day.year == today.year -> ThisYear(day)
                else -> Older(day)
            }
        }

        private const val WEEK = 7
    }
}

/** "Today", "Yesterday", "Tuesday", "4 Dec", "4 Dec 2025", in the phone's language. */
@Composable
fun relativeDay(epochMs: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return when (val d = remember(epochMs) { DayAgo.of(epochMs, System.currentTimeMillis()) }) {
        DayAgo.Today -> stringResource(R.string.date_today)
        DayAgo.Yesterday -> stringResource(R.string.date_yesterday)
        is DayAgo.ThisWeek -> d.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
        is DayAgo.ThisYear -> d.date.format(DateTimeFormatter.ofPattern(dayMonthPattern(locale), locale))
        is DayAgo.Older -> d.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    }
}

/** "4 Dec" in German and English (UK) order, "Dec 4" in US English. */
private fun dayMonthPattern(locale: Locale) = if (locale.country == "US") "MMM d" else "d MMM"

/** Whole minutes and hours: "45 min", "1 h 52 min", "2 h"; under a minute "1 min". */
fun humanDuration(ms: Long): HumanDuration {
    val totalMin = ((ms + HALF_MIN) / MIN).coerceAtLeast(1)
    return HumanDuration((totalMin / MIN_PER_H).toInt(), (totalMin % MIN_PER_H).toInt())
}

data class HumanDuration(val hours: Int, val minutes: Int)

@Composable
fun HumanDuration.text(): String = when {
    hours == 0 -> stringResource(R.string.duration_min, minutes)
    minutes == 0 -> stringResource(R.string.duration_h, hours)
    else -> stringResource(R.string.duration_h_min, hours, minutes)
}

private const val MIN = 60_000L
private const val HALF_MIN = 30_000L
private const val MIN_PER_H = 60
