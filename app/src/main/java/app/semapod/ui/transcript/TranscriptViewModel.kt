/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.transcript

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.feature.transcript.AnalysisStatus
import app.semapod.feature.transcript.ChapterEditor
import app.semapod.feature.transcript.SpeakerEdit
import app.semapod.feature.transcript.TranscriptData
import app.semapod.feature.transcript.TranscriptLine
import app.semapod.player.library.PublisherImporter
import app.semapod.player.playback.SkipSegment
import app.semapod.player.playback.SpeakerFilter
import app.semapod.player.playback.SpeakerFilterStore
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.core.pipeline.stages.SpeakerMerge
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.core.sem.SemanticEpisodeModel
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.speakers.SpeakerFocus
import app.semapod.sema.core.speakers.TalkShare
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.publisher.PublisherSegmentEntity
import app.semapod.sema.data.sem.SemStore
import app.semapod.speakers.EpisodeSpeakers
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/**
 * Transcript screen data: SEM utterances once an episode is analysed, the publisher's transcript segments before
 * that; chapters by precedence USER > publisher > AI, with AI notes on publisher chapters (S2-08).
 */
@HiltViewModel
class TranscriptViewModel @Inject constructor(
    private val db: SemaPodDatabase,
    private val analysis: AnalysisScheduler,
    private val importer: PublisherImporter,
    private val speakers: EpisodeSpeakers,
    private val filter: SpeakerFilterStore,
) : ViewModel() {
    private val store = SemStore(db.semDao())

    /** Live while an analysis writes (S2-11): every stage's output shows as soon as it is saved. */
    fun data(episodeId: Long): Flow<TranscriptData> {
        // S1-20: opened from an episode that never played, its publisher transcript isn't imported yet.
        viewModelScope.launch {
            try {
                importer.ensureImported(episodeId)
            } catch (_: IOException) {
                // offline or a broken file: the screen shows what is stored
            }
        }
        return transcript(episodeId)
    }

    private fun transcript(episodeId: Long): Flow<TranscriptData> = combine(
        store.observeTranscript(episodeId),
        store.observePreliminary(episodeId),
        db.publisherDao().observeSegments(episodeId),
        db.publisherDao().observeChapters(episodeId),
        analysis.state(episodeId),
    ) { sem, preliminary, segments, chapters, state ->
        merge(sem, segments, chapters, preliminary).copy(analysis = status(state))
    }.combine(flow { emit(db.episodeDao().get(episodeId)?.durationS?.let { it * MS_PER_S }) }) { data, feedMs ->
        data.copy(feedDurationMs = feedMs)
    }.combine(speakers.observe(episodeId)) { data, named ->
        if (data.analysed) data.copy(speakers = named(data.lines)) else data
    }.distinctUntilChanged()

    /** S3-03d: the listener confirms, changes or removes a speaker's name. */
    fun editSpeaker(episodeId: Long, speakerId: String, edit: SpeakerEdit) {
        viewModelScope.launch { speakers.edit(episodeId, speakerId, edit) }
    }

    val focused: StateFlow<SpeakerFilter?> = filter.filter

    /** S3-04: hear only [share]'s turns in this episode, or everybody (null). */
    fun focus(episodeId: Long, lines: List<TranscriptLine>, share: TalkShare?) =
        filter.set(share?.let { speakerFilter(episodeId, lines, it) })

    fun saveChapters(episodeId: Long, chapters: List<Chapter>) {
        viewModelScope.launch { store.saveChapters(episodeId, ChapterSource.USER, chapters, null) }
    }

    companion object {
        private const val MS_PER_S = 1_000L

        /** Lines by priority: analysed utterances, else the publisher transcript, else the running analysis's. */
        fun merge(
            sem: SemanticEpisodeModel,
            segments: List<PublisherSegmentEntity>,
            publisher: List<PublisherChapterEntity>,
            preliminary: List<Utterance> = emptyList(),
        ): TranscriptData {
            val analysed = sem.utterances.isNotEmpty()
            val live = !analysed && segments.isEmpty() && preliminary.isNotEmpty()
            val lines = when {
                analysed -> sem.utterances.lines()

                live -> preliminary.lines()

                else -> segments.map {
                    // Rows imported before labels were split may still carry "Speaker 0:" in the text.
                    val (text, speaker) = SpeakerLabel.split(it.text, it.speaker)
                    TranscriptLine(it.idx, it.startMs, it.endMs, speaker?.let { s -> "pub:$s" }, text)
                }
            }
            val notes = sem.summary?.chapterNotes.orEmpty().associate { it.startMs to it.summary }
            val pub = publisher.map {
                Chapter(
                    it.startMs,
                    it.endMs,
                    it.title,
                    ChapterSource.PUBLISHER,
                    summary = notes[it.startMs],
                    toc = it.toc,
                )
            }
            val chapters = ChapterEditor.effective(
                user = sem.chapters.filter { it.source == ChapterSource.USER },
                publisher = pub,
                ai = sem.chapters.filter { it.source == ChapterSource.AI },
            )
            return TranscriptData(
                lines = lines,
                speakerLabels = sem.speakers.mapNotNull { s ->
                    SpeakerLabel.shown(s.id, s.label)?.let { s.id to it }
                }.toMap(),
                chapters = chapters,
                tldr = sem.summary?.tldr.orEmpty(),
                quotes = sem.summary?.quotes.orEmpty(),
                talkMs = sem.speakers.filter { it.id != SpeakerMerge.UNKNOWN }.associate { it.id to it.talkTimeMs },
                analysed = analysed,
                preliminary = live,
            )
        }

        fun status(state: AnalysisState): AnalysisStatus? = when (state) {
            AnalysisState.Waiting -> AnalysisStatus(stage = null, progress = null)
            is AnalysisState.Running -> AnalysisStatus(state.stage, state.overall)
            AnalysisState.Idle, AnalysisState.Done, AnalysisState.Failed -> null
        }

        /** Null when the person never takes a real turn: there is nothing to hear then. */
        fun speakerFilter(episodeId: Long, lines: List<TranscriptLine>, share: TalkShare): SpeakerFilter? {
            val said = lines.mapNotNull { l -> l.speakerId?.let { Utterance(it, l.startMs, l.endMs, "", 0, 0) } }
            val skips = SpeakerFocus.skips(said, share.ids).map {
                SkipSegment(it.startMs, it.endMs ?: SkipSegment.TO_END)
            }
            return SpeakerFilter(episodeId, share.ids, share.name, skips).takeIf { skips.isNotEmpty() }
        }

        /** "?" is the merge's unknown speaker: no label, no colour. */
        private fun List<Utterance>.lines() = mapIndexed { i, u ->
            TranscriptLine(i, u.startMs, u.endMs, u.speakerId.takeUnless { it == SpeakerMerge.UNKNOWN }, u.text)
        }
    }
}
