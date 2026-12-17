/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R

/**
 * Settings → On-device analysis: whether Android's on-device speech recognizer may run (ADR-016). It needs the
 * microphone permission even for downloaded files; SemaPod never records. Asked only with that explanation, and
 * after a permanent "deny" this row opens the system's app settings instead.
 */
@Composable
fun AnalysisSettingsSection(
    onOpenStatus: () -> Unit,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    viewModel: AnalysisSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val tuning by viewModel.tuning.collectAsStateWithLifecycle()
    val auto by viewModel.autoAnalyse.collectAsStateWithLifecycle()
    val speakers by viewModel.speakers.collectAsStateWithLifecycle()
    var granted by rememberSaveable { mutableStateOf(context.micGranted()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var explaining by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = context.micGranted() } // back from system settings
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = true
    }
    Column(modifier) {
        if (showHeader) SectionHeader(stringResource(R.string.settings_analysis))
        ListItem(
            content = { Text(stringResource(R.string.analysis_status)) },
            supportingContent = { Text(stringResource(R.string.analysis_status_summary)) },
            modifier = Modifier.clickable(onClick = onOpenStatus),
        )
        ListItem(
            content = { Text(stringResource(R.string.settings_speech)) },
            supportingContent = {
                Text(stringResource(if (granted) R.string.settings_speech_on else R.string.settings_speech_off))
            },
            modifier = Modifier.clickable(enabled = !granted) {
                val blocked = asked && context.activity()?.shouldShowRequestPermissionRationale(MIC) == false
                if (blocked) context.openAppSettings() else explaining = true
            },
        )
        AutoAnalyseRow(auto, viewModel::setAutoAnalyse)
        SwitchRow(
            on = speakers,
            onChange = viewModel::setSpeakers,
            title = R.string.settings_speakers,
            detail = R.string.settings_speakers_detail,
        )
        if (speakers) LearnedVoicesRow()
        TuningSection(tuning, viewModel::setLevel, viewModel::setAdvanced, viewModel::setTuning)
    }
    if (explaining) {
        MicRationale(
            onContinue = {
                explaining = false
                request.launch(MIC)
            },
            onDismiss = { explaining = false },
        )
    }
}

/** Why the speech recognizer needs the microphone permission, before Android asks. */
@Composable
private fun MicRationale(onContinue: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mic_rationale_title)) },
        text = { Text(stringResource(R.string.mic_rationale)) },
        confirmButton = { TextButton(onClick = onContinue) { Text(stringResource(R.string.action_continue)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_not_now)) } },
    )
}

/** S2-13: downloads analysed by themselves; each podcast's menu has its own switch. */
@Composable
private fun AutoAnalyseRow(on: Boolean, onChange: (Boolean) -> Unit) =
    SwitchRow(on, onChange, R.string.settings_auto_analyse, R.string.settings_auto_analyse_detail)

@Composable
private fun SwitchRow(on: Boolean, onChange: (Boolean) -> Unit, @StringRes title: Int, @StringRes detail: Int) {
    ListItem(
        content = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(detail)) },
        trailingContent = { Switch(checked = on, onCheckedChange = null) },
        modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange),
    )
}

private const val MIC = Manifest.permission.RECORD_AUDIO

private fun Context.micGranted() = checkSelfPermission(MIC) == PackageManager.PERMISSION_GRANTED

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

internal fun Context.openAppSettings() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
)
