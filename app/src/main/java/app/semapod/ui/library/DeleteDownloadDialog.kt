/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R

/** Over whatever page the listener deleted the download from. */
@Composable
fun DeleteDownloadDialogHost(viewModel: DownloadsViewModel = hiltViewModel()) {
    val question by viewModel.question.collectAsStateWithLifecycle()
    question?.let { DeleteDownloadDialog(it, viewModel::answer, viewModel::dismissQuestion) }
}

@Composable
internal fun DeleteDownloadDialog(
    question: DeleteQuestion,
    onAnswer: (keepAnalysis: Boolean, remember: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var remember by rememberSaveable(question.episodeId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.episode_delete_download)) },
        text = {
            Column {
                Text(stringResource(R.string.delete_download_question, question.title))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        .toggleable(remember, role = Role.Checkbox) { remember = it },
                ) {
                    Checkbox(checked = remember, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    Text(stringResource(R.string.delete_download_remember))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(true, remember) }) { Text(stringResource(R.string.delete_download_keep)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                TextButton(onClick = { onAnswer(false, remember) }) {
                    Text(stringResource(R.string.delete_download_remove))
                }
            }
        },
    )
}
