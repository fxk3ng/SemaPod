/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.analysis.AnalysisOnDelete

/** S5-54: Settings → Downloads: whether the analysis stays when a download is deleted by hand. */
@Composable
internal fun AnalysisOnDeleteRow(viewModel: DownloadSettingsViewModel = hiltViewModel()) {
    val choice by viewModel.analysisOnDelete.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.settings_analysis_on_delete)
    ListItem(
        content = { Text(title) },
        supportingContent = { Text(stringResource(choice.label)) },
        modifier = Modifier.clickable { choosing = true },
    )
    if (choosing) {
        ChoiceDialog(
            title = title,
            choices = AnalysisOnDelete.entries,
            selected = choice,
            label = { stringResource(it.label) },
            onSelect = viewModel::setAnalysisOnDelete,
            onDismiss = { choosing = false },
        )
    }
}

@get:StringRes
private val AnalysisOnDelete.label: Int
    get() = when (this) {
        AnalysisOnDelete.ASK -> R.string.settings_analysis_on_delete_ask
        AnalysisOnDelete.KEEP -> R.string.settings_analysis_on_delete_keep
        AnalysisOnDelete.REMOVE -> R.string.settings_analysis_on_delete_remove
    }
