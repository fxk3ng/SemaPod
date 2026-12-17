/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.content.Context
import android.os.PowerManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.RunGuard
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.sem.SemChunkStore
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class AnalysisTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).allowMainThreadQueries().build()

    @After
    fun close() = db.close()

    @Test
    fun aPausedRunKeepsItsChunksInTheDatabaseAndResumesToTheSameSem() = runTest {
        val ep = episode()
        val stage = CountingWordsStage()
        val job = AnalysisJob(setOf(stage), SemStore(db.semDao()), SemChunkStore(db.semDao()), nowMs = { 5L })

        var allowed = 4 // runner check + 3 chunk checkpoints, then "thermal"
        val hot = RunGuard { if (allowed-- > 0) null else "thermal" }
        assertEquals(AnalysisResult.RETRY, job.run(ep, hot) {})
        assertEquals(3, db.semDao().chunks(ep, StageId.ASR.key).size)
        assertTrue(SemStore(db.semDao()).load(ep).words.isEmpty())

        assertEquals(AnalysisResult.SUCCESS, job.run(ep, RunGuard { null }) {})
        assertEquals(CHUNKS, stage.chunkRuns) // every chunk computed exactly once across both runs
        assertEquals((0 until CHUNKS).map { "w$it" }, SemStore(db.semDao()).load(ep).words.map { it.text })
        assertTrue(db.semDao().chunks(ep, StageId.ASR.key).isEmpty())
    }

    /** S5-60: without its audio an analysis ends; retried, it "waited" for hours with nothing to wait for. */
    @Test
    fun noAudioEndsTheJobInsteadOfWaiting() = runTest {
        val ep = episode()
        val needsAudio = object : PipelineStage {
            override val id = StageId.DECODE
            override val version = 1

            override suspend fun inputHash(ctx: StageContext): String = throw PipelinePaused(DecodeStage.NO_AUDIO)

            override suspend fun run(ctx: StageContext, inputHash: String) = Unit
        }
        var done = false
        val job = AnalysisJob(setOf(needsAudio), SemStore(db.semDao()), SemChunkStore(db.semDao()), nowMs = { 5L }) {
            done = true
        }
        assertEquals(AnalysisResult.NO_AUDIO, job.run(ep, RunGuard { null }) {})
        assertEquals(false, done)
    }

    @Test
    fun noProviderAtAllIsARetryNotAFailure() = runTest {
        val ep = episode()
        val noLlm = object : PipelineStage {
            override val id = StageId.ASR
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "h"

            override suspend fun run(ctx: StageContext, inputHash: String) = throw NoProviderException(
                "llm",
                null,
                listOf(NoProviderException.Attempt("os", AiUnavailableException.Reason.QUOTA_EXHAUSTED)),
            )
        }
        var done = false
        val job = AnalysisJob(setOf(noLlm), SemStore(db.semDao()), SemChunkStore(db.semDao()), nowMs = { 5L }) {
            done =
                true
        }
        assertEquals(AnalysisResult.RETRY, job.run(ep, RunGuard { null }) {})
        assertEquals(false, done)
    }

    @Test
    fun troubleThatMayPassIsTriedAgainAFewTimesABugIsNot() {
        assertEquals(
            listOf(true, true, true, false),
            (0..3).map {
                AnalysisFailure.retry(IOException("disk full"), it)
            },
        )
        assertEquals(false, AnalysisFailure.retry(IllegalStateException("bug"), 0))
    }

    @Test
    fun guardPausesWhenHotOrStopped() = runTest {
        var thermal = PowerManager.THERMAL_STATUS_MODERATE
        var stopped = false
        val guard = AnalysisGuard({ thermal }) { stopped }
        assertNull(guard.pauseReason())
        thermal = PowerManager.THERMAL_STATUS_SEVERE
        assertEquals("thermal ${PowerManager.THERMAL_STATUS_SEVERE}", guard.pauseReason())
        thermal = PowerManager.THERMAL_STATUS_NONE
        stopped = true
        assertEquals("stopped", guard.pauseReason())
    }

    /** S5-63: off the charger, a run stops below 30 % or with Battery Saver on; on the charger it goes on. */
    @Test
    fun guardSparesTheBattery() = runTest {
        var power = Power(charging = false, percent = 80, saver = false)
        val guard = AnalysisGuard({ 0 }, power = { power }) { false }
        assertNull(guard.pauseReason())
        power = power.copy(percent = AnalysisGuard.MIN_PERCENT - 1)
        assertEquals(AnalysisGuard.BATTERY, guard.pauseReason())
        power = power.copy(charging = true)
        assertNull(guard.pauseReason())
        power = Power(charging = false, percent = 90, saver = true)
        assertEquals(AnalysisGuard.BATTERY, guard.pauseReason())
        assertNull(AnalysisGuard({ 0 }) { false }.pauseReason()) // the listener's own request isn't stopped
    }

    @Test
    fun aRunStoppedForTheBatteryWaitsForTheCharger() = runTest {
        val ep = episode()
        val low = AnalysisGuard({ 0 }, power = { Power(charging = false, percent = 12, saver = false) }) { false }
        val job = AnalysisJob(setOf(CountingWordsStage()), SemStore(db.semDao()), SemChunkStore(db.semDao()), { 5L })
        assertEquals(AnalysisResult.CHARGER, job.run(ep, low) {})
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val wm = WorkManager.getInstance(context)
        AnalysisScheduler { wm }.continueAfter(9, AnalysisMode.SOON, auto = true, onCharger = true)
        val next = wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(9)).get().single()
        assertTrue(next.constraints.requiresCharging())
    }

    /** S5-42: work that can't be interrupted only starts when it ends before Android's limit. */
    @Test
    fun uninterruptibleWorkOnlyStartsWhenItFitsIntoTheSlice() = runTest {
        var now = 0L
        val guard = AnalysisGuard({ 0 }, deadlineMs = AnalysisGuard.SLICE, nowMs = { now }) { false }
        val piece = 180_000L
        assertNull(guard.pauseReasonBefore(piece))
        now = AnalysisGuard.HARD_SLICE - piece
        assertNull(guard.pauseReasonBefore(piece))
        now++
        assertEquals(AnalysisGuard.TIME_SLICE, guard.pauseReasonBefore(piece))
        assertNull(guard.pauseReason())
        assertNull(AnalysisGuard({ 0 }) { false }.pauseReasonBefore(piece)) // in front there is no limit
    }

    /** S2-04d: a run past its slice checks out at the next checkpoint and asks for a continuation, keeping chunks. */
    @Test
    fun aRunPastItsTimeSliceContinuesWithItsChunksKept() = runTest {
        val ep = episode()
        val stage = CountingWordsStage()
        var now = 0L
        val guard = AnalysisGuard({ PowerManager.THERMAL_STATUS_NONE }, deadlineMs = 2, nowMs = { now++ }) { false }
        val job = AnalysisJob(setOf(stage), SemStore(db.semDao()), SemChunkStore(db.semDao()), nowMs = { 5L })
        assertEquals(AnalysisResult.CONTINUE, job.run(ep, guard) {})
        assertTrue(db.semDao().chunks(ep, StageId.ASR.key).isNotEmpty())
        assertEquals(AnalysisResult.SUCCESS, job.run(ep, RunGuard { null }) {})
        assertEquals(CHUNKS, stage.chunkRuns)
    }

    @Test
    fun aContinuationIsAppendedToTheEpisodesJob() = runTest {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val wm = WorkManager.getInstance(context)
        val scheduler = AnalysisScheduler { wm }
        scheduler.enqueue(8, AnalysisMode.SOON)
        scheduler.continueAfter(8, AnalysisMode.SOON)
        val infos = wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(8)).get()
        assertEquals(2, infos.size)
        assertEquals(1, infos.count { it.state == androidx.work.WorkInfo.State.BLOCKED })
        assertEquals(AnalysisState.Waiting, scheduler.state(8).first())
    }

    /** S5-12: a run that paused waits out its backoff only until the next trigger (a download, playback). */
    @Test
    fun aTriggerRestartsARunThatWaitsForItsRetry() = runTest {
        val retrying = object : androidx.work.WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: androidx.work.WorkerParameters,
            ) = object : androidx.work.Worker(appContext, workerParameters) {
                override fun doWork() = Result.retry()
            }
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(retrying).build(),
        )
        val wm = WorkManager.getInstance(context)
        val scheduler = AnalysisScheduler { wm }
        val driver = checkNotNull(WorkManagerTestInitHelper.getTestDriver(context))
        scheduler.enqueue(9, AnalysisMode.SOON)
        val first = wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(9)).get().single()
        driver.setAllConstraintsMet(first.id)
        val paused = checkNotNull(wm.getWorkInfoById(first.id).get())
        assertEquals(androidx.work.WorkInfo.State.ENQUEUED, paused.state)
        assertEquals(1, paused.runAttemptCount)

        scheduler.enqueue(9, AnalysisMode.SOON)
        val live = wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(9)).get().filter { !it.state.isFinished }
        assertEquals(1, live.size)
        assertTrue(live.single().id != first.id)
        assertTrue(AnalysisScheduler.AUTO_TAG in live.single().tags)
    }

    @Test
    fun schedulerUsesModeConstraintsAndOneJobPerEpisode() = runTest {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val wm = WorkManager.getInstance(context)
        val scheduler = AnalysisScheduler { wm }
        assertEquals(AnalysisState.Idle, scheduler.state(7).first())

        scheduler.enqueue(7, AnalysisMode.BACKGROUND)
        scheduler.enqueue(7, AnalysisMode.BACKGROUND) // KEEP: still one job
        var infos = wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(7)).get()
        assertEquals(1, infos.size)
        with(infos.single().constraints) {
            assertTrue(requiresCharging())
            assertEquals(NetworkType.UNMETERED, requiredNetworkType)
        }
        assertEquals(AnalysisState.Waiting, scheduler.state(7).first())

        scheduler.enqueue(7, AnalysisMode.ON_DEMAND) // replaces the waiting background job
        infos = wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(7)).get()
        val live = infos.filter { !it.state.isFinished }
        assertEquals(1, live.size)
        assertTrue(!live.single().constraints.requiresCharging())

        scheduler.cancel(7)
        assertEquals(AnalysisState.Idle, scheduler.state(7).first())
    }

    /** S2-13: an automatic run of a podcast switched off ends without analysing; the user's own request runs. */
    @Test
    fun anAutomaticRunSwitchedOffEndsAndTheUsersRequestStillRuns() = runTest {
        val ep = episode()
        val stage = CountingWordsStage()
        val job = AnalysisJob(setOf(stage), SemStore(db.semDao()), SemChunkStore(db.semDao()), nowMs = { 5L })
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val scheduler = AnalysisScheduler { WorkManager.getInstance(context) }
        fun worker(auto: Boolean) = worker(
            job,
            scheduler,
            workDataOf(AnalysisWorker.KEY_EPISODE_ID to ep, AnalysisWorker.KEY_AUTO to auto),
        )

        assertEquals(ListenableWorker.Result.success(), worker(auto = true).doWork())
        assertEquals(0, stage.chunkRuns)
        assertEquals(ListenableWorker.Result.success(), worker(auto = false).doWork())
        assertEquals(CHUNKS, stage.chunkRuns)
    }

    private fun worker(
        job: AnalysisJob,
        scheduler: AnalysisScheduler,
        input: Data,
        attempt: Int = 0,
        unusable: MutableList<Long> = mutableListOf(),
    ): AnalysisWorker {
        val audio = object : EpisodeAudio {
            override suspend fun file(episodeId: Long): File? = null

            override suspend fun unusable(episodeId: Long) {
                unusable += episodeId
            }
        }
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ) = AnalysisWorker(appContext, workerParameters, job, scheduler, db, { false }, audio)
        }
        return TestListenableWorkerBuilder<AnalysisWorker>(context)
            .setInputData(input)
            .setRunAttemptCount(attempt)
            .setWorkerFactory(factory)
            .build()
    }

    /** S5-58: three episodes at once used up Android's decoders, and their analyses never came back. */
    @Test
    fun aFailureThatMayPassIsTriedAgainBeforeTheFileIsGivenUp() = runTest {
        val ep = episode()
        val broken = object : PipelineStage {
            override val id = StageId.DECODE
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "h"

            override suspend fun run(ctx: StageContext, inputHash: String) = throw IOException("no decoder")
        }
        val job = AnalysisJob(setOf(broken), SemStore(db.semDao()), SemChunkStore(db.semDao()), nowMs = { 5L })
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val scheduler = AnalysisScheduler { WorkManager.getInstance(context) }
        val input = workDataOf(AnalysisWorker.KEY_EPISODE_ID to ep)
        val unusable = mutableListOf<Long>()
        assertEquals(ListenableWorker.Result.retry(), worker(job, scheduler, input, 0, unusable).doWork())
        assertEquals(emptyList<Long>(), unusable)
        assertTrue(runCatching { worker(job, scheduler, input, 3, unusable).doWork() }.exceptionOrNull() is IOException)
        assertEquals(listOf(ep), unusable)
    }

    @Test
    fun automaticRequestsAndTheirSlicesAreMarkedAutomatic() = runTest {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val wm = WorkManager.getInstance(context)
        val scheduler = AnalysisScheduler { wm }
        scheduler.enqueue(9, AnalysisMode.SOON)
        scheduler.continueAfter(9, AnalysisMode.SOON)
        assertTrue(
            wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(9)).get()
                .all { AnalysisScheduler.AUTO_TAG in it.tags },
        )
        scheduler.enqueue(10, AnalysisMode.ON_DEMAND)
        assertTrue(
            wm.getWorkInfosForUniqueWork(AnalysisScheduler.uniqueName(10)).get()
                .none { AnalysisScheduler.AUTO_TAG in it.tags },
        )
    }

    /** Writes one word per chunk; counts how often a chunk is actually computed. */
    private class CountingWordsStage : PipelineStage {
        override val id = StageId.ASR
        override val version = 1
        var chunkRuns = 0

        override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(extra = "v")

        override suspend fun run(ctx: StageContext, inputHash: String) {
            val done = ctx.doneChunks().toMutableMap()
            for (i in 0 until CHUNKS) {
                if (i in done) continue
                ctx.checkpoint()
                chunkRuns++
                done[i] = "w$i"
                ctx.saveChunk(i, "w$i")
            }
            val words = (0 until CHUNKS).map { SemWord(done.getValue(it), it * 1_000L, it * 1_000L + 500, 1f) }
            ctx.sem.saveWords(ctx.episodeId, words, ctx.stageRecord("test-asr", version, inputHash))
        }
    }

    private suspend fun episode(): Long {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/a.xml", title = "A", subscribedAtMs = 1),
        )
        val e = EpisodeEntity(
            podcastId = 0, stableId = "a", guid = "a", title = "a", summary = null, contentHtml = null, link = null,
            pubDateMs = 0, enclosureUrl = "https://cdn.example.org/a.mp3", enclosureType = "audio/mpeg",
            enclosureBytes = null, durationS = null, season = null, episodeNumber = null, episodeType = null,
            explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
        )
        db.episodeDao().sync(pid, listOf(IncomingEpisode(e, emptyList())), nowMs = 1)
        return db.episodeDao().forPodcast(pid).single().id
    }

    private companion object {
        const val CHUNKS = 6
    }
}
