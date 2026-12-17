/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

/** One run of one stage (S5-41): when it ran, how it ended, and what its time went into ([parts], see [timed]). */
data class StageTime(
    val stage: StageId,
    val startedMs: Long,
    val endedMs: Long,
    val result: Result,
    val parts: Map<String, Long> = emptyMap(),
) {
    enum class Result { DONE, PAUSED, FAILED }

    val durationMs: Long get() = endedMs - startedMs
}

/** Keeps the stages' times, on the phone only. Skipped stages don't report. */
fun interface StageTimes {
    suspend fun add(episodeId: Long, time: StageTime)

    companion object {
        val NONE = StageTimes { _, _ -> }
    }
}

/** Decoding the audio file. */
const val PART_DECODE = "decode"

/** The speech recognizer, fed and awaited. */
const val PART_LISTEN = "listen"

/** The language model's answers; cached ones take no time. */
const val PART_MODEL = "model"

/** Sums up the running stage's parts; the runner puts it into the stage's coroutine context. */
internal class PartClock : AbstractCoroutineContextElement(PartClock) {
    private val lock = Mutex()
    private val ms = mutableMapOf<String, Long>()

    suspend fun add(part: String, millis: Long) = lock.withLock { ms[part] = (ms[part] ?: 0) + millis }

    suspend fun parts(): Map<String, Long> = lock.withLock { ms.toMap() }

    companion object Key : CoroutineContext.Key<PartClock>
}

/** Counts [block]'s time as [part] of the stage it runs in; outside a pipeline it only runs it. */
suspend fun <T> timed(part: String, block: suspend () -> T): T {
    val clock = currentCoroutineContext()[PartClock] ?: return block()
    val start = TimeSource.Monotonic.markNow()
    return try {
        block()
    } finally {
        clock.add(part, start.elapsedNow().inWholeMilliseconds)
    }
}

/**
 * How long an episode's analysis took, from its stages' runs in time order: per stage its last finished run and the
 * interrupted ones that led to it. [totalMs] counts stages that ran side by side once.
 */
class AnalysisDuration private constructor(val totalMs: Long, val stages: Map<StageId, Long>) {
    companion object {
        fun of(times: List<StageTime>): AnalysisDuration? {
            val runs = times.groupBy { it.stage }.mapValues { (_, all) ->
                val last = all.indexOfLast { it.result == StageTime.Result.DONE }
                if (last < 0) return@mapValues all
                val before = all.subList(0, last).indexOfLast { it.result == StageTime.Result.DONE }
                all.subList(before + 1, last + 1)
            }
            if (runs.isEmpty()) return null
            return AnalysisDuration(
                union(runs.values.flatten()),
                runs.mapValues { (_, r) ->
                    r.sumOf { it.durationMs }
                },
            )
        }

        private fun union(times: List<StageTime>): Long {
            var total = 0L
            var until = Long.MIN_VALUE
            times.sortedBy { it.startedMs }.forEach { t ->
                if (t.endedMs > until) {
                    total += t.endedMs - maxOf(t.startedMs, until)
                    until = t.endedMs
                }
            }
            return total
        }
    }
}
