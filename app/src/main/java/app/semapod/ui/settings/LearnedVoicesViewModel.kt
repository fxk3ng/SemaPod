/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.semapod.R
import app.semapod.speakers.LearnedVoices
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LearnedVoicesViewModel @Inject constructor(private val voices: LearnedVoices) : ViewModel() {
    private val state = MutableStateFlow<List<Pair<String, Int>>>(emptyList())

    /** Name and number of shows. */
    val people: StateFlow<List<Pair<String, Int>>> = state.asStateFlow()

    fun load() = then { }

    fun forget(name: String) = then { voices.forget(name) }

    fun forgetAll() = then { voices.forgetAll() }

    private fun then(change: suspend () -> Unit) {
        viewModelScope.launch {
            change()
            state.value = voices.people()
        }
    }
}

/** S3-03c/d: the people whose voices were learned; each can be deleted, or all at once. */
@Composable
internal fun LearnedVoicesRow(viewModel: LearnedVoicesViewModel = hiltViewModel()) {
    val people by viewModel.people.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    ListItem(
        content = { Text(stringResource(R.string.settings_learned_voices)) },
        supportingContent = { Text(stringResource(R.string.settings_learned_voices_detail)) },
        modifier = Modifier.clickable { open = true },
    )
    if (open) {
        LaunchedEffect(Unit) { viewModel.load() }
        LearnedVoicesDialog(people, viewModel::forget, viewModel::forgetAll) { open = false }
    }
}

@Composable
internal fun LearnedVoicesDialog(
    people: List<Pair<String, Int>>,
    onForget: (String) -> Unit,
    onForgetAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var sureAboutAll by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (sureAboutAll) R.string.settings_forget_voices_confirm else R.string.settings_learned_voices,
                ),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(
                        if (people.isEmpty()) R.string.settings_no_voices else R.string.settings_forget_voices_detail,
                    ),
                )
                if (!sureAboutAll) people.forEach { (name, shows) -> VoiceRow(name, shows) { onForget(name) } }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (sureAboutAll) {
                        onForgetAll()
                        onDismiss()
                    } else {
                        sureAboutAll = true
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (sureAboutAll) R.string.settings_forget_voices_action else R.string.settings_forget_voices,
                    ),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun VoiceRow(name: String, shows: Int, onForget: () -> Unit) = ListItem(
    content = { Text(name) },
    supportingContent = { Text(pluralStringResource(R.plurals.settings_voice_shows, shows, shows)) },
    trailingContent = {
        TextButton(onClick = onForget) { Text(stringResource(R.string.settings_forget_voices_action)) }
    },
)
