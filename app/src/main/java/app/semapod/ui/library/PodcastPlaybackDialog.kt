/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.player.playback.PodcastPlayback

/** The speeds offered for one show; a custom one already set stays in the list. */
internal val SHOW_SPEEDS = listOf(0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f, 1.5f, 1.75f, 2f)

/** Seconds a show may skip at either end (S5-08). */
internal val SHOW_SKIP_RANGE_S = 0..600

/** Typed seconds, or null when not a whole number in [SHOW_SKIP_RANGE_S]. */
internal fun parseSkipSeconds(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in SHOW_SKIP_RANGE_S }

/** S5-08: this show's speed, and seconds skipped at the start and the end. */
@Composable
internal fun PodcastPlaybackDialog(initial: PodcastPlayback, onSave: (PodcastPlayback) -> Unit, onDismiss: () -> Unit) {
    var speed by rememberSaveable { mutableStateOf(initial.speed) }
    var first by rememberSaveable { mutableStateOf((initial.skipFirstMs / MS_PER_S).toString()) }
    var last by rememberSaveable { mutableStateOf((initial.skipLastMs / MS_PER_S).toString()) }
    val firstS = parseSkipSeconds(first)
    val lastS = parseSkipSeconds(last)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.podcast_playback)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.podcast_playback_speed), style = MaterialTheme.typography.titleSmall)
                SpeedChoice(null, speed) { speed = null }
                (SHOW_SPEEDS + listOfNotNull(initial.speed)).distinct().sorted().forEach { s ->
                    SpeedChoice(s, speed) { speed = s }
                }
                SecondsField(R.string.podcast_skip_first, first, firstS == null) { first = it }
                SecondsField(R.string.podcast_skip_last, last, lastS == null) { last = it }
            }
        },
        confirmButton = {
            TextButton(
                enabled = firstS != null && lastS != null,
                onClick = {
                    onSave(PodcastPlayback(speed, (firstS ?: 0) * MS_PER_S, (lastS ?: 0) * MS_PER_S))
                },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SpeedChoice(value: Float?, selected: Float?, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(value == selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = value == selected, onClick = null, modifier = Modifier.padding(12.dp))
        Text(
            value?.let { stringResource(R.string.player_speed_value, it) }
                ?: stringResource(R.string.podcast_playback_speed_default),
        )
    }
}

@Composable
private fun SecondsField(label: Int, text: String, wrong: Boolean, onText: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = { onText(it.filter(Char::isDigit).take(MAX_DIGITS)) },
        label = { Text(stringResource(label)) },
        supportingText = {
            Text(stringResource(R.string.podcast_skip_range, SHOW_SKIP_RANGE_S.first, SHOW_SKIP_RANGE_S.last))
        },
        isError = wrong,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
}

private const val MS_PER_S = 1_000L
private const val MAX_DIGITS = 3
