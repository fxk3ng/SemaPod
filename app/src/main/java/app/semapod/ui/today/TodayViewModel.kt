/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.sema.core.listening.ListeningStats
import app.semapod.sema.core.listening.Saved
import app.semapod.sema.core.listening.TodayPlan
import app.semapod.sema.core.listening.Unfinished
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.UnfinishedRow
import app.semapod.sema.data.search.RoomSearchIndex
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

/** The dashboard's cards from the database; nothing here asks the network or a model. */
@HiltViewModel
class TodayViewModel @Inject constructor(private val db: SemaPodDatabase, source: TopicsSource) : ViewModel() {
    private val dao = db.dashboardDao()
    private val index = RoomSearchIndex(db)

    private val stretches = db.listeningDao().observeSince(System.currentTimeMillis() - WINDOW_MS)
        .map { rows -> rows.map { it.stretch() } }

    private val usual = stretches.map { ListeningStats.usualSessionMs(it) }

    private val chapters = combine(dao.observeUnfinished(CANDIDATES), usual) { rows, usual ->
        usual to chapters(rows, usual ?: DEFAULT_SITTING_MS)
    }

    /** The cards about listening itself. */
    private val listening = combine(stretches, dao.observeTotals()) { all, totals ->
        val recap = ListeningStats.recap(all, System.currentTimeMillis(), ::offset)
        val shows = dao.shows(recap.episodes.map { it.first }.take(MAX_IDS)).associateBy { it.episodeId }
        TodayState(
            rhythm = ListeningStats.rhythm(all, ::offset),
            recap = recap,
            topShow = recap.episodes.groupBy { shows[it.first]?.podcastTitle }
                .filterKeys { it != null }.maxByOrNull { (_, of) -> of.sumOf { it.second } }?.key,
            saved = Saved.of(totals.speedMs, totals.silenceMs, totals.adMs),
            loaded = true,
        )
    }

    private val people = combine(dao.observeHeardSpeakers(), dao.observePeople(), HeardPeople::of)

    /** Comes after the rest: a big library's embeddings take a moment to read. */
    private val topics = combine(source.topics.onStart { emit(emptyList()) }, source.thread) { topics, thread ->
        val ids = topics.flatMap { it.chapters } + thread?.next.orEmpty() + listOfNotNull(thread?.from)
        val shows = ids.map { it.episodeId }.distinct().chunked(MAX_IDS).flatMap { dao.shows(it) }
        TodayState(
            topics = topics,
            thread = thread,
            shows = shows.mapNotNull { s -> s.podcastTitle?.let { s.episodeId to it } }.toMap(),
        )
    }.onStart { emit(TodayState()) }

    private val cards = combine(
        listening,
        chapters,
        people,
        db.clipDao().observeAll(),
    ) { own, (usual, chapters), people, clips ->
        own.copy(usualMs = usual, chapters = chapters, people = people, clips = clips.take(CLIPS))
    }

    val state: StateFlow<TodayState> = combine(cards, topics) { own, t ->
        own.copy(topics = t.topics, thread = t.thread, shows = t.shows)
    }.conflate().flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TodayState())

    /** Deletes what the player wrote down about listening; progress and queue stay. */
    fun forget() {
        viewModelScope.launch { db.listeningDao().forget() }
    }

    private suspend fun chapters(rows: List<UnfinishedRow>, budgetMs: Long): List<TodayChapter> {
        val byId = rows.associateBy { it.episodeId }
        val unfinished = rows.map { row ->
            Unfinished(row.episodeId, row.positionMs, row.durationMs, db.contentChapters(index, row.episodeId))
        }
        return TodayPlan.pick(unfinished, budgetMs).map {
            val row = byId.getValue(it.episodeId)
            TodayChapter(it, row.podcastTitle, row.imageUrl)
        }
    }

    private fun offset(atMs: Long): Long =
        ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(atMs)).totalSeconds * MS_PER_S

    private companion object {
        /** Habits change: the rhythm and the usual sitting are the last twelve weeks'. */
        const val WINDOW_MS = 84L * 24 * 3_600_000
        const val DEFAULT_SITTING_MS = 30 * 60_000L
        const val CANDIDATES = 12
        const val CLIPS = 10
        const val MAX_IDS = 500
        const val MS_PER_S = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
