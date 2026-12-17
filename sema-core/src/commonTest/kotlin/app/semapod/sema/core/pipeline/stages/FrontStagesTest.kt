/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.PcmSource
import app.semapod.ai.fake.EpisodeFixture
import app.semapod.ai.fake.FakeProviders
import app.semapod.ai.fake.FixtureRegion
import app.semapod.ai.fake.FixtureTurn
import app.semapod.ai.fake.FixtureWord
import app.semapod.ai.fake.SilentPcmSource
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.SourceInput
import app.semapod.sema.core.pipeline.SourceStage
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.PublisherTranscript
import app.semapod.sema.core.publisher.TranscriptSegment
import app.semapod.sema.core.tuning.AnalysisTuning
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FrontStagesTest {
    /** 150 s, a word every 500 ms except a 45 s gap (55–100 s) of music, two speakers. */
    private val fixture = EpisodeFixture(
        language = "de",
        durationMs = 150_000,
        words = (0 until 300).map { it * 500L }.filter { it < 55_000 || it >= 100_000 }
            .map { FixtureWord("w$it", it, it + 400, 0.9f) },
        regions = listOf(
            FixtureRegion(0, 55_000, "speech"),
            FixtureRegion(55_000, 100_000, "music"),
            FixtureRegion(100_000, 150_000, "speech"),
        ),
        turns = listOf(FixtureTurn(0, 55_000, "A"), FixtureTurn(100_000, 150_000, "B")),
    )
    private val router = DefaultCapabilityRouter(FakeProviders.forFixture(fixture))
    private val pcm = FakePcm(fixture.durationMs)

    @Test
    fun asrPathTranscribesEveryWordOnceWithLanguageAndSkipsSilentWindows() = runTest {
        val sem = InMemorySem()
        val chunks = InMemoryChunks()
        val outcome = runner(sem, chunks, PublisherTranscriptSource { SourceInput(null, fixture.durationMs) }).run(EP)

        assertEquals(
            PipelineOutcome.Done(
                listOf(
                    StageId.SOURCE,
                    StageId.DECODE,
                    StageId.VAD,
                    StageId.LANGID,
                    StageId.ASR,
                    StageId.ALIGN,
                    StageId.DIARIZE,
                    StageId.MERGE,
                ),
                emptyList(),
            ),
            outcome,
        )
        val words = sem.load(EP).words
        assertEquals(fixture.words.map { it.w }, words.map { it.text })
        assertEquals(fixture.words.map { it.s to it.e }, words.map { it.startMs to it.endMs })
        assertTrue(words.all { it.lang == "de" })
        assertEquals(4, chunks.puts) // windows 0, 1, 3, 4; window 2 (60–90 s) is all music
        assertEquals("skip:timed", sem.stages(EP).getValue("align").modelId)
        assertEquals(1, pcm.opens.distinct().size)

        // Diarize + merge: words before the music are A's, after it B's; one utterance per 30 s at most.
        val merged = sem.load(EP)
        assertEquals(setOf("A"), merged.words.filter { it.startMs < 55_000 }.map { it.speakerId }.toSet())
        assertEquals(setOf("B"), merged.words.filter { it.startMs >= 100_000 }.map { it.speakerId }.toSet())
        assertEquals(listOf("A", "B"), merged.speakers.map { it.id })
        assertEquals(listOf(55_000L, 50_000L), merged.speakers.map { it.talkTimeMs })
        assertEquals(merged.words.size, merged.utterances.sumOf { it.lastWord - it.firstWord + 1 })
        assertEquals("merge", sem.stages(EP).getValue("merge").modelId)
    }

    @Test
    fun coarsePublisherTranscriptSkipsAsrAndIsAligned() = runTest {
        val sem = InMemorySem()
        val transcript = PublisherTranscript.fromSegments(
            listOf(
                TranscriptSegment(0, 50_000, "Guten Morgen und willkommen", "Anna"),
                TranscriptSegment(100_000, 140_000, "Danke", "Ben"),
            ),
        )
        runner(sem, InMemoryChunks(), PublisherTranscriptSource { SourceInput(transcript, fixture.durationMs) }).run(EP)

        val stages = sem.stages(EP)
        assertEquals("skip:publisher", stages.getValue("asr").modelId)
        assertEquals("fake-aligner", stages.getValue("align").modelId)
        assertEquals(listOf("Guten", "Morgen", "und", "willkommen", "Danke"), sem.load(EP).words.map { it.text })
        // Diarization decides the speaker; the publisher's name is kept for labelling.
        assertEquals("B" to "Ben", sem.load(EP).words.last().let { it.speakerId to it.sourceSpeaker })
    }

    @Test
    fun withoutDownloadedAudioTheRunPausesAtDecode() = runTest {
        val noAudio = object : PcmStore by pcm {
            override suspend fun fingerprint(episodeId: Long): String? = null
        }
        val stages = listOf(SourceStage { SourceInput(null, null) }, DecodeStage(noAudio), VadStage(router, noAudio))
        val outcome = PipelineRunner(stages, InMemorySem(), InMemoryChunks()) { 1L }.run(EP)
        assertIs<PipelineOutcome.Paused>(outcome)
        assertEquals(StageId.DECODE, outcome.at)
        assertEquals(DecodeStage.NO_AUDIO, outcome.reason)
    }

    @Test
    fun decodeRecordsTheLengthOfTheAudioItHeard() = runTest {
        val sized = object : PcmStore by pcm {
            override suspend fun sourceBytes(episodeId: Long): Long = 12_345_678L
        }
        val sem = InMemorySem()
        PipelineRunner(listOf(SourceStage { SourceInput(null, null) }, DecodeStage(sized)), sem, InMemoryChunks()) {
            1L
        }.run(EP)
        assertEquals(12_345_678L, AnalysedAudio.decode(sem.artifact(EP, AnalysedAudio.KEY)))
        assertNotNull(sem.stages(EP)[StageId.DECODE.key])
    }

    @Test
    fun withoutALengthDecodeRecordsOnlyTheStage() = runTest {
        val sem = InMemorySem()
        PipelineRunner(listOf(SourceStage { SourceInput(null, null) }, DecodeStage(pcm)), sem, InMemoryChunks()) {
            1L
        }.run(EP)
        assertNull(sem.artifact(EP, AnalysedAudio.KEY))
        assertNotNull(sem.stages(EP)[StageId.DECODE.key])
    }

    /**
     * S5-60: a merge of version 1 and a diarization that was off in an older version stay, and nothing after them
     * runs again; with recognition on, the old diarization doesn't.
     */
    @Test
    fun olderResultsThatComeOutTheSameStay() = runTest {
        val sem = InMemorySem()
        val chunks = InMemoryChunks()
        var on = false
        val publisher = PublisherTranscriptSource { SourceInput(null, fixture.durationMs) }
        fun run() = PipelineRunner(
            listOf(
                SourceStage(publisher),
                DecodeStage(pcm),
                VadStage(router, pcm),
                LangIdStage(router, pcm),
                AsrStage(router, pcm),
                AlignStage(router, pcm),
                DiarizeStage(router, pcm, enabled = { on }),
                MergeStage(),
            ),
            sem,
            chunks,
        ) { 1L }
        run().run(EP)
        // As an older version left them: the diarization's record, and the merge's made from it.
        sem.saveStage(EP, sem.stages(EP).getValue(StageId.DIARIZE.key).copy(stageVersion = 2))
        assertEquals(listOf(StageId.MERGE), (run().run(EP) as PipelineOutcome.Done).ran)
        sem.saveStage(EP, sem.stages(EP).getValue(StageId.MERGE.key).copy(stageVersion = 1))
        assertEquals(emptyList(), (run().run(EP) as PipelineOutcome.Done).ran)
        on = true
        assertEquals(listOf(StageId.DIARIZE, StageId.MERGE), (run().run(EP) as PipelineOutcome.Done).ran)
    }

    private fun runner(sem: InMemorySem, chunks: InMemoryChunks, publisher: PublisherTranscriptSource) = PipelineRunner(
        listOf(
            SourceStage(publisher),
            DecodeStage(pcm),
            VadStage(router, pcm),
            LangIdStage(router, pcm),
            AsrStage(router, pcm),
            AlignStage(router, pcm),
            DiarizeStage(router, pcm, tuning = { AnalysisTuning.BALANCED.copy(trustNames = false) }),
            MergeStage(),
        ),
        sem,
        chunks,
    ) { 1L }

    private class FakePcm(private val durationMs: Long) : PcmStore {
        val opens = mutableListOf<Long>()
        override val decoderId = "fake-decoder"

        override suspend fun fingerprint(episodeId: Long) = "fp-$episodeId"

        override suspend fun open(episodeId: Long): PcmSource {
            opens += episodeId
            return SilentPcmSource(durationMs)
        }

        override suspend fun release(episodeId: Long) = Unit
    }

    private companion object {
        const val EP = 9L
    }
}
