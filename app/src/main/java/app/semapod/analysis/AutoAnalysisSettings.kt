/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import androidx.core.content.edit
import app.semapod.sema.analysis.AutoAnalysisGate
import app.semapod.sema.data.SemaPodDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S2-13: Settings → On-device analysis → "Analyse automatically" (on by default). Each podcast has its own switch
 * in its menu; both must be on. The analysis page's "analyse now" runs regardless.
 */
@Singleton
class AutoAnalysisSettings @Inject constructor(@ApplicationContext context: Context, private val db: SemaPodDatabase) :
    AutoAnalysisGate {
    private val prefs = context.getSharedPreferences("analysis", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEY_AUTO, true))
    val enabled: StateFlow<Boolean> = state.asStateFlow()

    fun set(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO, enabled) }
        state.value = enabled
    }

    /** An episode of an unknown podcast (gone from the library) isn't analysed by itself either. */
    override suspend fun allows(episodeId: Long): Boolean =
        state.value && db.autoAnalysisDao().autoAnalyseOfEpisode(episodeId) == true

    private companion object {
        const val KEY_AUTO = "auto_analyse"
    }
}
