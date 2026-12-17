/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.R
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeListRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Episodes tab's lists (S1-14). */
enum class EpisodeFilter(@StringRes val label: Int) {
    NEW(R.string.episodes_new),

    /** S5-38: releases by day; the tab shows the calendar instead of a list. */
    CALENDAR(R.string.episodes_calendar),
    IN_PROGRESS(R.string.episodes_in_progress),
    DOWNLOADED(R.string.episodes_downloaded),

    /** S5-23: what the analysis has worked on. */
    ANALYSED(R.string.episodes_analysed),
    FAVORITES(R.string.episodes_favorites),

    /** S5-16: not an episode list; the tab shows the playlists instead. */
    PLAYLISTS(R.string.episodes_playlists),

    /** S4-05: the clips the listener kept, also not an episode list. */
    CLIPS(R.string.episodes_clips),
    HISTORY(R.string.episodes_history),
}

/** Episode lists and the listener's marks (played, favorite) for every screen that shows episodes. */
@HiltViewModel
class EpisodesViewModel @Inject constructor(db: SemaPodDatabase) : ViewModel() {
    private val lists = db.episodeListDao()
    private val marks = db.episodeMarksDao()

    fun list(filter: EpisodeFilter): Flow<List<EpisodeListRow>> = when (filter) {
        EpisodeFilter.NEW -> lists.observeNewest(NEWEST_LIMIT)
        EpisodeFilter.IN_PROGRESS -> lists.observeInProgress()
        EpisodeFilter.DOWNLOADED -> lists.observeDownloaded()
        EpisodeFilter.ANALYSED -> lists.observeAnalysed(HISTORY_LIMIT)
        EpisodeFilter.FAVORITES -> lists.observeFavorites()
        EpisodeFilter.CALENDAR, EpisodeFilter.PLAYLISTS, EpisodeFilter.CLIPS -> flowOf(emptyList())
        EpisodeFilter.HISTORY -> lists.observeHistory(HISTORY_LIMIT)
    }

    fun podcast(podcastId: Long): Flow<List<EpisodeListRow>> = lists.observePodcast(podcastId)

    fun episode(episodeId: Long): Flow<EpisodeListRow?> = lists.observeEpisode(episodeId)

    fun setPlayed(episodeId: Long, played: Boolean) {
        viewModelScope.launch { marks.setPlayed(listOf(episodeId), played) }
    }

    /** This episode and every older one of its podcast. */
    fun markOlderPlayed(row: EpisodeListRow) {
        viewModelScope.launch {
            val upTo = row.episode.pubDateMs ?: return@launch
            marks.setPlayed(marks.episodesUpTo(row.episode.podcastId, upTo), played = true)
        }
    }

    fun markAllPlayed(podcastId: Long) {
        viewModelScope.launch { marks.setPlayed(marks.episodesUpTo(podcastId, Long.MAX_VALUE), played = true) }
    }

    fun setFavorite(episodeId: Long, favorite: Boolean) {
        viewModelScope.launch { marks.setFavorite(episodeId, favorite, System.currentTimeMillis()) }
    }

    private companion object {
        /** The newest of all subscriptions; enough for "what's new" without loading tens of thousands. */
        const val NEWEST_LIMIT = 300
        const val HISTORY_LIMIT = 200
    }
}
