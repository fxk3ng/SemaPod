/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.player.backup.BackupManifest
import app.semapod.player.backup.RestoreProblem
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date

/** Settings → Backup (PLAN S1-09): write a backup file, or restore one (replace + restart, after confirming). */
@Composable
fun BackupSettingsSection(
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    viewModel: BackupViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let(viewModel::backup)
    }
    // Some file managers report zips as octet-stream; accept both.
    val open =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::stage) }
    val working = state == BackupUiState.Working
    Column(modifier) {
        if (showHeader) SectionHeader(stringResource(R.string.settings_backup))
        ListItem(
            content = { Text(stringResource(R.string.settings_backup_create)) },
            supportingContent = { Text(stringResource(R.string.settings_backup_create_summary)) },
            modifier = Modifier.clickable(enabled = !working) { create.launch(fileName()) },
        )
        ListItem(
            content = { Text(stringResource(R.string.settings_backup_restore)) },
            supportingContent = { Text(stringResource(R.string.settings_backup_restore_summary)) },
            modifier = Modifier.clickable(enabled = !working) {
                open.launch(arrayOf("application/zip", "application/octet-stream"))
            },
        )
    }
    LaunchedEffect(state) {
        val message = when (val s = state) {
            is BackupUiState.Saved -> resources.getString(
                R.string.backup_saved,
                resources.getQuantityString(R.plurals.backup_podcasts, s.manifest.podcasts, s.manifest.podcasts),
                resources.getQuantityString(R.plurals.backup_episodes, s.manifest.episodes, s.manifest.episodes),
            )

            BackupUiState.WriteFailed -> resources.getString(R.string.backup_failed)

            is BackupUiState.Rejected -> resources.getString(s.problem.message())

            else -> null
        }
        if (message != null) {
            viewModel.dismiss()
            snackbar.showSnackbar(message)
        }
    }
    (state as? BackupUiState.ConfirmRestore)?.let {
        RestoreDialog(it.manifest, onConfirm = viewModel::restartToRestore, onCancel = viewModel::cancelRestore)
    }
}

@Composable
private fun RestoreDialog(manifest: BackupManifest, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(manifest.createdAtMs))
    val resources = LocalResources.current
    val podcasts = resources.getQuantityString(R.plurals.backup_podcasts, manifest.podcasts, manifest.podcasts)
    val episodes = resources.getQuantityString(R.plurals.backup_episodes, manifest.episodes, manifest.episodes)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.restore_confirm_title)) },
        text = { Text(stringResource(R.string.restore_confirm_text, date, podcasts, episodes)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.restore_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun RestoreProblem.message() = when (this) {
    RestoreProblem.NOT_A_BACKUP -> R.string.restore_not_backup
    RestoreProblem.NEWER_APP -> R.string.restore_newer
    RestoreProblem.DAMAGED -> R.string.restore_damaged
}

private fun fileName() =
    "semapod-backup-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))}.zip"
