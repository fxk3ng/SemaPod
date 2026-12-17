/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.semapod.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** A month (S5-38): a dot for each episode released on a day, up to three. A swipe or the arrows change the month. */
@Composable
internal fun MonthGrid(
    state: CalendarState,
    onMonth: (YearMonth) -> Unit,
    onDay: (LocalDate) -> Unit,
    onToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val month = state.month.month
    val go by rememberUpdatedState { by: Long ->
        month.plusMonths(by).takeIf { it in state.reach }?.let(onMonth) ?: Unit
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp).pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(
                onDragStart = { moved = 0f },
                onDragEnd = {
                    if (moved > SWIPE.toPx()) {
                        go(-1)
                    } else if (moved < -SWIPE.toPx()) {
                        go(1)
                    }
                },
            ) { _, by -> moved += by }
        },
    ) {
        MonthBar(state, locale, { go(it) }, onToday)
        val start = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
        WeekDays(start, locale)
        ReleaseMonth.weeks(month, start).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (day != null) Day(day, state, locale, onDay)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthBar(state: CalendarState, locale: Locale, onGo: (Long) -> Unit, onToday: () -> Unit) {
    val month = state.month.month
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            month.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMM"), locale)),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
        )
        if (state.shown != state.today) {
            TextButton(onClick = onToday) { Text(stringResource(R.string.date_today)) }
        }
        IconButton(onClick = { onGo(-1) }, enabled = month > state.reach.start) {
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                stringResource(R.string.calendar_previous),
                Modifier.rotate(HALF_TURN),
            )
        }
        IconButton(onClick = { onGo(1) }, enabled = month < state.reach.endInclusive) {
            Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.calendar_next))
        }
    }
}

/** For the eye only: a screen reader hears the weekday with each day. */
@Composable
private fun WeekDays(start: DayOfWeek, locale: Locale) {
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        DayOfWeek.entries.indices.forEach { i ->
            Text(
                start.plus(i.toLong()).getDisplayName(TextStyle.SHORT_STANDALONE, locale).trimEnd('.'),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Day(day: LocalDate, state: CalendarState, locale: Locale, onDay: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val count = state.month.counts[day] ?: 0
    val selected = day == state.shown
    val ink = when {
        selected -> colors.onPrimary
        count > 0 -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val description = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)) + ", " +
        pluralStringResource(R.plurals.library_episode_count, count, count)
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = DAY).padding(1.dp).clip(shape)
            .then(if (selected) Modifier.background(colors.primary) else Modifier)
            .then(if (day == state.today) Modifier.border(BorderStroke(1.dp, colors.primary), shape) else Modifier)
            .selectable(selected, role = Role.Button) { onDay(day) }
            .semantics { contentDescription = description },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            day.dayOfMonth.toString(),
            Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.bodyMedium,
            color = ink,
        )
        Row(Modifier.height(DOT + 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            repeat(minOf(count, DOTS)) {
                Box(Modifier.size(DOT).background(if (selected) colors.onPrimary else colors.primary, CircleShape))
            }
        }
    }
}

private const val DOTS = 3
private const val HALF_TURN = 180f
private val DOT = 5.dp
private val DAY = 50.dp
private val SWIPE = 48.dp
