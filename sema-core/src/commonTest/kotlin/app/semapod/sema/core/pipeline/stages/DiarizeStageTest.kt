/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.AudioRegion
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.DiarizationOptions
import app.semapod.ai.api.DiarizationResult
import app.semapod.ai.api.Diarizer
import app.semapod.ai.api.PcmSource
import app.semapod.ai.fake.EpisodeFixture
import app.semapod.ai.fake.FakeProviders
import app.semapod.ai.fake.FixtureTurn
import app.semapod.ai.fake.SilentPcmSource
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.RunGuard
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.speakers.InMemoryVoices
import app.semapod.sema.core.tuning.AnalysisTuning
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** S3-03a: speaker recognition is optional, and voices never go into the SEM. */
class DiarizeStageTest {
    private val fixture = EpisodeFixture(
        language = "en",
        durationMs = 120_000,
        turns = listOf(FixtureTurn(0, 60_000, "A"), FixtureTurn(60_000, 120_000, "B")),
    )
    private val pcm = object : PcmStore {
        override val decoderId = "fake"

        override suspend fun fingerprint(episodeId: Long) = "fp"

        override suspend fun open(episodeId: Long): PcmSource = SilentPcmSource(fixture.durationMs)

        override suspend fun release(episodeId: Long) = Unit
    }

    @Test
    fun switchedOnTheTurnsAreKeptAndTheVoicesGoToTheVoiceStoreOnly() = runTest {
        val sem = InMemorySem()
        val voices = InMemoryVoices()
        val stage = DiarizeStage(DefaultCapabilityRouter(FakeProviders.forFixture(fixture)), pcm, voices) { true }
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }.run(EP))

        val stored = Diarization.decode(sem.artifact(EP, DiarizeStage.KEY))
        assertEquals(listOf("A", "B"), stored.turns.map { it.speaker.value }.distinct())
        assertTrue(stored.embeddings.isEmpty())
        assertEquals(setOf("A", "B"), voices.load(EP).keys)
    }

    @Test
    fun switchedOffNothingIsRecognisedAndEarlierVoicesGo() = runTest {
        val sem = InMemorySem()
        val voices = InMemoryVoices()
        var on = true
        val stage = DiarizeStage(DefaultCapabilityRouter(FakeProviders.forFixture(fixture)), pcm, voices) { on }
        val runner = PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }
        runner.run(EP)
        val onHash = sem.stages(EP).getValue("diarize").inputHash

        on = false
        assertIs<PipelineOutcome.Done>(runner.run(EP))
        val record = sem.stages(EP).getValue("diarize")
        assertNotEquals(onHash, record.inputHash) // switching the setting runs the stage again
        assertEquals(DiarizeStage.OFF, record.modelId)
        assertTrue(Diarization.decode(sem.artifact(EP, DiarizeStage.KEY)).turns.isEmpty())
        assertTrue(voices.load(EP).isEmpty())
    }

    /** S5-45: nobody listens for speakers the publisher has named, unless the setting says so. */
    @Test
    fun speakersThePublisherNamesAreTrustedOnlyWhenTheSettingSaysSo() = runTest {
        fun words(a: String, b: String) = List(20) { i ->
            SemWord("w$i", i * 500L, i * 500L + 400, 0.9f, sourceSpeaker = if (i < 10) a else b)
        }
        suspend fun model(words: List<SemWord>, trust: Boolean): String {
            val sem = InMemorySem()
            sem.saveWords(EP, words, StageRecord("asr", "publisher", 1, "h", 1))
            val stage = DiarizeStage(
                DefaultCapabilityRouter(FakeProviders.forFixture(fixture)),
                pcm,
                InMemoryVoices(),
                { AnalysisTuning.BALANCED.copy(trustNames = trust) },
            )
            PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }.run(EP)
            return sem.stages(EP).getValue("diarize").modelId
        }
        val named = words("Mara Beispiel", "Jon Muster")
        assertEquals(DiarizeStage.PUBLISHER, model(named, trust = true))
        assertNotEquals(DiarizeStage.PUBLISHER, model(named, trust = false))
        assertNotEquals(DiarizeStage.PUBLISHER, model(words("Speaker 1", "Speaker 2"), trust = true))
        assertNotEquals(DiarizeStage.PUBLISHER, model(words("Mara Beispiel", "Mara Beispiel"), trust = true))
        val halfNamed = named.map { if (it.startMs < 2_500) it.copy(sourceSpeaker = null) else it }
        assertNotEquals(DiarizeStage.PUBLISHER, model(halfNamed, trust = true))
    }

    @Test
    fun theStepAndTheCoresOfTheSettingReachTheDiarizer() = runTest {
        var seen: DiarizationOptions? = null
        val real = FakeProviders.forFixture(fixture).diarizers.single()
        val listening = object : Diarizer by real {
            override suspend fun diarize(
                audio: PcmSource,
                speech: List<AudioRegion>,
                opts: DiarizationOptions,
            ): DiarizationResult = real.diarize(audio, speech, opts).also { seen = opts }
        }
        val router = DefaultCapabilityRouter(AiProviders(diarizers = listOf(listening)))
        val tuning = AnalysisTuning.BALANCED.copy(speakerStepMs = 5_000, speakerThreads = 4)
        val stage = DiarizeStage(router, pcm, InMemoryVoices(), { tuning })
        PipelineRunner(listOf(stage), InMemorySem(), InMemoryChunks()) { 1L }.run(EP)
        assertEquals(5_000L to 4, seen?.let { it.stepMs to it.threads })
    }

    @Test
    fun withoutADiarizerOnThePhoneTheStageEndsWithoutSpeakers() = runTest {
        val sem = InMemorySem()
        val stage = DiarizeStage(DefaultCapabilityRouter(AiProviders()), pcm, InMemoryVoices()) { true }
        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }.run(EP))
        assertTrue(sem.stages(EP).getValue("diarize").modelId.startsWith(DiarizeStage.NONE))
        assertTrue(Diarization.decode(sem.artifact(EP, DiarizeStage.KEY)).turns.isEmpty())
    }

    @Test
    fun anInterruptedRunKeepsItsFinishedPiecesUntilTheEpisodeIsDone() = runTest {
        val sem = InMemorySem()
        val voices = InMemoryVoices()
        val diarized = mutableListOf<String>()
        val real = FakeProviders.forFixture(fixture).diarizers.single()
        val inPieces = object : Diarizer by real {
            override suspend fun diarize(
                audio: PcmSource,
                speech: List<AudioRegion>,
                opts: DiarizationOptions,
            ): DiarizationResult {
                listOf("a", "b", "c").forEachIndexed { i, key ->
                    if (opts.pieces.load(key) == null) {
                        opts.pieces.next(i, 3)
                        diarized += key
                        opts.pieces.save(key, byteArrayOf(i.toByte()))
                    }
                }
                return real.diarize(audio, speech, opts)
            }
        }
        val stage = DiarizeStage(DefaultCapabilityRouter(AiProviders(diarizers = listOf(inPieces))), pcm, voices)
        val shortOfTime = object : RunGuard {
            override suspend fun pauseReason(): String? = null

            override suspend fun pauseReasonBefore(workMs: Long) = RunGuard.TIME_SLICE.takeIf { diarized.size == 2 }
        }
        val stopped = PipelineRunner(listOf(stage), sem, InMemoryChunks(), shortOfTime) { 1L }.run(EP)
        assertEquals(PipelineOutcome.Paused(StageId.DIARIZE, RunGuard.TIME_SLICE), stopped)
        assertEquals(2, voices.pieces.size)

        assertIs<PipelineOutcome.Done>(PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }.run(EP))
        assertEquals(listOf("a", "b", "c"), diarized)
        assertTrue(voices.pieces.isEmpty())
    }

    private companion object {
        const val EP = 7L
    }
}
