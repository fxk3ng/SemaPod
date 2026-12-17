/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LoudnessStageTest {
    private val fs = 16_000
    private val signal = TwoSpeakers.signal(fs, offsetDb = 12.0, amplitude = 0.5)

    private val pcm = object : PcmStore {
        override val decoderId = "fake"

        override suspend fun fingerprint(episodeId: Long) = "fp"

        override suspend fun open(episodeId: Long) = object : PcmSource {
            override val sampleRate = fs
            override val durationMs = signal.first.size * 1_000L / fs

            override suspend fun read(range: TimeRange) =
                signal.first.copyOfRange((range.startMs * fs / 1_000).toInt(), (range.endMs * fs / 1_000).toInt())
        }

        override suspend fun release(episodeId: Long) = Unit
    }

    /** One word a second in each turn, labelled by the publisher ("pub:A"), as SOURCE/SYNC store them. */
    private fun words() = signal.second.flatMap { t ->
        (t.startMs until t.endMs step 1_000).map {
            SemWord("w", it, it + 800, 0.9f, sourceSpeaker = "pub:${t.speaker}")
        }
    }

    @Test
    fun publisherSpeakerLabelsGiveAPerSpeakerCurveThatSurvivesStorage() = runTest {
        val sem = InMemorySem()
        sem.saveWords(EP, words(), StageRecord("source", "publisher:exact", 1, "h", 1))
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(LoudnessStage(pcm)), sem, InMemoryChunks()) { 1L }.run(EP))
        val stored = assertNotNull(EpisodeLoudness.decode(sem.artifact(EP, EpisodeLoudness.ARTIFACT_KEY)!!))
        assertEquals(12.0, stored.speakers.getValue("pub:A").lufs - stored.speakers.getValue("pub:B").lufs, 0.1)
        assertEquals(TwoSpeakers.TURNS, stored.turns.size)
        val curve = stored.curve(-16.0)
        assertEquals(12f, curve.gainsDb.max() - curve.gainsDb.min(), 0.1f)
    }

    @Test
    fun turnsJoinOneSpeakersWordsAcrossShortPauses() {
        val w = listOf(
            SemWord("a", 0, 500, 1f, speakerId = "S1"),
            SemWord("b", 1_500, 2_000, 1f, speakerId = "S1"),
            SemWord("c", 5_000, 5_500, 1f, speakerId = "S1"), // 3 s pause: a new turn
            SemWord("d", 5_600, 6_000, 1f, speakerId = "S2"),
            SemWord("e", 6_100, 6_500, 1f),
        )
        assertEquals(listOf(Turn(0, 2_000, "S1"), Turn(5_000, 5_500, "S1"), Turn(5_600, 6_000, "S2")), Turns.of(w))
        assertTrue(Turns.of(listOf(SemWord("x", 0, 1, 1f))).isEmpty())
    }

    private companion object {
        const val EP = 4L
    }
}
