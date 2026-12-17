/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.semapod.R
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.episodes.EpisodeActions
import app.semapod.ui.library.LIST_END
import app.semapod.ui.player.DragState
import app.semapod.ui.player.moved
import app.semapod.ui.player.swapTarget

/**
 * A playlist's episodes: tap opens one, × takes it out, the handle drags it (stored when the finger lifts), as in
 * the queue. TalkBack gets "Move up" and "Move down".
 */
@Composable
internal fun PlaylistList(rows: List<EpisodeListRow>, actions: EpisodeActions, playlist: PlaylistActions) {
    var items by remember(rows) { mutableStateOf(rows) }
    val drag = remember { DragState() }
    val listState = rememberLazyListState()
    val store: (List<EpisodeListRow>) -> Unit = { playlist.reorder(it.map { r -> r.episode.id }) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LIST_END),
    ) {
        itemsIndexed(items, key = { _, r -> r.episode.id }) { index, row ->
            val id = row.episode.id
            val handle = Modifier.pointerInput(id, rows) {
                detectDragGestures(
                    onDragStart = { drag.start(id, items.indexOfFirst { it.episode.id == id }) },
                    onDragEnd = {
                        if (drag.from >= 0 && items.indexOfFirst { it.episode.id == id } != drag.from) store(items)
                        drag.stop()
                    },
                    onDragCancel = {
                        items = rows
                        drag.stop()
                    },
                ) { change, amount ->
                    change.consume()
                    drag.offset += amount.y
                    swapTarget(listState, drag)?.let { (i, j, shift) ->
                        items = items.moved(i, j)
                        drag.offset += shift
                    }
                }
            }
            val lifted = drag.key == id
            PlaylistRow(
                row = row,
                onOpen = { actions.open(id) },
                onRemove = { playlist.remove(id) },
                onMove = { by -> store(items.moved(index, (index + by).coerceIn(0, items.lastIndex))) },
                handleModifier = handle,
                lifted = lifted,
                modifier = if (lifted) {
                    Modifier.zIndex(1f).graphicsLayer {
                        translationY = drag.offset
                        shadowElevation = DRAG_ELEVATION.toPx()
                    }
                } else {
                    Modifier.animateItem()
                },
            )
        }
    }
}

@Composable
private fun PlaylistRow(
    row: EpisodeListRow,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onMove: (Int) -> Unit,
    lifted: Boolean,
    modifier: Modifier = Modifier,
    handleModifier: Modifier = Modifier,
) {
    val up = stringResource(R.string.player_queue_move_up)
    val down = stringResource(R.string.player_queue_move_down)
    ListItem(
        modifier = modifier.clickable(onClick = onOpen).semantics {
            customActions = listOf(
                CustomAccessibilityAction(up) { onMove(-1).let { true } },
                CustomAccessibilityAction(down) { onMove(1).let { true } },
            )
        },
        colors = if (lifted) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        } else {
            ListItemDefaults.colors()
        },
        leadingContent = {
            Artwork(
                row.episode.imageUrl ?: row.podcastImageUrl,
                ART,
                Modifier.alpha(if (row.played) PLAYED_ALPHA else 1f),
            )
        },
        overlineContent = row.podcastTitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        content = { Text(row.episode.title ?: "—", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = row.durationMs?.let { ms ->
            {
                val time = if (row.played) stringResource(R.string.episode_played) else humanDuration(ms).text()
                Text(time, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRemove) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        stringResource(R.string.playlist_remove),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    painterResource(R.drawable.ic_drag_handle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = handleModifier.padding(8.dp).size(24.dp),
                )
            }
        },
    )
}

private val ART = 48.dp
private val DRAG_ELEVATION = 8.dp
private const val PLAYED_ALPHA = 0.6f
