/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.playlists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.episodes.EpisodeActions

/** S5-16: one playlist. Play puts it in front of the queue, "Add to queue" after it; the queue stays. */
@Composable
fun PlaylistRoute(
    playlistId: Long,
    actions: EpisodeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlaylistsViewModel = hiltViewModel(),
) {
    val playlist by remember(playlistId) { viewModel.playlist(playlistId) }.collectAsStateWithLifecycle(null)
    val rows by remember(playlistId) { viewModel.episodes(playlistId) }.collectAsStateWithLifecycle(null)
    PlaylistScreen(
        name = playlist?.name.orEmpty(),
        rows = rows,
        actions = actions,
        playlistActions = PlaylistActions(
            remove = { viewModel.setMember(playlistId, it, member = false) },
            reorder = { viewModel.reorder(playlistId, it) },
            rename = { viewModel.rename(playlistId, it) },
            delete = {
                viewModel.delete(playlistId)
                onBack()
            },
        ),
        onBack = onBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    name: String,
    rows: List<EpisodeListRow>?,
    actions: EpisodeActions,
    playlistActions: PlaylistActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
                actions = { PlaylistMenu(name, playlistActions) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val list = rows ?: return@Column
            Summary(list, actions)
            if (list.isEmpty()) {
                Text(
                    stringResource(R.string.playlist_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                PlaylistList(list, actions, playlistActions)
            }
        }
    }
}

/** "3 episodes · 2 h 10 min", Play and Add to queue. */
@Composable
private fun Summary(rows: List<EpisodeListRow>, actions: EpisodeActions) {
    val ids = rows.filter { it.episode.enclosureUrl != null }.map { it.episode.id }
    val totalMs = rows.sumOf { it.durationMs ?: 0L }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        val count = pluralStringResource(R.plurals.library_episode_count, rows.size, rows.size)
        Text(
            if (totalMs > 0) "$count · ${humanDuration(totalMs).text()}" else count,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { actions.playAll(ids) }, enabled = ids.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                Text(stringResource(R.string.playlist_play), Modifier.padding(start = 8.dp))
            }
            OutlinedButton(onClick = { actions.enqueueAll(ids) }, enabled = ids.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_playlist_add), contentDescription = null)
                Text(stringResource(R.string.episode_add_to_queue), Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Rename and delete (asks first; the episodes stay in the library). */
@Composable
private fun PlaylistMenu(name: String, actions: PlaylistActions) {
    var open by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.episode_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.playlist_rename)) }, onClick = {
                open = false
                renaming = true
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.playlist_delete)) }, onClick = {
                open = false
                deleting = true
            })
        }
    }
    if (renaming) {
        PlaylistNameDialog(
            stringResource(R.string.playlist_rename),
            name,
            stringResource(R.string.action_save),
            { renaming = false },
        ) {
            actions.rename(it)
            renaming = false
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.playlist_delete)) },
            text = { Text(stringResource(R.string.playlist_delete_confirm, name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    actions.delete()
                }) { Text(stringResource(R.string.playlist_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
