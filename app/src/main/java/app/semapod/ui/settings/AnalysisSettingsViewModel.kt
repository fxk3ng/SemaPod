/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import app.semapod.analysis.AutoAnalysisSettings
import app.semapod.analysis.SpeakerSettings
import app.semapod.analysis.TuningChoice
import app.semapod.analysis.TuningSettings
import app.semapod.sema.core.tuning.AnalysisTuning
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class AnalysisSettingsViewModel @Inject constructor(
    private val settings: TuningSettings,
    private val auto: AutoAnalysisSettings,
    private val speakerSettings: SpeakerSettings,
) : ViewModel() {
    /** S5-45: quality against speed; applies to what is analysed from now on. */
    val tuning: StateFlow<TuningChoice> = settings.choice

    fun setLevel(level: Int) = settings.setLevel(level)

    fun setAdvanced(on: Boolean) = settings.setAdvanced(on)

    fun setTuning(tuning: AnalysisTuning) = settings.set(tuning)

    /** S2-13: downloads analysed by themselves (where the podcast allows it too). */
    val autoAnalyse: StateFlow<Boolean> = auto.enabled

    fun setAutoAnalyse(enabled: Boolean) = auto.set(enabled)

    /** S3-03a: speaker recognition (opt-in); applies to analyses from now on. */
    val speakers: StateFlow<Boolean> = speakerSettings.enabled

    fun setSpeakers(on: Boolean) = speakerSettings.set(on)
}
