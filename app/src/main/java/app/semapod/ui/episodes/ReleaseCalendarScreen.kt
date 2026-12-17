/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ui.library.LIST_END
import kotlinx.coroutines.flow.flowOf
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Episodes → Calendar (S5-38): what the subscribed podcasts released on a day. Opens on today. */
@Composable
internal fun ReleaseCalendarRoute(
    playingEpisodeId: Long?,
    actions: EpisodeActions,
    modifier: Modifier = Modifier,
    viewModel: ReleaseCalendarViewModel = hiltViewModel(),
) {
    val today = viewModel.today()
    var shownMonth by rememberSaveable { mutableStateOf(YearMonth.from(today)) }
    // Null after going to another month: then its latest day with a release is listed.
    var picked by rememberSaveable { mutableStateOf<LocalDate?>(today) }
    val reach by remember { viewModel.reach() }.collectAsStateWithLifecycle(shownMonth..shownMonth)
    val loaded by remember(shownMonth) { viewModel.month(shownMonth) }.collectAsStateWithLifecycle(null)
    // Until the new month is read, the state still holds the last one.
    val month = loaded?.takeIf { it.month == shownMonth }
    val shown = picked ?: month?.latest
    val releases by remember(shown) { shown?.let(viewModel::day) ?: flowOf(null) }
        .collectAsStateWithLifecycle(null)
    ReleaseCalendarScreen(
        CalendarState(month ?: ReleaseMonth(shownMonth), today, shown, reach),
        releases = releases?.takeIf { it.day == shown },
        loading = month == null,
        playingEpisodeId = playingEpisodeId,
        actions = actions,
        onMonth = {
            shownMonth = it
            picked = null
        },
        onDay = { picked = it },
        onToday = {
            shownMonth = YearMonth.from(today)
            picked = today
        },
        modifier = modifier,
    )
}

@Composable
internal fun ReleaseCalendarScreen(
    state: CalendarState,
    releases: DayReleases?,
    playingEpisodeId: Long?,
    actions: EpisodeActions,
    onMonth: (YearMonth) -> Unit,
    onDay: (LocalDate) -> Unit,
    onToday: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
        item(key = "month") { MonthGrid(state, onMonth, onDay, onToday) }
        item(key = "day") {
            when {
                state.shown != null -> DayHeading(state.shown, releases)
                !loading -> Hint(stringResource(R.string.calendar_empty_month))
            }
        }
        items(releases?.rows.orEmpty(), key = { it.episode.id }) { row ->
            SwipeableEpisodeRow(
                row,
                playing = row.episode.id == playingEpisodeId,
                actions = actions,
                showPodcast = true,
            )
        }
    }
}

@Composable
private fun DayHeading(day: LocalDate, releases: DayReleases?) {
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.padding(top = 12.dp)) {
        Text(
            day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() },
        )
        if (releases != null) {
            val count = releases.rows.size
            Hint(
                if (count == 0) {
                    stringResource(R.string.calendar_empty_day)
                } else {
                    pluralStringResource(R.plurals.library_episode_count, count, count)
                },
            )
        }
    }
}

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
)
