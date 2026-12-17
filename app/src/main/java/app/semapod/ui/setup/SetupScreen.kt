/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.setup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelState
import app.semapod.ui.settings.Model
import app.semapod.ui.settings.activity
import app.semapod.ui.settings.openAppSettings

/**
 * S5-62: the first start asks for everything the analysis needs at once (Felix, ASUS Zenfone 10, 2026-12-15: the
 * microphone came up only in Settings, a language pack only in the middle of an analysis). "Set up everything" asks
 * for the notifications, then the microphone, then downloads what the phone can get; "Later" leaves it all to
 * Settings.
 */
@Composable
fun SetupRoute(viewModel: SetupViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val models by viewModel.models.collectAsStateWithLifecycle()
    var notifications by rememberSaveable { mutableStateOf(context.notificationsGranted()) }
    var microphone by rememberSaveable { mutableStateOf(context.granted(MIC)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notifications = context.notificationsGranted()
        microphone = context.granted(MIC)
        viewModel.refresh()
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        microphone = ok
        asked = true
        viewModel.refresh(thenFetch = ok)
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        notifications = ok
        if (!microphone) askMic.launch(MIC) else viewModel.refresh(thenFetch = true)
    }
    val blocked = asked && !microphone && context.activity()?.shouldShowRequestPermissionRationale(MIC) == false
    val mic = { if (blocked) context.openAppSettings() else askMic.launch(MIC) }
    SetupPage(
        SetupState(notifications, microphone, blocked, models),
        onAll = {
            when {
                !notifications -> askNotifications.launch(NOTIFICATIONS)
                !microphone -> mic()
                else -> viewModel.refresh(thenFetch = true)
            }
        },
        onNotifications = { askNotifications.launch(NOTIFICATIONS) },
        onMicrophone = mic,
        onFetch = viewModel::fetch,
        onFinish = viewModel::finish,
    )
}

@Composable
internal fun SetupPage(
    state: SetupState,
    onAll: () -> Unit,
    onNotifications: () -> Unit,
    onMicrophone: () -> Unit,
    onFetch: (LanguageTag?) -> Unit,
    onFinish: () -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.setup_title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
                )
                Note(stringResource(R.string.setup_intro))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Permission(
                        R.string.setup_notifications,
                        stringResource(R.string.setup_notifications_detail),
                        state.notifications,
                        onNotifications,
                    )
                }
                Permission(
                    R.string.setup_microphone,
                    stringResource(R.string.mic_rationale),
                    state.microphone,
                    onMicrophone,
                    action = if (state.microphoneBlocked) R.string.setup_open_settings else R.string.setup_allow,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    stringResource(R.string.setup_models),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Note(stringResource(R.string.setup_models_note))
                state.models.forEach { Model(it, onFetch) }
                if (state.models.any { it.language == null && it.state == ModelState.UNAVAILABLE }) {
                    Note(stringResource(R.string.setup_no_text_model))
                }
            }
            Buttons(state.pending, onAll, onFinish)
        }
    }
}

@Composable
private fun Permission(
    title: Int,
    detail: String,
    granted: Boolean,
    onAsk: () -> Unit,
    action: Int = R.string.setup_allow,
) {
    ListItem(
        content = { Text(stringResource(title)) },
        supportingContent = { Text(detail) },
        trailingContent = {
            if (granted) {
                Icon(
                    painterResource(R.drawable.ic_check_circle),
                    contentDescription = stringResource(R.string.setup_allowed),
                    tint = MaterialTheme.colorScheme.primary,
                )
            } else {
                TextButton(onClick = onAsk) { Text(stringResource(action)) }
            }
        },
    )
}

@Composable
private fun Buttons(pending: Boolean, onAll: () -> Unit, onFinish: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        if (!pending) Note(stringResource(R.string.setup_background), Modifier.padding(bottom = 8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pending) {
                TextButton(onClick = onFinish) { Text(stringResource(R.string.setup_later)) }
                Button(onClick = onAll) { Text(stringResource(R.string.setup_all)) }
            } else {
                Button(onClick = onFinish) { Text(stringResource(R.string.setup_done)) }
            }
        }
    }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
)

private const val MIC = Manifest.permission.RECORD_AUDIO
private const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

private fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Before Android 13 notifications need no permission. */
private fun Context.notificationsGranted() =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(NOTIFICATIONS)
