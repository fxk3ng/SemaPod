/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.analysis

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.R
import app.semapod.feature.transcript.stageLabel
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.AnalysedEpisode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Every episode's analysis state, once for the whole app (one WorkManager query, not one per row). */
@HiltViewModel
class AnalysisStatesViewModel @Inject constructor(scheduler: AnalysisScheduler, db: SemaPodDatabase) : ViewModel() {
    val states: StateFlow<Map<Long, AnalysisState>> =
        scheduler.states().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyMap())

    /** S5-23: what the SEM holds per analysed episode, for the badge in every list. */
    val analysed: StateFlow<Map<Long, AnalysedEpisode>> = db.analysisOverviewDao().observeAnalysed()
        .map { list -> list.associateBy { it.episodeId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyMap())

    /** S5-23: the strip over the Episodes tab: what runs now (with its episode's title) and what waits. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val activity: StateFlow<AnalysisActivity?> = states.map(AnalysisActivity::of).distinctUntilChanged()
        .flatMapLatest { activity ->
            val id = activity?.runningEpisodeId ?: return@flatMapLatest flowOf(activity)
            db.episodeListDao().observeEpisode(id).map { activity.copy(title = it?.episode?.title) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    private companion object {
        const val STOP_MS = 5_000L
    }
}

/** "Analysing: listening for ad breaks · 13 %", "Analysis waiting", or null when nothing is going on (S1-20). */
@Composable
fun analysisProgress(state: AnalysisState?): String? = when (state) {
    is AnalysisState.Running -> stringResource(
        R.string.analysis_row_running,
        state.stage?.let { stringResource(stageLabel(it)) } ?: stringResource(R.string.analysis_state_starting),
        (state.overall * PERCENT).toInt(),
    )

    AnalysisState.Waiting -> stringResource(R.string.analysis_row_waiting)

    AnalysisState.Idle, AnalysisState.Done, AnalysisState.Failed, null -> null
}

private const val PERCENT = 100
