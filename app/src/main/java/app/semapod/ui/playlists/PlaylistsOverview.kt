/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import app.semapod.sema.data.playback.PlaylistSummary
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.library.LIST_END

/** S5-16: the Episodes tab's "Playlists": a new one, then each with its count and length. */
@Composable
fun PlaylistsRoute(
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlaylistsViewModel = hiltViewModel(),
) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf(false) }
    PlaylistsOverview(playlists ?: return, onOpen, onNew = { naming = true }, modifier)
    if (naming) {
        PlaylistNameDialog(
            title = stringResource(R.string.playlist_new),
            initial = "",
            confirm = stringResource(R.string.playlist_create),
            onDismiss = { naming = false },
        ) {
            viewModel.create(it)
            naming = false
        }
    }
}

@Composable
fun PlaylistsOverview(
    playlists: List<PlaylistSummary>,
    onOpen: (Long) -> Unit,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
        item(key = "new") {
            ListItem(
                content = { Text(stringResource(R.string.playlist_new)) },
                supportingContent = if (playlists.isEmpty()) {
                    { Text(stringResource(R.string.playlists_empty)) }
                } else {
                    null
                },
                leadingContent = {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(ART))
                },
                modifier = Modifier.clickable(onClick = onNew),
            )
        }
        items(playlists, key = { it.id }) { p ->
            val count = pluralStringResource(R.plurals.library_episode_count, p.count, p.count)
            ListItem(
                content = { Text(p.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(
                        if (p.totalS > 0) "$count · ${humanDuration(p.totalS * MS_PER_S).text()}" else count,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                leadingContent = { Artwork(p.imageUrl, ART) },
                modifier = Modifier.clickable { onOpen(p.id) },
            )
        }
    }
}

private val ART = 56.dp
private const val MS_PER_S = 1_000L
