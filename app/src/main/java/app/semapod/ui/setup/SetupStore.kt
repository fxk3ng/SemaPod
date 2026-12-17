/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.setup

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** S5-62: whether the setup page was seen (finished, or put off with "Later"). */
@Singleton
class SetupStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEY_DONE, false))
    val done: StateFlow<Boolean> = state.asStateFlow()

    fun finish() {
        prefs.edit { putBoolean(KEY_DONE, true) }
        state.value = true
    }

    private companion object {
        const val KEY_DONE = "done"
    }
}
