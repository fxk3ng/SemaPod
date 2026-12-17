/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.sema.analysis.AnalysisMode
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.analysis.AnalysisTimes
import app.semapod.sema.core.pipeline.AnalysisDuration
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.AnalysisRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One episode on the analysis page. */
data class AnalysisItem(
    val row: AnalysisRow,
    val state: AnalysisState,
    val facts: AnalysisFacts = AnalysisFacts.of(row),
    /** S5-41: how long the last analysis took; null before the first one that was timed. */
    val duration: AnalysisDuration? = null,
) {
    val active: Boolean get() = state is AnalysisState.Running || state == AnalysisState.Waiting
}

@HiltViewModel
class AnalysisViewModel @Inject constructor(
    db: SemaPodDatabase,
    private val scheduler: AnalysisScheduler,
    times: AnalysisTimes,
) : ViewModel() {
    /** Running and waiting jobs first, then by the DAO's order (last analysed, then newest downloads). */
    val items: StateFlow<List<AnalysisItem>?> =
        combine(
            db.analysisOverviewDao().observe(),
            scheduler.states(),
            times.changes.map { times.durations() },
        ) { rows, states, took ->
            rows.map { AnalysisItem(it, states[it.episodeId] ?: AnalysisState.Idle, duration = took[it.episodeId]) }
                .sortedBy {
                    if (it.state is AnalysisState.Running) {
                        0
                    } else if (it.active) {
                        1
                    } else {
                        2
                    }
                }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun analyse(episodeId: Long) {
        viewModelScope.launch(Dispatchers.IO) { scheduler.enqueue(episodeId, AnalysisMode.ON_DEMAND) }
    }

    fun cancel(episodeId: Long) {
        viewModelScope.launch(Dispatchers.IO) { scheduler.cancel(episodeId) }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
