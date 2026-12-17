/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import androidx.core.content.edit
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.speakers.VoiceStore
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** S5-54: what becomes of an episode's analysis when the listener deletes its download. */
enum class AnalysisOnDelete { ASK, KEEP, REMOVE }

@Singleton
class AnalysisOnDeleteSetting @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        AnalysisOnDelete.entries.firstOrNull { it.name == prefs.getString(KEY, null) } ?: AnalysisOnDelete.ASK,
    )
    val value: StateFlow<AnalysisOnDelete> = state.asStateFlow()

    fun set(choice: AnalysisOnDelete) {
        prefs.edit { putString(KEY, choice.name) }
        state.value = choice
    }

    private companion object {
        const val KEY = "analysis_on_delete"
    }
}

/** S5-54: an episode's analysis as a whole: whether there is one, and removing it with everything it left. */
class EpisodeAnalysis @Inject constructor(
    private val db: SemaPodDatabase,
    private val store: SemStore,
    private val voices: VoiceStore,
    private val pcm: PcmStore,
    private val scheduler: AnalysisScheduler,
) {
    suspend fun exists(episodeId: Long): Boolean = db.semDao().stages(episodeId).isNotEmpty()

    /** The listener's own chapter edits and speaker names stay, as when an episode is analysed again. */
    suspend fun remove(episodeId: Long) {
        withContext(Dispatchers.IO) { scheduler.cancelAndWait(episodeId) }
        store.clearAnalysis(episodeId)
        voices.forget(episodeId)
        pcm.release(episodeId)
    }
}
