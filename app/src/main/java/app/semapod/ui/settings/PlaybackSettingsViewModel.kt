/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import app.semapod.player.playback.PlaybackPreferences
import app.semapod.player.playback.PlaybackSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Settings → Playback (S1-12). The service reads the preferences on every press, so no restart is needed. */
@HiltViewModel
class PlaybackSettingsViewModel @Inject constructor(private val settings: PlaybackSettings) : ViewModel() {
    val preferences: StateFlow<PlaybackPreferences> = settings.preferences

    fun update(transform: (PlaybackPreferences) -> PlaybackPreferences) = settings.update(transform)
}
