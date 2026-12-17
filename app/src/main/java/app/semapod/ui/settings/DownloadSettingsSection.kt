/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R

private val KEEP_CHOICES = listOf(1, 2, 3, 5, 10)
private val LIMIT_CHOICES_MB = listOf(1024, 2048, 4096, 8192, 16384, 0)

/** The Downloads block of Settings (S1-05). */
@Composable
fun DownloadSettingsSection(
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    viewModel: DownloadSettingsViewModel = hiltViewModel(),
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val used by viewModel.storedBytes.collectAsStateWithLifecycle(0L)
    val context = LocalContext.current
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier) {
        if (showHeader) SectionHeader(stringResource(R.string.settings_downloads))
        SwitchRow(stringResource(R.string.settings_download_wifi_only), prefs.wifiOnly) { on ->
            viewModel.update { it.copy(wifiOnly = on) }
        }
        SwitchRow(stringResource(R.string.settings_download_delete_played), prefs.deleteAfterPlayed) { on ->
            viewModel.update { it.copy(deleteAfterPlayed = on) }
        }
        ListItem(
            content = { Text(stringResource(R.string.settings_download_keep)) },
            supportingContent = {
                Text(
                    pluralStringResource(
                        R.plurals.settings_download_keep_value,
                        prefs.keepPerPodcast,
                        prefs.keepPerPodcast,
                    ),
                )
            },
            modifier = Modifier.clickable { choosing = KEEP },
        )
        ListItem(
            content = { Text(stringResource(R.string.settings_download_limit)) },
            supportingContent = {
                Text(
                    stringResource(
                        R.string.settings_download_limit_value,
                        limitLabel(prefs.storageLimitMb),
                        Formatter.formatShortFileSize(context, used),
                    ),
                )
            },
            modifier = Modifier.clickable { choosing = LIMIT },
        )
        AnalysisOnDeleteRow()
    }
    when (choosing) {
        KEEP -> ChoiceDialog(
            title = stringResource(R.string.settings_download_keep),
            choices = KEEP_CHOICES,
            selected = prefs.keepPerPodcast,
            label = { pluralStringResource(R.plurals.settings_download_keep_value, it, it) },
            onSelect = { n -> viewModel.update { it.copy(keepPerPodcast = n) } },
            onDismiss = { choosing = null },
        )

        LIMIT -> ChoiceDialog(
            title = stringResource(R.string.settings_download_limit),
            choices = LIMIT_CHOICES_MB,
            selected = prefs.storageLimitMb,
            label = { limitLabel(it) },
            onSelect = { mb -> viewModel.update { it.copy(storageLimitMb = mb) } },
            onDismiss = { choosing = null },
        )
    }
}

@Composable
private fun limitLabel(mb: Int): String = if (mb ==
    0
) {
    stringResource(R.string.settings_download_no_limit)
} else {
    stringResource(R.string.size_gb, mb / MB_PER_GB)
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        content = { Text(label) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.clickable(role = Role.Switch) { onChange(!checked) },
    )
}

@Composable
internal fun <T> ChoiceDialog(
    title: String,
    choices: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    /** S1-25: a last "Custom…" entry that opens a number input instead. */
    onCustom: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                choices.forEach { c ->
                    ListItem(
                        content = { Text(label(c)) },
                        leadingContent = { RadioButton(selected = c == selected, onClick = null) },
                        modifier = Modifier.selectable(selected = c == selected, role = Role.RadioButton) {
                            onSelect(c)
                            onDismiss()
                        },
                    )
                }
                if (onCustom != null) {
                    ListItem(
                        content = { Text(stringResource(R.string.settings_custom)) },
                        leadingContent = { RadioButton(selected = false, onClick = null) },
                        modifier = Modifier.selectable(selected = false, role = Role.RadioButton) {
                            onDismiss()
                            onCustom()
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private const val KEEP = "keep"
private const val LIMIT = "limit"
private const val MB_PER_GB = 1024
