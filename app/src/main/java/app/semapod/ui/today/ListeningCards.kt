/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.feature.dashboard.RhythmGrid
import app.semapod.feature.dashboard.WeekBars
import app.semapod.sema.core.listening.ListeningStats
import app.semapod.sema.core.listening.Recap
import app.semapod.sema.core.listening.Rhythm
import app.semapod.sema.core.listening.Saved
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.library.HEADLINE
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** The last seven days: how much, compared with the seven before, and a bar per day. */
@Composable
internal fun WeekCard(recap: Recap?, topShow: String?) {
    TodayCard(stringResource(R.string.today_week)) {
        if (recap == null || recap.heardMs < MIN_MS) {
            Muted(stringResource(R.string.today_week_empty))
            return@TodayCard
        }
        var picked by remember { mutableStateOf<Int?>(null) }
        Figure(humanDuration(recap.heardMs).text())
        Muted(facts(recap, topShow).joinToString(" "))
        val locale = LocalConfiguration.current.locales[0]
        val days = remember(recap) {
            (recap.days.lastIndex downTo 0).map { LocalDate.now().minusDays(it.toLong()).dayOfWeek }
        }
        val told = days.mapIndexed { i, d -> d.full(locale) + ": " + duration(recap.days[i]) }
        WeekBars(
            values = recap.days,
            labels = days.map { it.short(locale) },
            description = told.joinToString(),
            picked = picked,
            onPick = { picked = it.takeIf { i -> i != picked } },
        )
        picked?.let { Muted(told[it]) }
    }
}

@Composable
private fun facts(recap: Recap, topShow: String?): List<String> = listOfNotNull(
    pluralStringResource(R.plurals.today_week_episodes, recap.episodes.size, recap.episodes.size),
    topShow?.let { stringResource(R.string.today_week_top, it) },
    (recap.heardMs - recap.beforeMs).takeIf { recap.beforeMs >= MIN_MS }?.let {
        when {
            it >= MIN_MS -> stringResource(R.string.today_week_more, humanDuration(it).text())
            it <= -MIN_MS -> stringResource(R.string.today_week_less, humanDuration(-it).text())
            else -> stringResource(R.string.today_week_same)
        }
    },
    recap.savedMs.takeIf { it >= MIN_MS }?.let { stringResource(R.string.today_week_saved, humanDuration(it).text()) },
)

/** Time saved since the app began to write it down, and what saved it. */
@Composable
internal fun SavedCard(saved: Saved) {
    TodayCard(stringResource(R.string.today_saved)) {
        if (saved.totalMs < MIN_MS) {
            Muted(stringResource(R.string.today_saved_empty))
            return@TodayCard
        }
        Figure(humanDuration(saved.totalMs).text())
        Part(stringResource(R.string.today_saved_speed), saved.speedMs, saved.totalMs)
        Part(stringResource(R.string.today_saved_silence), saved.silenceMs, saved.totalMs)
        Part(stringResource(R.string.today_saved_ads), saved.adMs, saved.totalMs)
    }
}

@Composable
private fun Part(name: String, ms: Long, totalMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(duration(ms), style = MaterialTheme.typography.bodyMedium)
        }
        LinearProgressIndicator(
            progress = { ms.toFloat() / totalMs },
            modifier = Modifier.fillMaxWidth(),
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
    }
}

/** When the listener usually listens, over the last twelve weeks. */
@Composable
internal fun RhythmCard(rhythm: Rhythm) {
    TodayCard(stringResource(R.string.today_rhythm)) {
        val busiest = rhythm.busiest
        if (busiest == null || rhythm.cells.sum() < MIN_MS) {
            Muted(stringResource(R.string.today_rhythm_empty))
            return@TodayCard
        }
        val locale = LocalConfiguration.current.locales[0]
        // Weeks begin on Sunday in some places.
        val days = remember(locale) {
            val first = WeekFields.of(locale).firstDayOfWeek
            (0L until ListeningStats.DAYS).map { first.plus(it) }
        }
        var picked by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        val most = stringResource(
            R.string.today_rhythm_most,
            DayOfWeek.of(busiest.first + 1).full(locale),
            hour(busiest.second, locale),
        )
        Muted(
            picked?.let { (d, h) ->
                val day = days[d]
                val ms = rhythm.cells[(day.value - 1) * ListeningStats.HOURS + h]
                "${day.full(locale)}, ${hour(h, locale)}: ${duration(ms)}"
            } ?: most,
        )
        RhythmGrid(
            rows = days.map { day ->
                val at = (day.value - 1) * ListeningStats.HOURS
                rhythm.cells.subList(at, at + ListeningStats.HOURS)
            },
            days = days.map { it.short(locale) },
            hours = (0 until ListeningStats.HOURS step HOUR_STEP).map { hour(it, locale) },
            description = most,
            picked = picked,
            onPick = { picked = it.takeIf { p -> p != picked } },
        )
    }
}

@Composable
private fun Figure(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium.merge(HEADLINE))

/** [humanDuration] rounds up to a minute; nothing is nothing here. */
@Composable
private fun duration(ms: Long): String =
    if (ms <= 0) stringResource(R.string.duration_min, 0) else humanDuration(ms).text()

private fun DayOfWeek.full(locale: Locale) = getDisplayName(TextStyle.FULL_STANDALONE, locale)

private fun DayOfWeek.short(locale: Locale) = getDisplayName(TextStyle.SHORT_STANDALONE, locale).trimEnd('.')

private fun hour(hour: Int, locale: Locale): String =
    LocalTime.of(hour, 0).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
        .replace('\u202F', ' ') // "6:00 PM" may break at large font sizes

/** Less than a minute is not worth a card. */
private const val MIN_MS = 60_000L
private const val HOUR_STEP = 6
