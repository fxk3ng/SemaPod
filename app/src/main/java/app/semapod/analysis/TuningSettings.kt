/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import androidx.core.content.edit
import app.semapod.ai.api.AsrQuality
import app.semapod.sema.core.tuning.AnalysisTuning
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** The slider's [level] (index in [AnalysisTuning.LEVELS]), or [custom] values set one by one. */
data class TuningChoice(val level: Int = AnalysisTuning.BALANCED_LEVEL, val custom: AnalysisTuning? = null) {
    val tuning: AnalysisTuning get() = custom ?: AnalysisTuning.LEVELS[level]
}

/** S5-45, ADR-028: quality against speed of the analysis. Takes the place of S2-04i's transcription mode. */
@Singleton
class TuningSettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("analysis", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        TuningChoice(
            level = prefs.getInt(KEY_LEVEL, levelOf(prefs.getString(KEY_OLD_MODE, null)))
                .coerceIn(AnalysisTuning.LEVELS.indices),
            custom = prefs.getString(KEY_CUSTOM, null)?.let(AnalysisTuning::decode),
        ),
    )
    val choice: StateFlow<TuningChoice> = state.asStateFlow()

    fun tuning(): AnalysisTuning = state.value.tuning

    /** Asked before each recognizer session: whether anyone waits, and the charger, can change during a run. */
    fun quality(): AsrQuality = tuning().speech.quality(unhurried = charging() && !inFront())

    fun setLevel(level: Int) = save(TuningChoice(level))

    /** Advanced starts from what the slider says; back to basic, the slider is where it was. */
    fun setAdvanced(on: Boolean) = save(TuningChoice(state.value.level, if (on) tuning() else null))

    fun set(tuning: AnalysisTuning) = save(state.value.copy(custom = tuning))

    private fun save(choice: TuningChoice) {
        prefs.edit {
            putInt(KEY_LEVEL, choice.level)
            putString(KEY_CUSTOM, choice.custom?.encode())
        }
        state.value = choice
    }

    private fun charging() = context.getSystemService(BatteryManager::class.java)?.isCharging == true

    /** The analysis itself runs as a foreground service, which ranks behind an app on the screen. */
    private fun inFront(): Boolean {
        val me = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(me)
        return me.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    internal companion object {
        private const val KEY_LEVEL = "tuning_level"
        private const val KEY_CUSTOM = "tuning_custom"
        private const val KEY_OLD_MODE = "transcription_mode"
        private const val GOOD = 1
        private const val FAST = 3

        /** Where the slider starts for someone who had chosen a transcription mode before. */
        fun levelOf(oldMode: String?): Int = when (oldMode) {
            "BEST" -> GOOD
            "FAST" -> FAST
            else -> AnalysisTuning.BALANCED_LEVEL
        }
    }
}
