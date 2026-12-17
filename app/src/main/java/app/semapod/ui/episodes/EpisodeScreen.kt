/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.LabeledIconButton
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.relativeDay
import app.semapod.ui.common.text
import app.semapod.ui.people.EpisodePeopleSection

@Composable
fun EpisodeRoute(
    episodeId: Long,
    playingEpisodeId: Long?,
    actions: EpisodeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EpisodesViewModel = hiltViewModel(),
) {
    val row by remember(episodeId) { viewModel.episode(episodeId) }.collectAsStateWithLifecycle(null)
    EpisodeScreen(
        row,
        playing = playingEpisodeId == episodeId,
        actions = actions,
        onBack = onBack,
        modifier = modifier,
        people = { EpisodePeopleSection(episodeId, onOpenPerson = actions.openPerson) },
    )
}

/** One episode: what it is, what you can do with it, and its show notes (S1-20). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeScreen(
    row: EpisodeListRow?,
    playing: Boolean,
    actions: EpisodeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    people: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
                actions = { if (row != null) TopActions(row, actions) },
            )
        },
    ) { padding ->
        if (row == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                Header(row, actions)
                EpisodeStatusLine(row, actions.analysisOf(row.episode.id), Modifier.padding(top = 8.dp), onPage = true)
                Buttons(row, playing, actions)
                people()
                PublisherPicks(row, actions)
                ShowNotes(row, actions)
            }
        }
    }
}

@Composable
private fun TopActions(row: EpisodeListRow, actions: EpisodeActions) {
    val id = row.episode.id
    Row {
        IconButton(onClick = { actions.setFavorite(id, !row.favorite) }) {
            Icon(
                painterResource(if (row.favorite) R.drawable.ic_star else R.drawable.ic_star_border),
                stringResource(if (row.favorite) R.string.episode_unfavorite else R.string.episode_favorite),
            )
        }
        IconButton(onClick = { actions.share(row) }) {
            Icon(painterResource(R.drawable.ic_share), stringResource(R.string.episode_share))
        }
        EpisodeMenu(row, actions)
    }
}

@Composable
private fun Header(row: EpisodeListRow, actions: EpisodeActions) {
    val e = row.episode
    Column {
        // S5-62: the artwork, the podcast's name and the line under it all lead to the podcast's page.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.player_open_podcast)) {
                actions.openPodcast(e.podcastId)
            },
        ) {
            Artwork(e.imageUrl ?: row.podcastImageUrl, ART)
            Column(Modifier.padding(start = 16.dp)) {
                row.podcastTitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val day = e.pubDateMs?.let { relativeDay(it) }
                val length = row.durationMs?.let { humanDuration(it).text() }
                listOfNotNull(day, length).takeIf { it.isNotEmpty() }?.let {
                    Text(
                        it.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        Text(
            e.title ?: e.stableId,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

/**
 * One full-width main button that says what it will do ("Resume · 24 min left"), then the other actions as
 * labelled icons (S1-21), instead of five outlined buttons of equal weight.
 */
@Composable
private fun Buttons(row: EpisodeListRow, playing: Boolean, actions: EpisodeActions) {
    val id = row.episode.id
    val playable = row.episode.enclosureUrl != null
    Column {
        Button(
            enabled = playable,
            onClick = { if (playing) actions.togglePlayPause() else actions.play(id) },
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        ) {
            Icon(
                painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(playLabel(row, playing), style = MaterialTheme.typography.titleMedium)
        }
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
        ) {
            LabeledIconButton(
                icon = R.drawable.ic_playlist_add,
                label = stringResource(R.string.episode_play_next_short),
                enabled = playable,
                onClick = { actions.playNext(id) },
            )
            DownloadButton(row, actions, playable)
            LabeledIconButton(
                icon = R.drawable.ic_transcript,
                label = stringResource(R.string.episode_transcript),
                onClick = { actions.openTranscript(id) },
            )
            LabeledIconButton(
                icon = R.drawable.ic_check_circle,
                label = stringResource(if (row.played) R.string.episode_played else R.string.episode_mark_played_short),
                active = row.played,
                onClick = { actions.setPlayed(id, !row.played) },
            )
        }
    }
}

@Composable
private fun playLabel(row: EpisodeListRow, playing: Boolean): String {
    val left = row.durationMs?.let { d -> humanDuration(d - (row.positionMs ?: 0)).text() }
    return when {
        playing -> stringResource(R.string.player_pause)
        row.inProgress && left != null -> stringResource(R.string.episode_resume_left, left)
        row.inProgress -> stringResource(R.string.episode_resume)
        left != null -> stringResource(R.string.episode_play_length, left)
        else -> stringResource(R.string.player_play)
    }
}

@Composable
private fun DownloadButton(row: EpisodeListRow, actions: EpisodeActions, playable: Boolean) {
    val id = row.episode.id
    when (row.downloadState) {
        DownloadState.DONE -> LabeledIconButton(
            icon = R.drawable.ic_download_done,
            label = stringResource(R.string.episode_downloaded),
            active = true,
            onClick = { actions.deleteDownload(id) },
        )

        DownloadState.QUEUED, DownloadState.RUNNING -> LabeledIconButton(
            icon = R.drawable.ic_close,
            label = stringResource(R.string.episode_cancel_download_short),
            onClick = { actions.cancelDownload(id) },
        )

        DownloadState.FAILED, DownloadState.REMOVED, null -> LabeledIconButton(
            icon = R.drawable.ic_download,
            label = stringResource(R.string.episode_download),
            enabled = playable,
            onClick = { actions.download(id) },
        )
    }
}

/**
 * The feed's show notes (HTML or plain text). Links open the browser only when tapped; images aren't loaded.
 * Timestamps like "12:34" play the episode from there.
 */
@Composable
private fun ShowNotes(row: EpisodeListRow, actions: EpisodeActions) {
    val e = row.episode
    val source = e.contentHtml?.takeIf { it.isNotBlank() } ?: e.summary?.takeIf { it.isNotBlank() }
    val linkColor = MaterialTheme.colorScheme.primary
    val empty = stringResource(R.string.episode_no_notes)
    val notes = remember(source, row.durationMs, linkColor, empty) {
        if (source == null) {
            AnnotatedString(empty)
        } else {
            val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
            val html = if ('<' in source) source else source.replace("\n", "<br>")
            val parsed = AnnotatedString.fromHtml(html, linkStyles = styles)
            buildAnnotatedString {
                append(parsed)
                EpisodeText.timestamps(parsed.text, row.durationMs).forEach { (range, ms) ->
                    addLink(
                        LinkAnnotation.Clickable("t$ms", styles) { actions.playFrom(e.id, ms) },
                        range.first,
                        range.last + 1,
                    )
                }
            }
        }
    }
    Column {
        Text(
            stringResource(R.string.episode_show_notes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        )
        Text(
            notes,
            style = MaterialTheme.typography.bodyMedium,
            color = if (source ==
                null
            ) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

private val ART = 96.dp
