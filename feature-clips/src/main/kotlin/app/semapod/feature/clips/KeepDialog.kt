/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** The clip as it is cut now, with what is known about it; a new one is named after its chapter, else the episode. */
internal fun keptClip(data: ClipData, state: ClipEditorState, kept: KeptClip?): KeptClip {
    val base = kept ?: KeptClip(range = state.committed, title = suggestedTitle(data, state.committed))
    return base.copy(
        range = state.committed,
        fades = state.fades,
        processed = state.processed,
        withoutAds = state.skipAds,
    )
}

private fun suggestedTitle(data: ClipData, range: ClipRange): String {
    val source = data.source ?: return ""
    val chapter = ClipEdit.chapterOf(data.chapters, range, source.durationMs)?.first?.title
    return chapter?.takeIf { it.isNotBlank() } ?: source.title
}

/** S4-05: a clip's name, tags and note, to find it again. */
@Composable
internal fun KeepDialog(clip: KeptClip, onDismiss: () -> Unit, onKeep: (KeptClip) -> Unit) {
    var title by rememberSaveable { mutableStateOf(clip.title) }
    var tags by rememberSaveable { mutableStateOf(clip.tags.joinToString(", ")) }
    var note by rememberSaveable { mutableStateOf(clip.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (clip.id == 0L) R.string.clip_keep else R.string.clip_keep_changes)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    title,
                    { title = it },
                    label = { Text(stringResource(R.string.clip_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    tags,
                    { tags = it },
                    label = { Text(stringResource(R.string.clip_tags)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    note,
                    { note = it },
                    label = { Text(stringResource(R.string.clip_note)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onKeep(clip.copy(title = title.trim(), tags = KeptClip.tags(tags), note = note.trim()))
                },
                enabled = title.isNotBlank(),
            ) { Text(stringResource(R.string.clip_keep_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.clip_cancel)) } },
    )
}
