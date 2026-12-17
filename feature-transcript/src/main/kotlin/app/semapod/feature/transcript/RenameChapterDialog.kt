/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.semapod.sema.core.publisher.Chapter

@Composable
internal fun RenameChapter(
    chapters: List<Chapter>,
    index: Int,
    onChaptersChange: (List<Chapter>) -> Unit,
    onDone: () -> Unit,
) {
    RenameDialog(chapters.getOrNull(index)?.title.orEmpty(), onDismiss = onDone) {
        onChaptersChange(ChapterEditor.rename(chapters, index, it))
        onDone()
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.transcript_chapter_rename)) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                label = { Text(stringResource(R.string.transcript_chapter_title)) },
                modifier = Modifier.testTag("rename_field"),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(title)
            }, enabled = title.isNotBlank()) { Text(stringResource(R.string.transcript_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.transcript_cancel)) } },
    )
}
