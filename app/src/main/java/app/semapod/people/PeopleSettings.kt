/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.people

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the episode page looks its people up on Wikidata and Wikipedia (S4-06a). On by default: rule 1 allows
 * these hosts; the switch is for listeners who'd rather not send even a name.
 */
@Singleton
class PeopleSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = state.asStateFlow()

    fun setEnabled(on: Boolean) {
        state.value = on
        prefs.edit { putBoolean(KEY_ENABLED, on) }
    }

    private companion object {
        const val PREFS = "people"
        const val KEY_ENABLED = "wiki_lookup"
    }
}
