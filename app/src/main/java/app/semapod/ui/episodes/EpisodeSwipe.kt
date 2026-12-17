/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.common.rememberGestureFeedback
import app.semapod.ui.theme.LocalInteraction
import app.semapod.ui.theme.RowSwipe
import kotlinx.coroutines.launch

/**
 * [EpisodeRow] with swipe actions (S1-16; S5-24: chosen in Settings → Gestures & motion, by default right → play
 * next, left → played / unplayed). The row snaps back after the action; nothing is removed by a swipe.
 */
@Composable
fun SwipeableEpisodeRow(
    row: EpisodeListRow,
    playing: Boolean,
    actions: EpisodeActions,
    modifier: Modifier = Modifier,
    showPodcast: Boolean = false,
) {
    val settings = LocalInteraction.current
    val right = SwipeChoice.of(settings.swipeRight, row)
    val left = SwipeChoice.of(settings.swipeLeft, row)
    if (right == null && left == null) {
        EpisodeRow(row, playing, actions, modifier, showPodcast = showPodcast)
        return
    }
    val state = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val feedback = rememberGestureFeedback()
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = right != null,
        enableDismissFromEndToStart = left != null,
        backgroundContent = {
            when (state.dismissDirection) {
                SwipeToDismissBoxValue.StartToEnd -> right?.let { SwipeBackground(it, Arrangement.Start) }
                SwipeToDismissBoxValue.EndToStart -> left?.let { SwipeBackground(it, Arrangement.End) }
                SwipeToDismissBoxValue.Settled -> Unit
            }
        },
        onDismiss = { direction ->
            val choice = if (direction == SwipeToDismissBoxValue.StartToEnd) right else left
            choice?.let {
                feedback.confirm()
                it.run(actions, row)
            }
            scope.launch { state.reset() }
        },
    ) {
        EpisodeRow(row, playing, actions, showPodcast = showPodcast)
    }
}

/** A swipe as it applies to this row: its label and icon say what will happen (played or unplayed, …). */
internal class SwipeChoice(val swipe: RowSwipe, val label: Int, val icon: Int, val tertiary: Boolean) {
    fun run(actions: EpisodeActions, row: EpisodeListRow) {
        val id = row.episode.id
        when (swipe) {
            RowSwipe.OFF -> Unit

            RowSwipe.PLAY_NEXT -> actions.playNext(id)

            RowSwipe.ADD_TO_QUEUE -> actions.enqueue(id)

            RowSwipe.TOGGLE_PLAYED -> actions.setPlayed(id, !row.played)

            RowSwipe.TOGGLE_FAVORITE -> actions.setFavorite(id, !row.favorite)

            RowSwipe.DOWNLOAD -> when (row.downloadState) {
                DownloadState.DONE -> actions.deleteDownload(id)
                DownloadState.QUEUED, DownloadState.RUNNING -> actions.cancelDownload(id)
                DownloadState.FAILED, DownloadState.REMOVED, null -> actions.download(id)
            }
        }
    }

    companion object {
        /** Null when the swipe is off or can't apply (nothing to play or download). */
        fun of(swipe: RowSwipe, row: EpisodeListRow): SwipeChoice? {
            val playable = row.episode.enclosureUrl != null
            return when (swipe) {
                RowSwipe.OFF -> null

                RowSwipe.PLAY_NEXT ->
                    SwipeChoice(swipe, R.string.episode_play_next, R.drawable.ic_queue, false).takeIf { playable }

                RowSwipe.ADD_TO_QUEUE ->
                    SwipeChoice(swipe, R.string.episode_add_to_queue, R.drawable.ic_playlist_add, false)
                        .takeIf { playable }

                RowSwipe.TOGGLE_PLAYED -> SwipeChoice(
                    swipe,
                    if (row.played) R.string.episode_mark_unplayed else R.string.episode_mark_played,
                    R.drawable.ic_done,
                    true,
                )

                RowSwipe.TOGGLE_FAVORITE -> SwipeChoice(
                    swipe,
                    if (row.favorite) R.string.episode_unfavorite else R.string.episode_favorite,
                    if (row.favorite) R.drawable.ic_star_border else R.drawable.ic_star,
                    true,
                )

                RowSwipe.DOWNLOAD -> when (row.downloadState) {
                    DownloadState.DONE ->
                        SwipeChoice(swipe, R.string.episode_delete_download, R.drawable.ic_close, true)

                    DownloadState.QUEUED, DownloadState.RUNNING ->
                        SwipeChoice(swipe, R.string.episode_cancel_download, R.drawable.ic_close, true)

                    DownloadState.FAILED, DownloadState.REMOVED, null ->
                        SwipeChoice(swipe, R.string.episode_download, R.drawable.ic_download, false)
                }.takeIf { playable }
            }
        }
    }
}

@Composable
private fun RowScope.SwipeBackground(choice: SwipeChoice, arrangement: Arrangement.Horizontal) {
    val color: Color = MaterialTheme.colorScheme.run { if (choice.tertiary) tertiaryContainer else primaryContainer }
    Row(
        Modifier.fillMaxSize().background(color).padding(horizontal = 24.dp),
        horizontalArrangement = arrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(choice.icon), contentDescription = null)
        Text(stringResource(choice.label), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
    }
}
