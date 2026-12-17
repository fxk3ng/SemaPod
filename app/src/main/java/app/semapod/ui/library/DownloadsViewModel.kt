/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.analysis.AnalysisOnDelete
import app.semapod.analysis.AnalysisOnDeleteSetting
import app.semapod.analysis.EpisodeAnalysis
import app.semapod.player.download.AnalysisDownloads
import app.semapod.player.download.DownloadManager
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A download about to go whose analysis may stay (S5-54). */
data class DeleteQuestion(val episodeId: Long, val title: String)

/** Per-episode download state and actions for the podcast page (S1-05). */
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val manager: DownloadManager,
    private val forAnalysis: AnalysisDownloads,
    private val analysis: EpisodeAnalysis,
    private val onDelete: AnalysisOnDeleteSetting,
    private val db: SemaPodDatabase,
) : ViewModel() {
    private val asking = MutableStateFlow<DeleteQuestion?>(null)

    /** S5-54: set while the listener has to say whether the analysis stays. */
    val question: StateFlow<DeleteQuestion?> = asking.asStateFlow()

    fun downloads(podcastId: Long): Flow<Map<Long, DownloadEntity>> = manager.observeForPodcast(podcastId)

    fun autoDownload(podcastId: Long): Flow<Boolean> = manager.observeAutoDownload(podcastId)

    fun analyseOnly(podcastId: Long): Flow<Boolean> = forAnalysis.observe(podcastId)

    fun setAnalyseOnly(podcastId: Long, enabled: Boolean) {
        viewModelScope.launch { forAnalysis.setEnabled(podcastId, enabled) }
    }

    val actions = DownloadActions(
        download = { id -> viewModelScope.launch { manager.download(id) } },
        cancel = { id -> viewModelScope.launch { manager.cancel(id) } },
        delete = { id -> viewModelScope.launch { delete(id) } },
        setAutoDownload = { podcastId, on -> viewModelScope.launch { manager.setAutoDownload(podcastId, on) } },
    )

    private suspend fun delete(episodeId: Long) {
        val choice = onDelete.value.value
        when {
            choice == AnalysisOnDelete.KEEP || !analysis.exists(episodeId) -> manager.delete(episodeId)
            choice == AnalysisOnDelete.REMOVE -> deleteBoth(episodeId)
            else -> asking.value = DeleteQuestion(episodeId, db.episodeDao().get(episodeId)?.title.orEmpty())
        }
    }

    /** [remember]: the answer holds from now on (Settings → Downloads changes it). */
    fun answer(keepAnalysis: Boolean, remember: Boolean) {
        val id = asking.value?.episodeId ?: return
        asking.value = null
        if (remember) onDelete.set(if (keepAnalysis) AnalysisOnDelete.KEEP else AnalysisOnDelete.REMOVE)
        viewModelScope.launch { if (keepAnalysis) manager.delete(id) else deleteBoth(id) }
    }

    fun dismissQuestion() {
        asking.value = null
    }

    private suspend fun deleteBoth(episodeId: Long) {
        manager.delete(episodeId)
        analysis.remove(episodeId)
    }
}

/** Callbacks for download controls; plain lambdas keep the screens previewable. */
data class DownloadActions(
    val download: (Long) -> Unit = {},
    val cancel: (Long) -> Unit = {},
    val delete: (Long) -> Unit = {},
    val setAutoDownload: (podcastId: Long, enabled: Boolean) -> Unit = { _, _ -> },
)
