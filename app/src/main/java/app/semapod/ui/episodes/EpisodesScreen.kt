/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.analysis.AnalysisStatesViewModel
import app.semapod.ui.clips.ClipsRoute
import app.semapod.ui.library.LIST_END
import app.semapod.ui.library.LibraryViewModel
import app.semapod.ui.playlists.PlaylistsRoute
import app.semapod.ui.theme.LocalInteraction

/** The Episodes tab: newest of all subscriptions, in progress, downloaded, favorites, history (S1-14). */
@Composable
fun EpisodesRoute(
    playingEpisodeId: Long?,
    actions: EpisodeActions,
    modifier: Modifier = Modifier,
    onOpenPlaylist: (Long) -> Unit = {},
    onOpenAnalysis: () -> Unit = {},
    viewModel: EpisodesViewModel = hiltViewModel(),
    analyses: AnalysisStatesViewModel = hiltViewModel(),
    library: LibraryViewModel = hiltViewModel(),
) {
    var filter by rememberSaveable { mutableStateOf(EpisodeFilter.NEW) }
    val rows by remember(filter) { viewModel.list(filter) }.collectAsStateWithLifecycle(null)
    val activity by analyses.activity.collectAsStateWithLifecycle()
    val refreshing by library.refreshing.collectAsStateWithLifecycle()
    EpisodesScreen(
        filter,
        rows,
        playingEpisodeId,
        actions,
        onFilter = { filter = it },
        modifier = modifier,
        playlists = { PlaylistsRoute(onOpenPlaylist) },
        analysis = { AnalysisStrip(activity, onOpenAnalysis) },
        clips = { ClipsRoute(actions.openClip, actions.playFrom) },
        calendar = { ReleaseCalendarRoute(playingEpisodeId, actions) },
        refresh = Refresh(refreshing, library::refreshAll),
    )
}

@Composable
fun EpisodesScreen(
    filter: EpisodeFilter,
    rows: List<EpisodeListRow>?,
    playingEpisodeId: Long?,
    actions: EpisodeActions,
    onFilter: (EpisodeFilter) -> Unit,
    modifier: Modifier = Modifier,
    playlists: @Composable () -> Unit = {},
    analysis: @Composable () -> Unit = {},
    refresh: Refresh? = null,
    clips: @Composable () -> Unit = {},
    calendar: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(
                rememberScrollState(),
            ).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EpisodeFilter.entries.forEach { f ->
                FilterChip(selected = f == filter, onClick = { onFilter(f) }, label = { Text(stringResource(f.label)) })
            }
        }
        // S5-23: what the analysis does right now, above every list.
        analysis()
        when {
            filter == EpisodeFilter.CALENDAR -> Refreshable(refresh, calendar)

            filter == EpisodeFilter.PLAYLISTS -> playlists()

            filter == EpisodeFilter.CLIPS -> clips()

            rows == null -> Unit

            rows.isEmpty() -> Text(
                stringResource(filter.empty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )

            else -> Refreshable(refresh) {
                val animate = LocalInteraction.current.animations
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
                    items(rows, key = { it.episode.id }) { row ->
                        SwipeableEpisodeRow(
                            row,
                            playing = row.episode.id == playingEpisodeId,
                            actions = actions,
                            // S5-24: rows glide to their new place when one is added, removed or moves.
                            modifier = if (animate) Modifier.animateItem() else Modifier,
                            showPodcast = true,
                        )
                    }
                }
            }
        }
    }
}

/** S5-24: pull down at the top to look for new episodes, when Settings → Gestures & motion allows it. */
class Refresh(val refreshing: Boolean, val onRefresh: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Refreshable(refresh: Refresh?, content: @Composable () -> Unit) {
    val on = refresh != null && LocalInteraction.current.pullToRefresh
    val refreshing = refresh?.refreshing == true
    val state = rememberPullToRefreshState()
    Box(
        Modifier.fillMaxSize().pullToRefresh(refreshing, state, enabled = on) { refresh?.onRefresh?.invoke() },
    ) {
        content()
        if (on) PullToRefreshDefaults.Indicator(state, refreshing, Modifier.align(Alignment.TopCenter))
    }
}

private fun EpisodeFilter.empty() = when (this) {
    EpisodeFilter.NEW -> R.string.episodes_empty_new
    EpisodeFilter.CALENDAR -> R.string.calendar_empty_day
    EpisodeFilter.IN_PROGRESS -> R.string.episodes_empty_in_progress
    EpisodeFilter.DOWNLOADED -> R.string.episodes_empty_downloaded
    EpisodeFilter.ANALYSED -> R.string.episodes_empty_analysed
    EpisodeFilter.FAVORITES -> R.string.episodes_empty_favorites
    EpisodeFilter.PLAYLISTS -> R.string.playlists_empty
    EpisodeFilter.CLIPS -> R.string.clips_empty
    EpisodeFilter.HISTORY -> R.string.episodes_empty_history
}
