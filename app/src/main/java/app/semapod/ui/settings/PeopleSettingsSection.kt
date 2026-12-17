/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R

/** Settings → On-device analysis: the Wikipedia lookup of an episode's people (S4-06a). */
@Composable
fun PeopleSettingsSection(viewModel: PeopleSettingsViewModel = hiltViewModel()) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.settings_people_lookup), enabled, viewModel::setEnabled)
}
