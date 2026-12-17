/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.content.Context
import android.media.MediaCodec
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.data.SemaPodDatabase
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Runs [AnalysisJob] for one episode (PLAN S2-02, ADR-012, ADR-018). A run may be stopped at any time
 * (constraints lost, the user cancels); the coroutine is cancelled, finished stages and chunks are already stored,
 * and the next run continues from there.
 *
 * Started while the app is in front (API 35+), the run becomes a foreground service of type mediaProcessing with
 * a progress notification: no 10-minute job limit, and the process keeps the big cores. Otherwise (refused from
 * the background, or older Android) it is a plain job: it checks out before Android's 10-minute limit and appends
 * the next slice ([AnalysisScheduler.continueAfter]).
 */
@HiltWorker
class AnalysisWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val job: AnalysisJob,
    private val scheduler: AnalysisScheduler,
    private val db: SemaPodDatabase,
    private val gate: AutoAnalysisGate,
    private val audio: EpisodeAudio,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val episodeId = inputData.getLong(KEY_EPISODE_ID, -1)
        return when {
            episodeId < 0 -> Result.failure()

            // S2-13: switched off (for the podcast or for all) after this automatic run was queued: it ends here.
            // A slice already done stays; the user's own request still runs.
            inputData.getBoolean(KEY_AUTO, false) && !gate.allows(episodeId) -> Result.success()

            else -> try {
                analyse(episodeId)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception, // sorted below; a bug still fails the work
            ) {
                failed(episodeId, e)
            }
        }
    }

    /** A decoder Android took away or a full disk may be over in minutes; a broken file or a bug isn't. */
    private suspend fun failed(episodeId: Long, e: Exception): Result {
        if (AnalysisFailure.retry(e, runAttemptCount)) {
            Log.w(TAG, "analysis of $episodeId failed, trying again later", e)
            return Result.retry()
        }
        audio.unusable(episodeId)
        throw e
    }

    private suspend fun analyse(episodeId: Long): Result {
        val title = db.playbackDao().playable(listOf(episodeId)).firstOrNull()?.title
        val foreground = AnalysisNotification.supported() && runCatching {
            setForeground(AnalysisNotification.foregroundInfo(applicationContext, id, episodeId, title, 0f))
        }.onFailure { Log.i(TAG, "analysis of $episodeId runs in slices: ${it.message}") }.isSuccess
        val started = System.currentTimeMillis()
        val guard = AnalysisGuard(
            thermal = AnalysisGuard.platform(applicationContext),
            deadlineMs = if (foreground) Long.MAX_VALUE else started + AnalysisGuard.SLICE,
            // S5-63: what runs by itself spares the battery; what the listener asked for runs as asked.
            power = AnalysisGuard.power(applicationContext).takeIf { inputData.getBoolean(KEY_AUTO, false) },
        ) { isStopped }
        var shown = 0
        val run = suspend {
            job.run(episodeId, guard) { p ->
                setProgressAsync(
                    workDataOf(
                        KEY_STAGE to p.stage.key,
                        KEY_STAGE_FRACTION to p.stageFraction,
                        KEY_OVERALL to p.overall,
                    ),
                )
                val percent = AnalysisNotification.percent(p.overall)
                if (foreground && percent != shown) {
                    shown = percent
                    setForegroundAsync(
                        AnalysisNotification.foregroundInfo(applicationContext, id, episodeId, title, p.overall),
                    )
                }
            }
        }
        // A decode has no checkpoint inside: past the hard slice it is cancelled and resumes in the next job.
        val result = if (foreground) run() else withTimeoutOrNull(AnalysisGuard.HARD_SLICE) { run() }
        return outcome(episodeId, result ?: AnalysisResult.CONTINUE)
    }

    private fun outcome(episodeId: Long, result: AnalysisResult): Result = when (result) {
        AnalysisResult.SUCCESS, AnalysisResult.NO_AUDIO -> Result.success()

        AnalysisResult.RETRY -> Result.retry()

        AnalysisResult.CONTINUE -> {
            scheduler.continueAfter(episodeId, mode(), inputData.getBoolean(KEY_AUTO, false))
            Result.success()
        }

        AnalysisResult.CHARGER -> {
            Log.i(TAG, "analysis of $episodeId waits for the charger")
            scheduler.continueAfter(episodeId, mode(), inputData.getBoolean(KEY_AUTO, false), onCharger = true)
            Result.success()
        }
    }

    private fun mode(): AnalysisMode =
        inputData.getString(KEY_MODE)?.let { runCatching { AnalysisMode.valueOf(it) }.getOrNull() } ?: AnalysisMode.SOON

    companion object {
        private const val TAG = "Analysis"
        const val KEY_EPISODE_ID = "episode_id"
        const val KEY_MODE = "mode"

        /** Started by itself (S2-13), not by the user: [AutoAnalysisGate] may stop it. */
        const val KEY_AUTO = "auto"
        const val KEY_STAGE = "stage"
        const val KEY_STAGE_FRACTION = "stage_fraction"
        const val KEY_OVERALL = "overall"
    }
}

/** Which failures are worth another run (S5-58). */
internal object AnalysisFailure {
    private const val RUNS = 4

    /** [attempt]: how many runs failed or paused before this one. */
    fun retry(e: Exception, attempt: Int): Boolean =
        attempt + 1 < RUNS && (e is IOException || e is MediaCodec.CodecException)
}

/** What the UI shows for one episode's analysis. */
sealed interface AnalysisState {
    data object Idle : AnalysisState

    data object Waiting : AnalysisState

    data class Running(val stage: StageId?, val overall: Float) : AnalysisState

    data object Done : AnalysisState

    data object Failed : AnalysisState
}

/** Two ways in (PLAN §1 "Background analysis", DEFAULT – confirm): the user asks now, or quietly when charging. */
enum class AnalysisMode {
    /** The user asked: runs now, replacing a waiting request. */
    ON_DEMAND,

    /** Wanted soon (a download finished, a downloaded episode started playing): battery and storage not low. */
    SOON,

    /** Whenever convenient: charging, on unmetered network. */
    BACKGROUND,
    ;

    /** Not asked for by the user (S2-13). */
    val auto: Boolean get() = this != ON_DEMAND
}

/**
 * Whether an automatic analysis may run for an episode (S2-13): Settings → "Analyse automatically" and the
 * podcast's own switch. Bound by the app; the user's request on the analysis page ignores it.
 */
fun interface AutoAnalysisGate {
    suspend fun allows(episodeId: Long): Boolean
}

/** Enqueue, cancel and observe per-episode analysis work. One unique job per episode; enqueueing twice keeps it. */
class AnalysisScheduler @Inject constructor(private val workManager: dagger.Lazy<WorkManager>) {
    fun enqueue(episodeId: Long, mode: AnalysisMode) {
        // Only the user's request replaces running work; automatic ones never restart or downgrade it. But a run
        // that paused and now waits out its backoff starts again at once (S5-12): a download that just finished or
        // an episode that starts playing is the moment the reason for the pause (no audio yet, app in the
        // background) is gone.
        val replace = mode == AnalysisMode.ON_DEMAND || backingOff(episodeId)
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager.get().enqueueUniqueWork(uniqueName(episodeId), policy, request(episodeId, mode, mode.auto))
    }

    /** Off the main thread: the episode's job ran, paused and waits for its retry. */
    private fun backingOff(episodeId: Long): Boolean =
        workManager.get().getWorkInfosForUniqueWork(uniqueName(episodeId)).get().any(::isBackingOff)

    /**
     * The next slice of a run that used up its time ([AnalysisGuard.SLICE]): appended to the episode's job, so it
     * starts as soon as the current one has finished, under the same constraints.
     */
    fun continueAfter(episodeId: Long, mode: AnalysisMode, auto: Boolean = mode.auto, onCharger: Boolean = false) {
        workManager.get().enqueueUniqueWork(
            uniqueName(episodeId),
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request(episodeId, mode, auto, onCharger),
        )
    }

    /** [onCharger] (S5-63): paused for the battery, the run goes on once the phone charges. */
    private fun request(
        episodeId: Long,
        mode: AnalysisMode,
        auto: Boolean,
        onCharger: Boolean = false,
    ): OneTimeWorkRequest {
        val constraints = if (onCharger) {
            Constraints.Builder().setRequiresCharging(true).setRequiresStorageNotLow(true).build()
        } else {
            constraints(mode)
        }
        return OneTimeWorkRequestBuilder<AnalysisWorker>()
            .setInputData(
                workDataOf(
                    AnalysisWorker.KEY_EPISODE_ID to episodeId,
                    AnalysisWorker.KEY_MODE to mode.name,
                    AnalysisWorker.KEY_AUTO to auto,
                ),
            )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_MINUTES, TimeUnit.MINUTES)
            .addTag(TAG)
            .addTag(EPISODE_TAG + episodeId)
            .apply { if (auto) addTag(AUTO_TAG) }
            .build()
    }

    private fun constraints(mode: AnalysisMode): Constraints = when (mode) {
        AnalysisMode.ON_DEMAND -> Constraints.Builder().setRequiresStorageNotLow(true).build()

        AnalysisMode.SOON -> Constraints.Builder().setRequiresBatteryNotLow(
            true,
        ).setRequiresStorageNotLow(true).build()

        AnalysisMode.BACKGROUND -> Constraints.Builder()
            .setRequiresCharging(true)
            .setRequiredNetworkType(NetworkType.UNMETERED) // model downloads may be needed
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()
    }

    fun cancel(episodeId: Long) {
        workManager.get().cancelUniqueWork(uniqueName(episodeId))
    }

    /** Off the main thread. A run stops at its next suspension point; a moment later nothing is written any more. */
    suspend fun cancelAndWait(episodeId: Long) {
        val working = workManager.get().getWorkInfosForUniqueWork(uniqueName(episodeId)).get()
            .any { it.state == WorkInfo.State.RUNNING }
        workManager.get().cancelUniqueWork(uniqueName(episodeId)).result.get()
        if (working) delay(STOPPING_MS)
    }

    /**
     * Starts analyses that wait for a retry now (call when the app comes to the front, off the main thread). The
     * OS LLM serves only apps in the foreground, so ADS pauses in the background; without this it would wait out
     * the backoff (15, 30, 45 … minutes) even while the user has the app open.
     */
    fun retryWaiting() {
        workManager.get().getWorkInfosByTag(TAG).get()
            .filter(::isBackingOff)
            .forEach { info ->
                val id = info.episodeId() ?: return@forEach
                // Now, but an automatic run stays automatic (S2-13): switched off, it still ends.
                val now = request(id, AnalysisMode.ON_DEMAND, auto = AUTO_TAG in info.tags)
                workManager.get().enqueueUniqueWork(uniqueName(id), ExistingWorkPolicy.REPLACE, now)
            }
    }

    fun state(episodeId: Long): Flow<AnalysisState> =
        workManager.get().getWorkInfosForUniqueWorkFlow(uniqueName(episodeId)).map { infos ->
            // A long run is a chain of slices: the running or waiting one speaks for it.
            infos.minByOrNull { STATE_ORDER.indexOf(it.state) }?.toState() ?: AnalysisState.Idle
        }

    /** Every episode's job, for the analysis page: running beats waiting beats finished (old jobs linger a while). */
    fun states(): Flow<Map<Long, AnalysisState>> = workManager.get().getWorkInfosByTagFlow(TAG).map { infos ->
        infos.mapNotNull { info -> info.episodeId()?.let { it to info } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, jobs) -> jobs.minBy { STATE_ORDER.indexOf(it.state) }.toState() }
    }

    companion object {
        const val TAG = "analysis"

        /** How long a cancelled run may still take to store what it has in hand. */
        private const val STOPPING_MS = 1_000L
        private val STATE_ORDER = listOf(
            WorkInfo.State.RUNNING,
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.BLOCKED,
            WorkInfo.State.FAILED,
            WorkInfo.State.SUCCEEDED,
            WorkInfo.State.CANCELLED,
        )

        private fun WorkInfo.episodeId(): Long? =
            tags.firstNotNullOfOrNull { it.removePrefix(EPISODE_TAG).takeIf { t -> t != it } }?.toLongOrNull()
        private const val EPISODE_TAG = "analysis-episode:"
        const val AUTO_TAG = "analysis-auto"

        /**
         * First retry after a pause; doubling from there (2, 4, 8 … minutes, WorkManager caps at 5 h). Was 15 min
         * linear: a pause that was over in seconds (S5-12) left the episode "waiting" for a quarter of an hour.
         */
        private const val RETRY_MINUTES = 2L

        private fun isBackingOff(info: WorkInfo) = info.state == WorkInfo.State.ENQUEUED && info.runAttemptCount > 0

        fun uniqueName(episodeId: Long) = "analysis-$episodeId"

        internal fun WorkInfo.toState(): AnalysisState = when (state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> AnalysisState.Waiting

            WorkInfo.State.RUNNING -> AnalysisState.Running(
                progress.stage(),
                progress.getFloat(AnalysisWorker.KEY_OVERALL, 0f),
            )

            WorkInfo.State.SUCCEEDED -> AnalysisState.Done

            WorkInfo.State.FAILED -> AnalysisState.Failed

            WorkInfo.State.CANCELLED -> AnalysisState.Idle
        }

        private fun Data.stage(): StageId? = getString(AnalysisWorker.KEY_STAGE)?.let { k ->
            StageId.entries.firstOrNull {
                it.key ==
                    k
            }
        }
    }
}
