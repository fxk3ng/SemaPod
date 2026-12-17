/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ui.library.HEADLINE

/** The dashboard "Listening Brain" (S4-08). */
@Composable
fun TodayRoute(
    actions: TodayActions,
    modifier: Modifier = Modifier,
    viewModel: TodayViewModel = hiltViewModel(),
    asking: AskViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ask by asking.state.collectAsStateWithLifecycle()
    TodayScreen(state, actions, viewModel::forget, modifier) { AskCard(ask, asking::ask, actions) }
}

@Composable
fun TodayScreen(
    state: TodayState,
    actions: TodayActions,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
    ask: @Composable () -> Unit = {},
) {
    if (!state.loaded) return // a few queries: a spinner would only flash
    LazyColumn(
        modifier.fillMaxSize().testTag(TODAY),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "head") {
            Column(Modifier.padding(horizontal = PAGE)) {
                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(R.string.today_title),
                    style = MaterialTheme.typography.displaySmall.merge(HEADLINE),
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                )
            }
        }
        item(key = "ask") { ask() }
        item(key = "chapters") { ChaptersCard(state, actions) }
        item(key = "thread") { ThreadCard(state, actions) }
        item(key = "week") { WeekCard(state.recap, state.topShow) }
        item(key = "saved") { SavedCard(state.saved) }
        item(key = "rhythm") { RhythmCard(state.rhythm) }
        item(key = "topics") { TopicsCard(state, actions) }
        item(key = "people") { PeopleCard(state.people, actions) }
        item(key = "clips") { ClipsCard(state.clips, actions) }
        item(key = "privacy") { Privacy(onForget) }
    }
}

/** Where this data lives, and how to get rid of it. */
@Composable
private fun Privacy(onForget: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = PAGE)) {
        HorizontalDivider(Modifier.padding(bottom = 8.dp))
        Muted(stringResource(R.string.today_privacy))
        TextButton(onClick = { asking = true }) { Text(stringResource(R.string.today_forget)) }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.today_forget)) },
            text = { Text(stringResource(R.string.today_forget_detail)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onForget()
                }) { Text(stringResource(R.string.settings_forget_voices_action)) }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

internal const val TODAY = "today"
internal val PAGE = 16.dp
