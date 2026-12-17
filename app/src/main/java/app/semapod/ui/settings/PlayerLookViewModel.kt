/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import app.semapod.ui.player.PlayerLook
import app.semapod.ui.player.PlayerLookStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Settings → Player (S1-20). */
@HiltViewModel
class PlayerLookViewModel @Inject constructor(private val store: PlayerLookStore) : ViewModel() {
    val look: StateFlow<PlayerLook> = store.look

    fun update(transform: (PlayerLook) -> PlayerLook) = store.update(transform)
}
