/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withContext

/** What a running stage can use: the SEM so far, checkpoints, the guard, progress, provenance helpers. */
class StageContext internal constructor(
    val episodeId: Long,
    val stage: StageId,
    val sem: SemRepository,
    private val chunks: ChunkStore,
    private val guard: RunGuard,
    private val records: Map<String, StageRecord>,
    internal val nowMs: () -> Long,
    private val onProgress: (Float) -> Unit,
    private val onReady: () -> Unit = {},
    /** The stages that run side by side with this one. */
    internal val others: StageTurns = StageTurns.NONE,
) {
    fun record(id: StageId): StageRecord? = records[id.key]

    /** Hash over the records of [upstream] stages plus [extra]; a re-run upstream changes it. */
    fun upstreamHash(vararg upstream: StageId, extra: String = ""): String = Hashing.fnv1a64Hex(
        buildString {
            upstream.forEach { id ->
                // Otherwise the record read here could be an old one, or written while this stage runs.
                check(id in StageOrder.upstream(stage)) { "$stage reads $id but doesn't wait for it" }
                val r = records[id.key]
                append(id.key).append('=')
                if (r != null) append(r.modelId).append('/').append(r.stageVersion).append('/').append(r.inputHash)
                append(';')
            }
            append(extra)
        },
    )

    /** The provenance record to save with this stage's output. */
    fun stageRecord(modelId: String, version: Int, inputHash: String) =
        StageRecord(stage.key, modelId, version, inputHash, nowMs())

    /** A record for another stage's output written from this one (S3-01h: ASR's early ad pass writes ADS's). */
    fun recordFor(other: StageId, modelId: String, version: Int, inputHash: String) =
        StageRecord(other.key, modelId, version, inputHash, nowMs())

    /** Call between units of work: throws [PipelinePaused] when the guard asks to stop. */
    suspend fun checkpoint() {
        guard.pauseReason()?.let { throw PipelinePaused(it) }
    }

    /** The same before a unit of about [workMs] that can't be interrupted: it pauses when that no longer fits. */
    suspend fun checkpoint(workMs: Long) {
        guard.pauseReasonBefore(workMs)?.let { throw PipelinePaused(it) }
    }

    /** Finished chunks of this stage, or of [of] (S3-01j: HEAD recognises ASR's first windows ahead of it). */
    suspend fun doneChunks(of: StageId = stage): Map<Int, String> = chunks.chunks(episodeId, of)

    suspend fun saveChunk(idx: Int, payload: String, of: StageId = stage) = chunks.put(episodeId, of, idx, payload)

    fun progress(fraction: Float) = onProgress(fraction.coerceIn(0f, 1f))

    /** Lets the stages start that wait for this one to be [StageOrder.ready], before it is finished. */
    fun ready() = onReady()
}

/** The other stages' turns, for one that uses their output as soon as it is there (S5-44). */
internal interface StageTurns {
    /** Whether [id] has had its turn, also when it failed or paused. */
    fun isSettled(id: StageId): Boolean

    /** Waits for [id]'s turn to end; what it stored is read from [StageContext.sem]. */
    suspend fun await(id: StageId)

    companion object {
        val NONE = object : StageTurns {
            override fun isSettled(id: StageId) = true

            override suspend fun await(id: StageId) = Unit
        }
    }
}

/**
 * Runs the stages of one episode, resumably (PLAN S2-02, ADR-012). A stage whose stored record matches its version
 * and input hash is skipped, so calling [run] again after a kill, a pause or a failure continues where it stopped,
 * and re-running after a stage upgrade redoes only that stage and what depends on it.
 *
 * Every stage starts as soon as the stages it waits for ([StageOrder]) are done, so independent ones run side by side
 * (S5-42, ADR-027): the diarizer works while the recognizer waits for its feed. A stage that pauses (the language
 * model serves only apps in front) or has no provider holds up only what depends on it; the others finish first.
 * Any other exception is a bug and stops the run.
 */
class PipelineRunner(
    stages: List<PipelineStage>,
    private val sem: SemRepository,
    private val chunks: ChunkStore,
    private val guard: RunGuard = RunGuard { null },
    private val times: StageTimes = StageTimes.NONE,
    /** S5-55: every stage that listens to the audio is done, also when others still wait for a model. */
    private val onHeard: suspend (episodeId: Long) -> Unit = {},
    private val nowMs: () -> Long,
) {
    private val stages = stages.sortedBy { it.id.number }

    init {
        require(this.stages.map { it.id }.distinct().size == this.stages.size) { "duplicate stage ids" }
    }

    val stageIds: List<StageId> get() = stages.map { it.id }

    suspend fun run(episodeId: Long, onProgress: (PipelineProgress) -> Unit = {}): PipelineOutcome {
        val gates = stageIds.associateWith { Gate() }
        val board = ProgressBoard(episodeId, stageIds, onProgress)
        val ends = coroutineScope {
            stages.map { stage -> async { stage.id to inTurn(episodeId, stage, gates, board) } }.awaitAll()
        }
        val listening = ends.filter { it.first in StageOrder.LISTENING }
        if (listening.isNotEmpty() && listening.all { it.second.ok }) onHeard(episodeId)
        ends.firstNotNullOfOrNull { (_, end) -> (end as? End.NoProvider)?.cause }?.let { throw it }
        val paused = ends.mapNotNull { (id, end) ->
            (end as? End.Paused)?.let { PipelineOutcome.Paused(id, it.reason) }
        }
        // Out of time means "go on at once", which helps the other stages too; waiting for a model doesn't.
        return (paused.firstOrNull { it.reason == RunGuard.TIME_SLICE } ?: paused.firstOrNull())
            ?: PipelineOutcome.Done(ends.ids(End.Ran), ends.ids(End.Skipped))
    }

    private fun List<Pair<StageId, End>>.ids(end: End) = filter { it.second == end }.map { it.first }

    /** How a stage's turn ended. */
    private sealed interface End {
        /** Its output is there. */
        val ok: Boolean get() = this == Ran || this == Skipped

        data object Ran : End

        data object Skipped : End

        /** A stage it depends on has no output this time. */
        data object Blocked : End

        class Paused(val reason: String) : End

        class NoProvider(val cause: Exception) : End
    }

    /** What others wait for: true once the stage is ready or done, false when there will be nothing this time. */
    private class Gate {
        val ready = CompletableDeferred<Boolean>()
        val done = CompletableDeferred<Boolean>()

        fun close(ok: Boolean) {
            ready.complete(ok)
            done.complete(ok)
        }
    }

    private suspend fun inTurn(
        episodeId: Long,
        stage: PipelineStage,
        gates: Map<StageId, Gate>,
        board: ProgressBoard,
    ): End {
        val gate = gates.getValue(stage.id)
        val open = StageOrder.ready(stage.id).all { gates[it]?.ready?.await() ?: true } &&
            StageOrder.upstream(stage.id).all { gates[it]?.done?.await() ?: true }
        val end = if (open) attempt(episodeId, stage, gates, board) else End.Blocked
        if (end.ok) {
            // Partial chunks are only needed while a stage is unfinished.
            chunks.clear(episodeId, stage.id)
            board.finished(stage.id)
        } else {
            board.left(stage.id)
        }
        gate.close(end.ok)
        return end
    }

    /** Runs or skips one stage, unless the guard or the stage itself says later (also while hashing its input). */
    private suspend fun attempt(
        episodeId: Long,
        stage: PipelineStage,
        gates: Map<StageId, Gate>,
        board: ProgressBoard,
    ): End = try {
        guard.pauseReason()?.let { throw PipelinePaused(it) }
        val ctx = StageContext(
            episodeId,
            stage.id,
            sem,
            chunks,
            guard,
            sem.stages(episodeId),
            nowMs,
            onProgress = { board.at(stage.id, it) },
            onReady = { gates.getValue(stage.id).ready.complete(true) },
            others = turns(stage.id, gates),
        )
        val hash = stage.inputHash(ctx)
        val stored = ctx.record(stage.id)
        val current = stored != null && stored.stageVersion == stage.version && stored.inputHash == hash
        if (current || (stored != null && stage.keeps(ctx, stored))) {
            End.Skipped
        } else {
            board.at(stage.id, 0f)
            timedRun(stage, ctx, hash)
            val written = sem.stages(episodeId)[stage.id.key]
            check(written != null && written.inputHash == hash && written.stageVersion == stage.version) {
                "stage ${stage.id} finished without storing its record"
            }
            End.Ran
        }
    } catch (p: PipelinePaused) {
        End.Paused(p.reason)
    } catch (e: AiUnavailableException) {
        End.NoProvider(e)
    } catch (e: NoProviderException) {
        End.NoProvider(e)
    }

    private fun turns(self: StageId, gates: Map<StageId, Gate>) = object : StageTurns {
        override fun isSettled(id: StageId) = gates[id]?.done?.isCompleted ?: true

        override suspend fun await(id: StageId) {
            check(id.number < self.number) { "$self would wait for $id, which may wait for it" }
            gates[id]?.done?.await()
        }
    }

    /** Runs the stage and reports how long it took, also when it is interrupted (S5-41). */
    private suspend fun timedRun(stage: PipelineStage, ctx: StageContext, hash: String) {
        val clock = PartClock()
        val started = nowMs()
        var result = StageTime.Result.FAILED
        try {
            withContext(clock) { stage.run(ctx, hash) }
            result = StageTime.Result.DONE
        } catch (p: PipelinePaused) {
            result = StageTime.Result.PAUSED
            throw p
        } catch (c: CancellationException) {
            result = StageTime.Result.PAUSED // stopped from outside (Android, or the user): no error, it goes on later
            throw c
        } finally {
            withContext(NonCancellable) {
                times.add(ctx.episodeId, StageTime(stage.id, started, nowMs(), result, clock.parts()))
            }
        }
    }
}

/**
 * One bar for stages that run side by side; it names the first running one in [order]. Stages report from their own
 * threads. Each stage has the share of the bar [StageWeights] gives it (S5-62): with equal shares, recognition, most
 * of an analysis's time, was one sixteenth of the bar, which stood still in the forties for minutes.
 */
internal class ProgressBoard(
    private val episodeId: Long,
    private val order: List<StageId>,
    private val onProgress: (PipelineProgress) -> Unit,
) {
    private data class Stand(val running: Map<StageId, Float> = emptyMap(), val finished: Float = 0f)

    private val stand = MutableStateFlow(Stand())
    private val total = order.sumOf { StageWeights.of(it).toDouble() }.toFloat()

    /** Never backwards: a stage may start on one part of its work before it knows the whole. */
    fun at(id: StageId, fraction: Float) =
        report(id) { it.copy(running = it.running + (id to maxOf(fraction, it.running[id] ?: 0f))) }

    fun finished(id: StageId) = report(id, 1f) { Stand(it.running - id, it.finished + StageWeights.of(id)) }

    /** The stage paused or never started: it says nothing more. */
    fun left(id: StageId) = stand.update { it.copy(running = it.running - id) }

    private fun report(id: StageId, fraction: Float = 0f, change: (Stand) -> Stand) {
        val now = stand.updateAndGet(change)
        val named = order.firstOrNull { it in now.running } ?: id
        val running = now.running.entries.sumOf { (stage, f) -> (StageWeights.of(stage) * f).toDouble() }.toFloat()
        val overall = if (total > 0f) (now.finished + running) / total else 1f
        onProgress(PipelineProgress(episodeId, named, now.running[named] ?: fraction, overall.coerceIn(0f, 1f)))
    }
}

/**
 * S5-62: each stage's share of the progress bar, about its share of an analysis's time. Measured: recognition is
 * about 70 % of an ASR episode on the Pixel 10 Pro (docs/analysis-speed.md) and 92 % on a phone without Gemini Nano
 * (ASUS Zenfone 10, 42 min German: 753 of 818 s); the sound pass and the speaker step run beside it and take a few
 * minutes; the rest takes seconds. A stage that is skipped fills its share at once.
 */
object StageWeights {
    fun of(id: StageId): Float = when (id) {
        StageId.ASR -> ASR
        StageId.ACOUSTIC, StageId.DIARIZE -> SIDE
        StageId.SYNC -> SYNC
        else -> 1f
    }

    private const val ASR = 30f
    private const val SIDE = 4f
    private const val SYNC = 3f
}

/** Stable, platform-independent content hashing for input hashes (change detection, not security). */
object Hashing {
    private const val FNV64_OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    private const val FNV64_PRIME = 0x100000001b3L

    fun fnv1a64Hex(text: String): String = fnv1a64(text).toULong().toString(HEX).padStart(HEX_DIGITS, '0')

    fun fnv1a64(text: String): Long {
        var h = FNV64_OFFSET
        text.encodeToByteArray().forEach { b ->
            h = h xor (b.toLong() and BYTE_MASK)
            h *= FNV64_PRIME
        }
        return h
    }

    private const val BYTE_MASK = 0xFFL
    private const val HEX = 16
    private const val HEX_DIGITS = 16
}
