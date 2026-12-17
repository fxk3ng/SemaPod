/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.NoProviderException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** S5-42, ADR-027: independent stages run side by side, and a stage that can't go on holds up only its own. */
class ParallelStagesTest {
    private val sem = InMemorySem()
    private val order = mutableListOf<String>()

    private fun stage(stageId: StageId, work: suspend (StageContext) -> Unit = {}) = object : PipelineStage {
        override val id = stageId
        override val version = 1

        override suspend fun inputHash(ctx: StageContext) = "h"

        override suspend fun run(ctx: StageContext, inputHash: String) {
            order += "$stageId starts"
            work(ctx)
            order += "$stageId ends"
            ctx.sem.saveStage(ctx.episodeId, ctx.stageRecord("m", version, inputHash))
        }
    }

    private fun runner(vararg stages: PipelineStage) =
        PipelineRunner(stages.toList(), sem, InMemoryChunks(), nowMs = { 1L })

    @Test
    fun theDiarizerWorksWhileTheRecognizerWaits() = runTest {
        val diarized = CompletableDeferred<Unit>()
        val done = runner(
            stage(StageId.ASR) { diarized.await() },
            stage(StageId.DIARIZE) { diarized.complete(Unit) },
            stage(StageId.MERGE),
        ).run(1)
        assertEquals(PipelineOutcome.Done(listOf(StageId.ASR, StageId.DIARIZE, StageId.MERGE), emptyList()), done)
        assertTrue(order.indexOf("MERGE starts") > order.indexOf("ASR ends"))
    }

    @Test
    fun aBusyLanguageModelHoldsUpOnlyWhatNeedsIt() = runTest {
        val stages = arrayOf(
            stage(StageId.ASR),
            stage(StageId.ADS) { throw PipelinePaused(LlmPause.REASON) },
            stage(StageId.DIARIZE),
            stage(StageId.MERGE),
            stage(StageId.LOUDNESS),
            stage(StageId.CHAPTERS),
        )
        val outcome = assertIs<PipelineOutcome.Paused>(runner(*stages).run(1))
        assertEquals(StageId.ADS to LlmPause.REASON, outcome.at to outcome.reason)
        assertEquals(setOf("asr", "diarize", "merge", "loudness"), sem.stages(1).keys)
        assertTrue("CHAPTERS starts" !in order)
    }

    @Test
    fun withoutAProviderTheOthersFinishBeforeTheRunGivesUp() = runTest {
        val none = NoProviderException(
            "diarizer",
            null,
            listOf(NoProviderException.Attempt("x", AiUnavailableException.Reason.NOT_INSTALLED)),
        )
        assertFailsWith<NoProviderException> {
            runner(stage(StageId.DIARIZE) { throw none }, stage(StageId.ASR), stage(StageId.ADS)).run(1)
        }
        assertEquals(setOf("asr", "ads"), sem.stages(1).keys)
    }

    @Test
    fun theSoundAnalysisStartsWhenTheHeadIsReadyAndTheRecognizerWhenItIsDone() = runTest {
        val heard = CompletableDeferred<Unit>()
        runner(
            stage(StageId.HEAD) {
                it.ready()
                heard.await()
            },
            stage(StageId.ACOUSTIC) { heard.complete(Unit) },
            stage(StageId.ASR),
        ).run(1)
        assertEquals("ASR starts", order.first { it.startsWith("ASR") })
        assertTrue(order.indexOf("ACOUSTIC starts") < order.indexOf("HEAD ends"))
        assertTrue(order.indexOf("ASR starts") > order.indexOf("HEAD ends"))
    }

    @Test
    fun outOfTimeWinsOverWaitingForAModel() = runTest {
        var late = false
        val guard = RunGuard { if (late) RunGuard.TIME_SLICE else null }
        val outcome = PipelineRunner(
            listOf(
                stage(StageId.CAST) { throw PipelinePaused(LlmPause.REASON) },
                stage(StageId.DIARIZE) {
                    late = true
                    it.checkpoint()
                },
            ),
            sem,
            InMemoryChunks(),
            guard,
            nowMs = { 1L },
        ).run(1)
        assertEquals(PipelineOutcome.Paused(StageId.DIARIZE, RunGuard.TIME_SLICE), outcome)
    }

    /** S5-55: a model that waits for the app in front doesn't keep the audio here; an unfinished listener does. */
    @Test
    fun theAudioIsHeardOnceAllThatListenAreDone() = runTest {
        val heard = mutableListOf<Long>()
        suspend fun run(vararg stages: PipelineStage) =
            PipelineRunner(stages.toList(), sem, InMemoryChunks(), onHeard = { heard += it }, nowMs = { 1L }).run(1)
        val asking = stage(StageId.ADS) { throw PipelinePaused(LlmPause.REASON) }
        run(stage(StageId.ASR), stage(StageId.DIARIZE) { throw PipelinePaused("later") }, asking)
        assertEquals(emptyList(), heard)
        run(stage(StageId.ASR), stage(StageId.DIARIZE), asking)
        assertEquals(listOf(1L), heard)
        run(asking)
        assertEquals(listOf(1L), heard)
    }

    @Test
    fun aStageMayOnlyHashWhatItWaitsFor() = runTest {
        val reader = object : PipelineStage by stage(StageId.DIARIZE) {
            override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.ASR)
        }
        assertFailsWith<IllegalStateException> { runner(reader).run(1) }
    }

    @Test
    fun everyStageIsDeclaredAfterWhatItWaitsFor() = StageId.entries.forEach { id ->
        (StageOrder.upstream(id) + StageOrder.ready(id)).forEach { up ->
            assertTrue(up.number < id.number, "$id waits for $up")
        }
    }

    @Test
    fun theBarOnlyGrowsAndNamesTheFirstRunningStage() = runTest {
        val seen = mutableListOf<PipelineProgress>()
        val diarized = CompletableDeferred<Unit>()
        runner(
            stage(StageId.ASR) {
                it.progress(0.5f)
                diarized.await()
            },
            stage(StageId.DIARIZE) {
                it.progress(0.5f)
                diarized.complete(Unit)
            },
        ).run(1) { seen += it }
        assertTrue(seen.zipWithNext().all { (a, b) -> b.overall >= a.overall })
        assertEquals(1f, seen.last().overall)
        assertTrue(seen.any { it.stage == StageId.ASR && it.overall == 0.5f })
    }

    @Test
    fun recognitionFillsMostOfTheBar() = runTest {
        // S5-62: with equal shares, half the recognition was 1/32 of a two-stage bar's way; it is half of ASR's share.
        val seen = mutableListOf<PipelineProgress>()
        runner(stage(StageId.ASR) { it.progress(0.5f) }, stage(StageId.CHAPTERS)).run(1) { seen += it }
        val total = StageWeights.of(StageId.ASR) + StageWeights.of(StageId.CHAPTERS)
        val half = seen.first { it.stage == StageId.ASR && it.stageFraction == 0.5f }
        assertEquals(0.5f * StageWeights.of(StageId.ASR) / total, half.overall, 1e-4f)
        assertTrue(half.overall > 0.45f)
    }
}
