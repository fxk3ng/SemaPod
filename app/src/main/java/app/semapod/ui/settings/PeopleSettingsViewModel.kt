/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.lifecycle.ViewModel
import app.semapod.people.PeopleSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class PeopleSettingsViewModel @Inject constructor(private val settings: PeopleSettings) : ViewModel() {
    val enabled = settings.enabled

    fun setEnabled(on: Boolean) = settings.setEnabled(on)
}
