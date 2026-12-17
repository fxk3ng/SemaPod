/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import app.semapod.ui.theme.Interaction
import app.semapod.ui.theme.InteractionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** S5-24: Settings → Gestures & motion. */
@HiltViewModel
class GesturesViewModel @Inject constructor(private val store: InteractionStore) : ViewModel() {
    val interaction: StateFlow<Interaction> = store.interaction

    fun update(transform: (Interaction) -> Interaction) = store.update(transform)
}
