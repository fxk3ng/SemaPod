/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Why a speaker has their name, for the confirm dialog. */
enum class NameSource { LISTENER, PUBLISHER, INTRODUCTION, VOICE, CONVERSATION }

/** A named speaker; [sure] false shows a question mark until the listener confirms (S3-03d). */
data class SpeakerTag(val name: String, val source: NameSource, val sure: Boolean)

/** The speakers as the transcript names them, and who the listener may pick. */
data class TranscriptSpeakers(
    val tags: Map<String, SpeakerTag> = emptyMap(),
    /** Speakers the listener decided about, also "leave unnamed". */
    val decided: Set<String> = emptySet(),
    /** The episode's hosts and guests, then the people this show's episodes taught. */
    val people: List<String> = emptyList(),
)

/** What the listener says about a speaker. */
sealed interface SpeakerEdit {
    data class Name(val name: String) : SpeakerEdit

    data object Unnamed : SpeakerEdit

    /** Take the decision back: SemaPod names the speaker, or doesn't. */
    data object Undo : SpeakerEdit
}

/** The speaker's name as text: "Anna Berg", "Anna Berg?" while unsure, "Speaker 2" without one; null for nobody. */
@Composable
internal fun speakerText(data: TranscriptData, speakerId: String?): String? {
    val name = data.label(speakerId)
    val number = speakerId?.let { data.speakerNumber(it) }
    return when {
        name != null && data.speakers.tags[speakerId]?.sure == false -> stringResource(R.string.speaker_unsure, name)
        name != null -> name
        number != null -> stringResource(R.string.speaker_number, number)
        else -> speakerId
    }
}

/** "S2" → 2: the diarizer's ids, counted from 1. */
internal fun speakerNumber(id: String): Int? = id.takeIf { it.startsWith("S") }?.drop(1)?.toIntOrNull()

/** One tap confirms the name or picks another; a name nobody suggested can be typed. */
@Composable
internal fun SpeakerDialog(
    data: TranscriptData,
    speakerId: String,
    onEdit: (SpeakerEdit) -> Unit,
    onDismiss: () -> Unit,
) {
    val tag = data.speakers.tags[speakerId]
    val shown = data.label(speakerId)
    var typed by rememberSaveable { mutableStateOf("") }
    val done = { e: SpeakerEdit ->
        onDismiss()
        onEdit(e)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (shown != null) {
                    stringResource(R.string.speaker_is_this, shown)
                } else {
                    stringResource(R.string.speaker_who_is, speakerText(data, speakerId).orEmpty())
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                data.talkShares.firstOrNull { speakerId in it.ids }?.let {
                    val percent = (it.share * PERCENT).roundToInt()
                    Text(stringResource(R.string.speaker_talks, it.talkMs / MS_PER_MIN, percent))
                }
                tag?.let { Text(stringResource(it.source.text()), Modifier.padding(bottom = 8.dp)) }
                if (shown != null && speakerId !in data.speakers.decided) {
                    Button(onClick = { done(SpeakerEdit.Name(shown)) }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.speaker_confirm, shown))
                    }
                }
                data.speakers.people.filter { it != shown }.forEach { Choice(it) { done(SpeakerEdit.Name(it)) } }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.speaker_other_name)) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("speaker_field"),
                )
                if (speakerId in data.speakers.decided) {
                    Choice(stringResource(R.string.speaker_undo)) { done(SpeakerEdit.Undo) }
                }
                if (shown != null) {
                    Choice(stringResource(R.string.speaker_leave_unnamed)) { done(SpeakerEdit.Unnamed) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { done(SpeakerEdit.Name(typed.trim())) }, enabled = typed.isNotBlank()) {
                Text(stringResource(R.string.transcript_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.transcript_cancel)) } },
    )
}

private const val PERCENT = 100
private const val MS_PER_MIN = 60_000

@Composable
private fun Choice(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).wrapContentHeight().padding(vertical = 4.dp),
    )
}

private fun NameSource.text() = when (this) {
    NameSource.LISTENER -> R.string.speaker_by_listener
    NameSource.PUBLISHER -> R.string.speaker_by_publisher
    NameSource.INTRODUCTION -> R.string.speaker_by_introduction
    NameSource.VOICE -> R.string.speaker_by_voice
    NameSource.CONVERSATION -> R.string.speaker_by_conversation
}
