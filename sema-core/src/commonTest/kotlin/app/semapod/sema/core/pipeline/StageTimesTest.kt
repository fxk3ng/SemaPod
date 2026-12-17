/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class StageTimesTest {
    private val seen = mutableListOf<StageTime>()
    private var now = 0L

    private fun runner(stage: PipelineStage) = PipelineRunner(
        listOf(stage),
        InMemorySem(),
        InMemoryChunks(),
        nowMs = { now },
        times = { _, t -> seen += t },
    )

    private fun stage(work: suspend (StageContext) -> Unit) = object : PipelineStage {
        override val id = StageId.ADS
        override val version = 1

        override suspend fun inputHash(ctx: StageContext) = "h"

        override suspend fun run(ctx: StageContext, inputHash: String) {
            work(ctx)
            ctx.sem.saveStage(ctx.episodeId, ctx.stageRecord("m", version, inputHash))
        }
    }

    @Test
    fun aStageReportsItsTimeAndItsParts() = runTest {
        runner(
            stage {
                timed(PART_MODEL) { now += 40 }
                now += 10
            },
        ).run(1)
        assertEquals(50, seen.single().durationMs)
        assertEquals(StageTime.Result.DONE, seen.single().result)
        assertEquals(setOf(PART_MODEL), seen.single().parts.keys)
    }

    @Test
    fun interruptedAndFailedRunsReportToo() = runTest {
        runner(stage { throw PipelinePaused("later") }).run(1)
        assertFailsWith<IllegalStateException> { runner(stage { error("bug") }).run(1) }
        assertEquals(listOf(StageTime.Result.PAUSED, StageTime.Result.FAILED), seen.map { it.result })
    }

    /** Android stops a background run, or the user does: that is no failure. */
    @Test
    fun aRunStoppedFromOutsideCountsAsPaused() = runTest {
        val job = launch { runner(stage { awaitCancellation() }).run(1) }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(StageTime.Result.PAUSED, seen.single().result)
    }

    @Test
    fun theDurationCountsTheLastRunWithItsInterruptionsAndParallelStagesOnce() {
        fun t(s: StageId, from: Long, to: Long, r: StageTime.Result = StageTime.Result.DONE) = StageTime(s, from, to, r)
        val d = AnalysisDuration.of(
            listOf(
                t(StageId.ASR, 0, 1_000), // an earlier analysis
                t(StageId.ASR, 5_000, 5_500, StageTime.Result.PAUSED),
                t(StageId.ASR, 6_000, 7_000),
                t(StageId.DIARIZE, 6_500, 8_000),
            ),
        )
        assertEquals(1_500, d?.stages?.get(StageId.ASR))
        assertEquals(500L + 2_000L, d?.totalMs)
        assertNull(AnalysisDuration.of(emptyList()))
    }
}
