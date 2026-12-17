/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.analysis

import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.core.pipeline.StageId

/**
 * S5-23: what the analysis is doing across the library. [runningEpisodeId] is the job that runs ([stage], [overall]
 * 0..1, its episode's [title] once read); [running] counts the running jobs, [waiting] those waiting for their turn,
 * for charging or for the app in front, [failed] the recent failures that WorkManager still remembers.
 */
data class AnalysisActivity(
    val runningEpisodeId: Long?,
    val stage: StageId?,
    val overall: Float,
    val running: Int,
    val waiting: Int,
    val failed: Int,
    val title: String? = null,
) {
    companion object {
        /** Null when nothing runs or waits: the strip is hidden then (failures alone show on the rows). */
        fun of(states: Map<Long, AnalysisState>): AnalysisActivity? {
            val running = states.entries.filter { it.value is AnalysisState.Running }
                // the furthest along first: it finishes next
                .sortedByDescending { (it.value as AnalysisState.Running).overall }
            val waiting = states.values.count { it == AnalysisState.Waiting }
            if (running.isEmpty() && waiting == 0) return null
            val first = running.firstOrNull()
            val now = first?.value as AnalysisState.Running?
            return AnalysisActivity(
                runningEpisodeId = first?.key,
                stage = now?.stage,
                overall = now?.overall ?: 0f,
                running = running.size,
                waiting = waiting,
                failed = states.values.count { it == AnalysisState.Failed },
            )
        }
    }
}
