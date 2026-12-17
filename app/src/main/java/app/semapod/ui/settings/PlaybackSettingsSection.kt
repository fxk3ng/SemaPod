/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import app.semapod.player.playback.PlaybackPreferences
import app.semapod.player.playback.RemoteNext
import app.semapod.player.playback.RemotePrevious
import app.semapod.ui.common.NumberDialog

/**
 * The Playback block of Settings (S1-12): skip lengths, and what earbuds' double and triple press (and "next" /
 * "previous" in the notification, a car or a watch) do. The service reads them on every press.
 */
@Composable
fun PlaybackSettingsSection(
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    viewModel: PlaybackSettingsViewModel = hiltViewModel(),
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier) {
        if (showHeader) SectionHeader(stringResource(R.string.settings_playback))
        Row(R.string.settings_seek_back, seconds(prefs.seekBackMs)) { choosing = BACK }
        Row(R.string.settings_seek_forward, seconds(prefs.seekForwardMs)) { choosing = FORWARD }
        Row(R.string.settings_remote_next, nextLabel(prefs.remoteNext, prefs.seekForwardMs)) { choosing = NEXT }
        Row(R.string.settings_remote_previous, previousLabel(prefs.remotePrevious, prefs.seekBackMs)) {
            choosing = PREVIOUS
        }
        ListItem(
            content = { Text(stringResource(R.string.settings_resume_on_bluetooth)) },
            supportingContent = { Text(stringResource(R.string.settings_resume_on_bluetooth_detail)) },
            trailingContent = { Switch(checked = prefs.resumeOnBluetooth, onCheckedChange = null) },
            modifier = Modifier.toggleable(prefs.resumeOnBluetooth, role = Role.Switch) { on ->
                viewModel.update { it.copy(resumeOnBluetooth = on) }
            },
        )
        EarDetectionItem(prefs.pauseOnEarOut) { on -> viewModel.update { it.copy(pauseOnEarOut = on) } }
        ListItem(
            content = { Text(stringResource(R.string.settings_shake_to_restart)) },
            supportingContent = { Text(stringResource(R.string.settings_shake_to_restart_detail)) },
            trailingContent = { Switch(checked = prefs.shakeToRestart, onCheckedChange = null) },
            modifier = Modifier.toggleable(prefs.shakeToRestart, role = Role.Switch) { on ->
                viewModel.update { it.copy(shakeToRestart = on) }
            },
        )
    }
    Dialogs(choosing, prefs, viewModel::update) { choosing = it }
}

/** The dialog [which] names, or none; [choose] opens another (the custom input) or closes it with null. */
@Composable
private fun Dialogs(
    which: String?,
    prefs: PlaybackPreferences,
    update: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit,
    choose: (String?) -> Unit,
) {
    val dismiss = { choose(null) }
    when (which) {
        BACK -> ChoiceDialog(
            stringResource(R.string.settings_seek_back),
            (PlaybackPreferences.SEEK_BACK_CHOICES_MS + prefs.seekBackMs).distinct().sorted(),
            prefs.seekBackMs,
            { seconds(it) },
            { ms -> update { it.copy(seekBackMs = ms) } },
            dismiss,
            onCustom = { choose(CUSTOM_BACK) },
        )

        FORWARD -> ChoiceDialog(
            stringResource(R.string.settings_seek_forward),
            (PlaybackPreferences.SEEK_FORWARD_CHOICES_MS + prefs.seekForwardMs).distinct().sorted(),
            prefs.seekForwardMs,
            { seconds(it) },
            { ms -> update { it.copy(seekForwardMs = ms) } },
            dismiss,
            onCustom = { choose(CUSTOM_FORWARD) },
        )

        CUSTOM_BACK -> SecondsDialog(R.string.settings_seek_back, prefs.seekBackMs, dismiss) { ms ->
            update { it.copy(seekBackMs = ms) }
        }

        CUSTOM_FORWARD -> SecondsDialog(R.string.settings_seek_forward, prefs.seekForwardMs, dismiss) { ms ->
            update { it.copy(seekForwardMs = ms) }
        }

        NEXT -> ChoiceDialog(
            stringResource(R.string.settings_remote_next),
            RemoteNext.entries,
            prefs.remoteNext,
            { nextLabel(it, prefs.seekForwardMs) },
            { n -> update { it.copy(remoteNext = n) } },
            dismiss,
        )

        PREVIOUS -> ChoiceDialog(
            stringResource(R.string.settings_remote_previous),
            RemotePrevious.entries,
            prefs.remotePrevious,
            { previousLabel(it, prefs.seekBackMs) },
            { p -> update { it.copy(remotePrevious = p) } },
            dismiss,
        )
    }
}

/** S1-25: any skip length from 1 s to 10 min. */
@Composable
private fun SecondsDialog(title: Int, currentMs: Long, onDismiss: () -> Unit, onSet: (Long) -> Unit) {
    NumberDialog(
        title = stringResource(title),
        unit = stringResource(R.string.unit_seconds),
        initial = (currentMs / MS_PER_S).toInt(),
        range = PlaybackPreferences.SEEK_RANGE_S,
        onConfirm = { s -> onSet(s * MS_PER_S) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun Row(title: Int, value: String, onClick: () -> Unit) {
    ListItem(
        content = { Text(stringResource(title)) },
        supportingContent = { Text(value) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun seconds(ms: Long): String =
    (ms / MS_PER_S).toInt().let { pluralStringResource(R.plurals.settings_seconds, it, it) }

@Composable
private fun nextLabel(next: RemoteNext, forwardMs: Long): String = when (next) {
    RemoteNext.SKIP_FORWARD -> stringResource(R.string.settings_remote_skip_forward, (forwardMs / MS_PER_S).toInt())
    RemoteNext.NEXT_EPISODE -> stringResource(R.string.settings_remote_next_episode)
}

@Composable
private fun previousLabel(previous: RemotePrevious, backMs: Long): String = when (previous) {
    RemotePrevious.SKIP_BACK -> stringResource(R.string.settings_remote_skip_back, (backMs / MS_PER_S).toInt())
    RemotePrevious.PREVIOUS_EPISODE -> stringResource(R.string.settings_remote_previous_episode)
}

private const val BACK = "back"
private const val FORWARD = "forward"
private const val NEXT = "next"
private const val PREVIOUS = "previous"
private const val CUSTOM_BACK = "custom_back"
private const val CUSTOM_FORWARD = "custom_forward"
private const val MS_PER_S = 1_000L

/**
 * S5-07: "Pause when an AirPod comes out". Switching it on asks for "Nearby devices" (the pods' broadcasts); refused,
 * the switch stays off and says so.
 */
@Composable
private fun EarDetectionItem(on: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        onChange(granted)
    }
    val granted = {
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    }
    ListItem(
        content = { Text(stringResource(R.string.settings_pause_on_ear_out)) },
        supportingContent = {
            Text(
                stringResource(
                    if (refused) {
                        R.string.settings_pause_on_ear_out_refused
                    } else {
                        R.string.settings_pause_on_ear_out_detail
                    },
                ),
            )
        },
        trailingContent = { Switch(checked = on, onCheckedChange = null) },
        modifier = Modifier.toggleable(on, role = Role.Switch) { want ->
            when {
                !want -> onChange(false)
                granted() -> onChange(true)
                else -> ask.launch(Manifest.permission.BLUETOOTH_SCAN)
            }
        },
    )
}
