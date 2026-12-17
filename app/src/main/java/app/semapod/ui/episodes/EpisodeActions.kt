/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.sem.AnalysedEpisode
import app.semapod.ui.analysis.AnalysisStatesViewModel
import app.semapod.ui.clips.ClipStart
import app.semapod.ui.library.DownloadsViewModel
import app.semapod.ui.player.PlayerViewModel

/** Everything an episode row or page can do; plain lambdas keep the composables previewable. */
data class EpisodeActions(
    val open: (episodeId: Long) -> Unit = {},
    val openPodcast: (podcastId: Long) -> Unit = {},
    val play: (Long) -> Unit = {},
    val togglePlayPause: () -> Unit = {},
    val playFrom: (episodeId: Long, positionMs: Long) -> Unit = { _, _ -> },
    val playNext: (Long) -> Unit = {},
    val enqueue: (Long) -> Unit = {},
    val download: (Long) -> Unit = {},
    val cancelDownload: (Long) -> Unit = {},
    val deleteDownload: (Long) -> Unit = {},
    val setPlayed: (Long, Boolean) -> Unit = { _, _ -> },
    val markOlderPlayed: (EpisodeListRow) -> Unit = {},
    val setFavorite: (Long, Boolean) -> Unit = { _, _ -> },
    /** S5-20: the person page for someone in an episode. */
    val openPerson: (episodeId: Long, nameKey: String) -> Unit = { _, _ -> },
    /** S5-16: opens the playlist chooser for the episode. */
    val addToPlaylist: (Long) -> Unit = {},
    /** S5-16: a playlist in front of the queue, or after it. */
    val playAll: (List<Long>) -> Unit = {},
    val enqueueAll: (List<Long>) -> Unit = {},
    val share: (EpisodeListRow) -> Unit = {},
    /** S1-20: the transcript, also of an episode that is neither playing nor downloaded. */
    val openTranscript: (Long) -> Unit = {},
    /** S4-05: the clip editor over the tabs. */
    val openClip: (ClipStart) -> Unit = {},
    /** S1-20: the episode's analysis, read from Compose state so a row recomposes when it changes. */
    val analysisOf: (Long) -> AnalysisState? = { null },
    /** S5-23: what the analysis left for the episode (ads, chapters), for the badge on its row. */
    val analysedOf: (Long) -> AnalysedEpisode? = { null },
)

/**
 * Wires [EpisodeActions] to the player, downloads and marks. Sharing hands text to Android's share sheet; nothing
 * is sent unless the listener picks an app there (rule 1).
 */
@Composable
fun rememberEpisodeActions(
    onOpenEpisode: (Long) -> Unit,
    onOpenPodcast: (Long) -> Unit,
    onOpenTranscript: (Long) -> Unit = {},
    onAddToPlaylist: (Long) -> Unit = {},
    onOpenPerson: (Long, String) -> Unit = { _, _ -> },
    onOpenClip: (ClipStart) -> Unit = {},
    player: PlayerViewModel = hiltViewModel(),
    downloads: DownloadsViewModel = hiltViewModel(),
    episodes: EpisodesViewModel = hiltViewModel(),
    analyses: AnalysisStatesViewModel = hiltViewModel(),
): EpisodeActions {
    val context = LocalContext.current
    val analysisStates = analyses.states.collectAsStateWithLifecycle()
    val analysed = analyses.analysed.collectAsStateWithLifecycle()
    return remember(
        player,
        downloads,
        episodes,
        onOpenEpisode,
        onOpenPodcast,
        onOpenTranscript,
        onAddToPlaylist,
        onOpenPerson,
        onOpenClip,
    ) {
        val p = player.actions
        val d = downloads.actions
        EpisodeActions(
            open = onOpenEpisode,
            openPodcast = onOpenPodcast,
            openTranscript = onOpenTranscript,
            openClip = onOpenClip,
            analysisOf = { analysisStates.value[it] },
            analysedOf = { analysed.value[it] },
            play = p.play,
            togglePlayPause = p.togglePlayPause,
            playFrom = p.playFrom,
            playNext = p.playNext,
            enqueue = p.enqueue,
            download = d.download,
            cancelDownload = d.cancel,
            deleteDownload = d.delete,
            setPlayed = episodes::setPlayed,
            markOlderPlayed = episodes::markOlderPlayed,
            setFavorite = episodes::setFavorite,
            addToPlaylist = onAddToPlaylist,
            openPerson = onOpenPerson,
            playAll = p.playAll,
            enqueueAll = p.enqueueAll,
            share = { row ->
                val now = player.state.value
                val position = if (now.episodeId == row.episode.id) now.positionMs else row.positionMs ?: 0
                val text = EpisodeText.share(
                    title = row.episode.title ?: row.episode.stableId,
                    podcast = row.podcastTitle,
                    link = row.episode.link,
                    audioUrl = row.episode.enclosureUrl,
                    positionMs = position,
                )
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        )
    }
}
