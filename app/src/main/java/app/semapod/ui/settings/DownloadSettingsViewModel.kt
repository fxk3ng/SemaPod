/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.analysis.AnalysisOnDelete
import app.semapod.analysis.AnalysisOnDeleteSetting
import app.semapod.player.download.DownloadManager
import app.semapod.player.download.DownloadPreferences
import app.semapod.player.download.DownloadSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadSettingsViewModel @Inject constructor(
    private val settings: DownloadSettings,
    private val manager: DownloadManager,
    private val onDelete: AnalysisOnDeleteSetting,
) : ViewModel() {
    val preferences: StateFlow<DownloadPreferences> = settings.preferences
    val storedBytes: Flow<Long> = manager.storedBytes
    val analysisOnDelete: StateFlow<AnalysisOnDelete> = onDelete.value

    fun setAnalysisOnDelete(choice: AnalysisOnDelete) = onDelete.set(choice)

    /** Applies at once: a lower limit or "delete after played" frees space now, not after the next refresh. */
    fun update(transform: (DownloadPreferences) -> DownloadPreferences) {
        settings.update(transform)
        viewModelScope.launch { manager.applyRules() }
    }
}
