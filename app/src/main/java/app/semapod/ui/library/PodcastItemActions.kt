/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import app.semapod.R
import app.semapod.sema.data.library.PodcastWithCount

/** What a podcast in the library can do on tap and on long press (S1-20). */
data class PodcastItemActions(
    val open: (Long) -> Unit = {},
    val markAllPlayed: (Long) -> Unit = {},
    val unsubscribe: (Long) -> Unit = {},
)

/** The long-press menu of a podcast in the library; unsubscribing asks first. */
@Composable
internal fun PodcastItemMenu(
    podcast: PodcastWithCount,
    actions: PodcastItemActions,
    open: Boolean,
    onDismiss: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    Box {
        DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_item_open)) },
                onClick = {
                    onDismiss()
                    actions.open(podcast.id)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_item_mark_all_played)) },
                onClick = {
                    onDismiss()
                    actions.markAllPlayed(podcast.id)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_item_unsubscribe)) },
                onClick = {
                    onDismiss()
                    confirming = true
                },
            )
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.library_item_unsubscribe)) },
            text = {
                Text(stringResource(R.string.library_item_unsubscribe_confirm, podcast.title ?: podcast.feedUrl))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        actions.unsubscribe(podcast.id)
                    },
                ) { Text(stringResource(R.string.library_item_unsubscribe)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * Two-finger pinch reports its zoom factor; one finger is left alone, so the grid still scrolls (S1-20).
 * [onEnd] fires when the fingers lift, to store the result once rather than on every frame.
 */
internal fun Modifier.pinchToZoom(onZoom: (Float) -> Unit, onEnd: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var zoomed = false
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                if (zoom != 1f) {
                    zoomed = true
                    onZoom(zoom)
                    event.changes.forEach { it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
        if (zoomed) onEnd()
    }
}
