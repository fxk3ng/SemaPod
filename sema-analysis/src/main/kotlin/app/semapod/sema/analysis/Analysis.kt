/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.pipeline.ChunkStore
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineProgress
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.RunGuard
import app.semapod.sema.core.pipeline.SemRepository
import app.semapod.sema.core.pipeline.StageTimes
import app.semapod.sema.core.pipeline.stages.DecodeStage

/**
 * How a run ended, for the worker: SUCCESS = all stages done; RETRY = paused, WorkManager resumes it later (with
 * backoff); CONTINUE = the run used up its time slice ([AnalysisGuard.SLICE]) and goes on in a fresh job at once;
 * NO_AUDIO = a stage needs audio the phone doesn't have: the job ends, and a download or a cached stream starts the
 * next one (S5-60: retried, it "waited" with nothing to wait for, and "continue" paused it again).
 * CHARGER = the battery is low or saving (S5-63): the job ends, and the next one starts on the charger.
 */
enum class AnalysisResult { SUCCESS, RETRY, CONTINUE, NO_AUDIO, CHARGER }

/** Thermal headroom as the platform reports it (PowerManager.THERMAL_STATUS_*). */
fun interface ThermalStatus {
    fun current(): Int
}

/** S5-63: the battery as the platform reports it: on the charger, its charge in percent, Battery Saver on. */
data class Power(val charging: Boolean, val percent: Int, val saver: Boolean)

fun interface PowerStatus {
    fun current(): Power
}

/**
 * Pauses analysis when the phone runs hot (PLAN S2-02 "thermal" constraint; WorkManager has none) or when the
 * worker was told to stop. At THERMAL_STATUS_SEVERE the OS itself starts throttling; continuing would make
 * playback stutter and the phone uncomfortable to hold.
 *
 * S5-63: with [power], also off the charger below [MIN_PERCENT] or with Battery Saver on (Felix: "detect the battery
 * state to prevent battery from draining through analysis"). Checked before each stage and at every checkpoint (a
 * recognition window, about 30 s of audio), so a run that started on the charger stops soon after it is unplugged.
 */
class AnalysisGuard(
    private val thermal: ThermalStatus,
    private val deadlineMs: Long = Long.MAX_VALUE,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Null: the battery isn't asked (the listener's own request runs as asked). */
    private val power: PowerStatus? = null,
    private val stopped: () -> Boolean,
) : RunGuard {
    override suspend fun pauseReason(): String? = when {
        stopped() -> "stopped"
        thermal.current() >= PowerManager.THERMAL_STATUS_SEVERE -> "thermal ${thermal.current()}"
        power?.current()?.let(::drains) == true -> BATTERY
        nowMs() >= deadlineMs -> TIME_SLICE
        else -> null
    }

    override suspend fun pauseReasonBefore(workMs: Long): String? =
        pauseReason() ?: TIME_SLICE.takeIf { workMs - (HARD_SLICE - SLICE) > deadlineMs - nowMs() }

    companion object {
        /** The pause reason while the battery is low or saving. */
        const val BATTERY = "battery low or saving"

        /** Off the charger, analysis stops below this charge. */
        const val MIN_PERCENT = 30

        fun drains(p: Power): Boolean = !p.charging && (p.saver || p.percent < MIN_PERCENT)

        /**
         * Android stops a job after 10 minutes and counts it against the app (standby restrictions). A run checks
         * out after [SLICE] at its next checkpoint and hands over to a fresh job; the worker cancels it outright
         * at [HARD_SLICE] (a decode in progress keeps its part, S2-04d).
         */
        const val SLICE = 8L * 60 * 1_000
        const val HARD_SLICE = 9L * 60 * 1_000 + 30 * 1_000
        const val TIME_SLICE = RunGuard.TIME_SLICE

        fun platform(context: Context): ThermalStatus {
            val pm = context.getSystemService(PowerManager::class.java)
            return ThermalStatus { pm.currentThermalStatus }
        }

        fun power(context: Context): PowerStatus {
            val pm = context.getSystemService(PowerManager::class.java)
            val bm = context.getSystemService(BatteryManager::class.java)
            return PowerStatus {
                Power(bm.isCharging, bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY), pm.isPowerSaveMode)
            }
        }
    }
}

/** One analysis run of one episode: the worker's logic, kept free of WorkManager so it is plainly testable. */
class AnalysisJob(
    private val stages: Set<PipelineStage>,
    private val sem: SemRepository,
    private val chunks: ChunkStore,
    private val nowMs: () -> Long,
    private val times: StageTimes = StageTimes.NONE,
    /** S5-55: the audio is no longer needed, though the language model may still have to answer. */
    private val onHeard: suspend (Long) -> Unit = {},
    /** After a complete run, e.g. to delete decoded PCM. */
    private val onDone: suspend (Long) -> Unit = {},
) {
    /**
     * No provider available right now (model not installed yet, quota, thermal; ADR-004) is a reason to try
     * again later, not a failed analysis. Other exceptions are bugs and fail the work.
     */
    suspend fun run(episodeId: Long, guard: RunGuard, onProgress: (PipelineProgress) -> Unit): AnalysisResult {
        val runner = PipelineRunner(stages.toList(), sem, chunks, guard, times, onHeard, nowMs)
        val outcome = try {
            runner.run(episodeId, onProgress)
        } catch (e: AiUnavailableException) {
            Log.i(TAG, "analysis of $episodeId waits for a provider: ${e.reason}")
            null
        } catch (e: NoProviderException) {
            // The whole chain declined (every LLM over its quota, models not downloaded yet, too hot): later.
            Log.i(TAG, "analysis of $episodeId waits for a provider: ${e.message}")
            null
        }
        return when (outcome) {
            null -> AnalysisResult.RETRY

            is PipelineOutcome.Done -> {
                onDone(episodeId)
                AnalysisResult.SUCCESS
            }

            is PipelineOutcome.Paused -> {
                // S5-12: why an episode waits, in the log (`adb logcat -s Analysis`).
                Log.i(TAG, "analysis of $episodeId paused at ${outcome.at}: ${outcome.reason}")
                when (outcome.reason) {
                    AnalysisGuard.TIME_SLICE -> AnalysisResult.CONTINUE
                    DecodeStage.NO_AUDIO -> AnalysisResult.NO_AUDIO
                    AnalysisGuard.BATTERY -> AnalysisResult.CHARGER
                    else -> AnalysisResult.RETRY
                }
            }
        }
    }

    private companion object {
        const val TAG = "Analysis"
    }
}
