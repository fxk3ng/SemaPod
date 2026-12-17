/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.semapod.R
import app.semapod.sema.data.playback.QueuedEpisode
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text

/** [this] with the item at [from] taken out and put back at [to], as the player's moveMediaItem does. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> = if (from == to || from !in indices || to !in indices) {
    this
} else {
    toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * The queue (S1-21): drag a row by its handle; the others make room while the finger moves, and the player is told
 * once, when it lifts. TalkBack gets "Move up" and "Move down" actions instead.
 */
@Composable
internal fun QueueList(
    queue: List<QueuedEpisode>,
    currentEpisodeId: Long?,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    var items by remember(queue) { mutableStateOf(queue) }
    val drag = remember { DragState() }
    val listState = rememberLazyListState()
    LazyColumn(state = listState, modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        itemsIndexed(items, key = { _, q -> q.episodeId }) { index, q ->
            val dragged = drag.key == q.episodeId
            val handle = Modifier.pointerInput(q.episodeId, queue) {
                detectDragGestures(
                    onDragStart = { drag.start(q.episodeId, items.indexOfFirst { it.episodeId == q.episodeId }) },
                    onDragEnd = {
                        val to = items.indexOfFirst { it.episodeId == drag.key }
                        if (drag.from >= 0 && to >= 0 && to != drag.from) actions.moveInQueue(drag.from, to)
                        drag.stop()
                    },
                    onDragCancel = {
                        items = queue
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
            QueueRow(
                q = q,
                current = q.episodeId == currentEpisodeId,
                handleModifier = handle,
                onPlay = { actions.play(q.episodeId) },
                onRemove = { actions.removeFromQueue(q.episodeId) },
                onMove = { by -> actions.moveInQueue(index, (index + by).coerceIn(0, items.lastIndex)) },
                modifier = if (dragged) {
                    Modifier.zIndex(1f).graphicsLayer {
                        translationY = drag.offset
                        shadowElevation = DRAG_ELEVATION.toPx()
                    }
                } else {
                    Modifier.animateItem()
                },
                lifted = dragged,
            )
        }
    }
}

internal class DragState {
    var key by mutableStateOf<Long?>(null)
    var from by mutableIntStateOf(-1)
    var offset by mutableFloatStateOf(0f)

    fun start(key: Long, from: Int) {
        this.key = key
        this.from = from
        offset = 0f
    }

    fun stop() {
        key = null
        from = -1
        offset = 0f
    }
}

/** The row the dragged one's middle is over: (from, to, offset change that keeps it under the finger). */
internal fun swapTarget(listState: LazyListState, drag: DragState): Triple<Int, Int, Float>? {
    val visible = listState.layoutInfo.visibleItemsInfo
    val current = visible.firstOrNull { it.key == drag.key } ?: return null
    val middle = current.offset + drag.offset + current.size / 2f
    val target = visible.firstOrNull { it.key != drag.key && middle >= it.offset && middle < it.offset + it.size }
    return target?.let { Triple(current.index, it.index, (current.offset - it.offset).toFloat()) }
}

@Composable
private fun QueueRow(
    q: QueuedEpisode,
    current: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    onMove: (Int) -> Unit,
    modifier: Modifier = Modifier,
    handleModifier: Modifier = Modifier,
    lifted: Boolean = false,
) {
    val up = stringResource(R.string.player_queue_move_up)
    val down = stringResource(R.string.player_queue_move_down)
    ListItem(
        modifier = modifier
            .clickable(onClick = onPlay)
            .semantics {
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
        leadingContent = { Artwork(q.imageUrl, ART) },
        overlineContent = {
            if (current) {
                Text(
                    stringResource(R.string.player_now_playing),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            } else {
                q.podcastTitle?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        },
        content = { Text(q.title ?: "—", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = q.durationS?.let { s ->
            { Text(humanDuration(s * MS_PER_S).text(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRemove) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        stringResource(R.string.player_queue_remove),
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

private const val MS_PER_S = 1_000L
private val ART = 48.dp
private val DRAG_ELEVATION = 8.dp
