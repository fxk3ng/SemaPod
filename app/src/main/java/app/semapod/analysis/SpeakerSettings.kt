/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S3-03a (Felix, 2026-12-11): speaker recognition is opt-in, in Settings → AI on this phone. It costs analysis time
 * (ADR-002: about 0.13 × the audio's length on the Pixel 10 Pro) and keeps voices. It applies to analyses from then
 * on; an episode analysed again follows the setting (DIARIZE's input includes it).
 */
@Singleton
class SpeakerSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("analysis", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEY, false))
    val enabled: StateFlow<Boolean> = state.asStateFlow()

    fun set(on: Boolean) {
        prefs.edit { putBoolean(KEY, on) }
        state.value = on
    }

    private companion object {
        const val KEY = "recognise_speakers"
    }
}
