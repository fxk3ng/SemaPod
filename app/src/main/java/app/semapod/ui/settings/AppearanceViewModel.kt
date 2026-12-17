/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import app.semapod.player.playback.PlaybackPreferences
import app.semapod.player.playback.PlaybackSettings
import app.semapod.ui.theme.Appearance
import app.semapod.ui.theme.AppearanceStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** S5-10: Settings → Appearance; S5-39: whether there is a Today tab. */
@HiltViewModel
class AppearanceViewModel @Inject constructor(
    private val store: AppearanceStore,
    private val playback: PlaybackSettings,
) : ViewModel() {
    val appearance: StateFlow<Appearance> = store.appearance

    val preferences: StateFlow<PlaybackPreferences> = playback.preferences

    fun update(transform: (Appearance) -> Appearance) = store.update(transform)

    fun setTodayTab(on: Boolean) = playback.update { it.copy(todayTab = on) }
}
