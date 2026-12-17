/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.transcript

import app.semapod.feature.transcript.AnalysisStatus
import app.semapod.feature.transcript.TranscriptLine
import app.semapod.player.playback.SkipSegment
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.SpeakerMerge
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.ChapterNote
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemanticEpisodeModel
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.speakers.TalkShare
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.publisher.PublisherSegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptMergeTest {
    private val segments =
        listOf(
            PublisherSegmentEntity(1, 0, 0, 2_000, "Hallo", "Anna"),
            PublisherSegmentEntity(1, 1, 2_000, 4_000, "Hi", null),
        )
    private val pubChapters = listOf(
        PublisherChapterEntity(1, 0, null, "Intro", null, null, true),
        PublisherChapterEntity(1, 60_000, null, "Ad", null, null, false),
    )

    @Test
    fun beforeAnalysisThePublisherTranscriptAndChaptersShow() {
        val d = TranscriptViewModel.merge(SemanticEpisodeModel(1), segments, pubChapters)
        assertFalse(d.analysed)
        assertEquals(listOf("pub:Anna", null), d.lines.map { it.speakerId })
        assertEquals("Anna", d.label("pub:Anna"))
        assertEquals(listOf("Intro"), d.chapters.map { it.title }) // the hidden chapter isn't listed
    }

    @Test
    fun afterAnalysisUtterancesLabelsNotesAndUserChaptersWin() {
        val sem = SemanticEpisodeModel(
            episodeId = 1,
            utterances = listOf(Utterance("A", 0, 1_000, "Hallo zusammen", 0, 1)),
            speakers = listOf(SemSpeaker("A", null, "Anna"), SemSpeaker("B", null)),
            chapters = listOf(Chapter(0, null, "AI", ChapterSource.AI)),
            summary = EpisodeSummary(
                listOf("One"),
                null,
                emptyList(),
                "de",
                chapterNotes = listOf(ChapterNote(0, "Begrüßung.")),
            ),
        )
        val d = TranscriptViewModel.merge(sem, segments, pubChapters)
        assertTrue(d.analysed)
        assertEquals(listOf("Hallo zusammen"), d.lines.map { it.text })
        assertEquals(mapOf("A" to "Anna"), d.speakerLabels)
        assertEquals(listOf("Intro" to "Begrüßung."), d.chapters.map { it.title to it.summary }) // publisher beats AI
        assertEquals(listOf("One"), d.tldr)

        val withUser = sem.copy(chapters = sem.chapters + Chapter(0, null, "Mine", ChapterSource.USER))
        assertEquals(
            listOf("Mine"),
            TranscriptViewModel.merge(withUser, segments, pubChapters).chapters.map {
                it.title
            },
        )
    }

    @Test
    fun aRunningAnalysisShowsItsLiveTranscriptOnlyWhenNothingBetterExists() {
        val live = listOf(Utterance(SpeakerMerge.UNKNOWN, 0, 1_000, "so far", 0, 1))
        val d = TranscriptViewModel.merge(SemanticEpisodeModel(1), emptyList(), emptyList(), live)
        assertTrue(d.preliminary)
        assertEquals(listOf<String?>(null), d.lines.map { it.speakerId }) // "?" gets no label or colour
        assertEquals(listOf("so far"), d.lines.map { it.text })

        // The publisher transcript beats it (ASR is skipped then anyway), and analysed utterances beat both.
        assertEquals(
            listOf("Hallo", "Hi"),
            TranscriptViewModel.merge(SemanticEpisodeModel(1), segments, emptyList(), live).lines.map {
                it.text
            },
        )
        val sem = SemanticEpisodeModel(1, utterances = listOf(Utterance("A", 0, 1_000, "final", 0, 1)))
        val done = TranscriptViewModel.merge(sem, segments, emptyList(), live)
        assertEquals(listOf("final"), done.lines.map { it.text })
        assertFalse(done.preliminary)
    }

    @Test
    fun analysisStatesMapToTheBanner() {
        assertEquals(AnalysisStatus(null, null), TranscriptViewModel.status(AnalysisState.Waiting))
        assertEquals(
            AnalysisStatus(StageId.ASR, 0.4f),
            TranscriptViewModel.status(AnalysisState.Running(StageId.ASR, 0.4f)),
        )
        listOf(AnalysisState.Idle, AnalysisState.Done, AnalysisState.Failed).forEach {
            assertNull(TranscriptViewModel.status(it))
        }
    }

    /** S3-04: the transcript's lines become the stretches to jump over; someone without a turn filters nothing. */
    @Test
    fun hearingOnePersonSkipsTheOthersToTheEnd() {
        val lines = listOf(
            TranscriptLine(0, 0, 60_000, "S1", "a"),
            TranscriptLine(1, 60_000, 90_000, "S2", "b"),
            TranscriptLine(2, 90_000, 200_000, null, "c"),
        )
        val share = TalkShare(setOf("S2"), "Anna Berg", 30_000, 0.3f)
        val filter = TranscriptViewModel.speakerFilter(7, lines, share)!!
        assertEquals(listOf(SkipSegment(0, 55_000), SkipSegment(90_400, SkipSegment.TO_END)), filter.skips)
        assertEquals("Anna Berg", filter.name)
        assertNull(TranscriptViewModel.speakerFilter(7, lines, share.copy(ids = setOf("S9"))))
    }
}
