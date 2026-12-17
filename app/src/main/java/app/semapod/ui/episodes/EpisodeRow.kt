/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.sem.AnalysedEpisode
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.relativeDay
import app.semapod.ui.common.text

/**
 * One episode in a list (S1-21): podcast and day above, the title, then time and state with small icons. The play
 * button carries a ring that fills as the episode is heard, so no separate progress bar is needed. Tap opens the
 * episode page; long press or ⋮ opens the menu.
 */
@Composable
fun EpisodeRow(
    row: EpisodeListRow,
    playing: Boolean,
    actions: EpisodeActions,
    modifier: Modifier = Modifier,
    showPodcast: Boolean = false,
) {
    val e = row.episode
    var menu by remember { mutableStateOf(false) }
    ListItem(
        // S1-20: a long press opens the row's menu, as in most podcast apps.
        modifier = modifier
            .combinedClickable(onLongClick = { menu = true }) { actions.open(e.id) }
            .alpha(if (row.played) PLAYED_ALPHA else 1f),
        leadingContent = if (showPodcast) {
            { Artwork(e.imageUrl ?: row.podcastImageUrl, ART) }
        } else {
            null
        },
        overlineContent = {
            val day = e.pubDateMs?.let { relativeDay(it) }
            val parts = listOfNotNull(row.podcastTitle.takeIf { showPodcast }, day)
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        content = {
            Text(
                e.title ?: e.stableId,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            EpisodeStatusLine(
                row,
                actions.analysisOf(e.id),
                Modifier.padding(top = 2.dp),
                analysed = actions.analysedOf(e.id),
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // S5-22: nothing to play (no audio in the feed): no button that looks like it would.
                if (row.episode.enclosureUrl != null) PlayButton(row, playing, actions)
                EpisodeMenu(row, actions, open = menu, onOpenChange = { menu = it })
            }
        },
    )
}

/**
 * Time ("1 h 52 min", "24 min left", "Played"), then icons for favorite, download and analysis (S5-23: what it
 * found); the analysis's progress while it runs. On the episode page ([onPage]) the length and time left are in
 * the header and the play button, so only a progress bar and the download and analysis states show.
 */
@Composable
fun EpisodeStatusLine(
    row: EpisodeListRow,
    analysis: AnalysisState?,
    modifier: Modifier = Modifier,
    onPage: Boolean = false,
    analysed: AnalysedEpisode? = null,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (onPage) "" else episodeStatus(row).orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.run { if (row.inProgress) primary else onSurfaceVariant },
                maxLines = 1,
            )
            if (row.favorite &&
                !onPage
            ) {
                StatusIcon(R.drawable.ic_star, stringResource(R.string.episode_favorite), primary = true)
            }
            if (!onPage || row.downloadState != DownloadState.DONE) DownloadIcon(row)
            if (!onPage) AnalysedBadge(analysis, analysed)
        }
        AnalysisRunning(analysis)
        val progress = row.progress
        if (onPage && row.inProgress && progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun StatusIcon(icon: Int, description: String, primary: Boolean = false) {
    Icon(
        painterResource(icon),
        contentDescription = description,
        tint = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp).size(STATUS_ICON),
    )
}

/** A check when downloaded; the percentage while downloading; a muted mark when it failed. */
@Composable
private fun DownloadIcon(row: EpisodeListRow) {
    when (row.downloadState) {
        DownloadState.DONE -> StatusIcon(R.drawable.ic_download_done, stringResource(R.string.episode_downloaded))

        DownloadState.QUEUED, DownloadState.RUNNING, DownloadState.FAILED -> {
            StatusIcon(R.drawable.ic_download, downloadStatus(row).orEmpty())
            Text(
                downloadStatus(row).orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (row.downloadState == DownloadState.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                modifier = Modifier.padding(start = 2.dp),
            )
        }

        DownloadState.REMOVED, null -> Unit
    }
}

/** "Played", "24 min left", or the plain length ("1 h 52 min"). */
@Composable
fun episodeStatus(row: EpisodeListRow): String? {
    val total = row.durationMs
    val position = row.positionMs ?: 0
    return when {
        row.episode.enclosureUrl == null -> stringResource(R.string.episode_no_audio)
        row.played -> stringResource(R.string.episode_played)
        position > 0 && total != null -> stringResource(R.string.duration_left, humanDuration(total - position).text())
        else -> total?.let { humanDuration(it).text() }
    }
}

@Composable
private fun downloadStatus(row: EpisodeListRow): String? = when (row.downloadState) {
    DownloadState.DONE -> stringResource(R.string.episode_downloaded)

    DownloadState.QUEUED -> stringResource(R.string.episode_download_queued)

    DownloadState.RUNNING -> row.bytesTotal?.takeIf { it > 0 }
        ?.let { stringResource(R.string.episode_downloading, ((row.bytesDone ?: 0) * PERCENT / it).toInt()) }
        ?: stringResource(R.string.episode_downloading_unknown)

    DownloadState.FAILED -> stringResource(R.string.episode_download_failed_short)

    DownloadState.REMOVED, null -> null
}

/** Play or pause, with a ring around it that fills as the episode is heard. */
@Composable
private fun PlayButton(row: EpisodeListRow, playing: Boolean, actions: EpisodeActions) {
    IconButton(
        onClick = { if (playing) actions.togglePlayPause() else actions.play(row.episode.id) },
        modifier = Modifier.size(PLAY_BUTTON),
    ) {
        Box(contentAlignment = Alignment.Center) {
            val progress = row.progress?.takeIf { row.inProgress } ?: 0f
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.size(RING),
                strokeWidth = 2.5.dp,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                gapSize = 0.dp,
            )
            val (icon, label) = if (playing) {
                R.drawable.ic_pause to R.string.player_pause
            } else {
                R.drawable.ic_play to R.string.player_play
            }
            Icon(
                painterResource(icon),
                stringResource(label),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** Queue, played, favorite, playlist, download and share; the same items as on the episode page. */
@Composable
fun EpisodeMenu(row: EpisodeListRow, actions: EpisodeActions, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    EpisodeMenu(row, actions, open, { open = it }, modifier)
}

/** The menu with its state outside, so a long press on the row can open it too. */
@Composable
fun EpisodeMenu(
    row: EpisodeListRow,
    actions: EpisodeActions,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = episodeMenuItems(row, actions)
    Box(modifier) {
        IconButton(onClick = { onOpenChange(true) }) {
            Icon(
                painterResource(R.drawable.ic_more_vert),
                stringResource(R.string.episode_more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { onOpenChange(false) }) {
            items.forEach { (label, run) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        onOpenChange(false)
                        run()
                    },
                )
            }
        }
    }
}

private fun episodeMenuItems(row: EpisodeListRow, actions: EpisodeActions): List<Pair<Int, () -> Unit>> {
    val id = row.episode.id
    val playable = row.episode.enclosureUrl != null
    return buildList {
        if (playable) {
            add(R.string.episode_play_next to { actions.playNext(id) })
            add(R.string.episode_add_to_queue to { actions.enqueue(id) })
        }
        if (row.played) {
            add(R.string.episode_mark_unplayed to { actions.setPlayed(id, false) })
        } else {
            add(R.string.episode_mark_played to { actions.setPlayed(id, true) })
        }
        if (row.episode.pubDateMs != null) add(R.string.episode_mark_older_played to { actions.markOlderPlayed(row) })
        if (row.favorite) {
            add(R.string.episode_unfavorite to { actions.setFavorite(id, false) })
        } else {
            add(R.string.episode_favorite to { actions.setFavorite(id, true) })
        }
        add(R.string.episode_add_to_playlist to { actions.addToPlaylist(id) })
        if (playable) {
            when (row.downloadState) {
                DownloadState.DONE -> add(R.string.episode_delete_download to { actions.deleteDownload(id) })

                DownloadState.QUEUED, DownloadState.RUNNING ->
                    add(R.string.episode_cancel_download to { actions.cancelDownload(id) })

                DownloadState.FAILED, DownloadState.REMOVED, null ->
                    add(R.string.episode_download to { actions.download(id) })
            }
        }
        add(R.string.episode_transcript to { actions.openTranscript(id) })
        add(R.string.episode_share to { actions.share(row) })
    }
}

private val ART = 56.dp
private val STATUS_ICON = 16.dp
private val PLAY_BUTTON = 48.dp
private val RING = 40.dp
private const val PLAYED_ALPHA = 0.6f
private const val PERCENT = 100L
