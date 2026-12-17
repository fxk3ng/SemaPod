/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.AsrEngine
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrSegment
import app.semapod.ai.api.Diarizer
import app.semapod.ai.api.Embedder
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.fake.FakeAsrEngine
import app.semapod.ai.fake.FakeDiarizer
import app.semapod.ai.fake.FakeEmbedder
import app.semapod.ai.fake.FakeProviders
import app.semapod.ai.fake.SilentPcmSource
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PipelineRunnerTest {
    private val fixture = FakeProviders.sampleEpisode
    private val audio = SilentPcmSource(fixture.durationMs)
    private val clock = { 1_000L }

    @Test
    fun aKilledRunResumesToTheIdenticalSemWithoutRedoingFinishedChunks() = runTest {
        val reference = InMemorySem()
        PipelineRunner(stages(CountingAsr(FakeAsrEngine(fixture))), reference, InMemoryChunks(), nowMs = clock).run(EP)
        val expected = reference.load(EP)
        assertTrue(expected.words.isNotEmpty() && expected.utterances.isNotEmpty() && expected.embeddings.isNotEmpty())

        // Same run, killed after the second ASR chunk is persisted (like the process dying).
        val sem = InMemorySem()
        val chunks = KillingChunks(killAfterPuts = 2)
        val firstAsr = CountingAsr(FakeAsrEngine(fixture))
        assertFailsWith<CancellationException> {
            PipelineRunner(stages(firstAsr), sem, chunks, nowMs = clock).run(EP)
        }
        assertEquals(2, chunks.chunks(EP, StageId.ASR).size)
        assertTrue(sem.stages(EP).isEmpty())

        // A fresh runner (new process) over the same storage.
        chunks.killAfterPuts = Int.MAX_VALUE
        val secondAsr = CountingAsr(FakeAsrEngine(fixture))
        val outcome = PipelineRunner(stages(secondAsr), sem, chunks, nowMs = clock).run(EP)

        assertEquals(PipelineOutcome.Done(listOf(StageId.ASR, StageId.MERGE, StageId.EMBED), emptyList()), outcome)
        assertEquals(expected, sem.load(EP))
        assertEquals(CHUNKS - 2, secondAsr.calls) // only the unfinished chunks were transcribed again
        assertTrue(chunks.data.isEmpty()) // checkpoints are dropped once a stage is complete
    }

    @Test
    fun finishedStagesAreSkippedAndAnUpgradeRerunsOnlyItAndWhatDependsOnIt() = runTest {
        val sem = InMemorySem()
        PipelineRunner(stages(CountingAsr(FakeAsrEngine(fixture))), sem, InMemoryChunks(), nowMs = clock).run(EP)

        val again = CountingAsr(FakeAsrEngine(fixture))
        val second = PipelineRunner(stages(again), sem, InMemoryChunks(), nowMs = clock).run(EP)
        assertEquals(PipelineOutcome.Done(emptyList(), listOf(StageId.ASR, StageId.MERGE, StageId.EMBED)), second)
        assertEquals(0, again.calls)

        val upgraded = stages(CountingAsr(FakeAsrEngine(fixture)), mergeVersion = 2)
        val third = PipelineRunner(upgraded, sem, InMemoryChunks(), nowMs = clock).run(EP)
        assertEquals(PipelineOutcome.Done(listOf(StageId.MERGE, StageId.EMBED), listOf(StageId.ASR)), third)
    }

    @Test
    fun theGuardPausesBetweenChunksAndProgressIsReported() = runTest {
        val sem = InMemorySem()
        val chunks = InMemoryChunks()
        var allowed = 3
        val guard = RunGuard { if (allowed-- > 0) null else "thermal SEVERE" }
        val progress = mutableListOf<PipelineProgress>()
        val paused = PipelineRunner(
            stages(CountingAsr(FakeAsrEngine(fixture))),
            sem,
            chunks,
            guard,
            nowMs = clock,
        ).run(EP) {
            progress +=
                it
        }

        assertIs<PipelineOutcome.Paused>(paused)
        assertEquals(StageId.ASR, paused.at)
        assertEquals("thermal SEVERE", paused.reason)
        assertTrue(chunks.chunks(EP, StageId.ASR).isNotEmpty())
        assertTrue(progress.all { it.stage == StageId.ASR && it.overall in 0f..1f })
        assertTrue(progress.zipWithNext().all { (a, b) -> b.stageFraction >= a.stageFraction })

        val done = PipelineRunner(stages(CountingAsr(FakeAsrEngine(fixture))), sem, chunks, nowMs = clock).run(EP) {
            progress +=
                it
        }
        assertIs<PipelineOutcome.Done>(done)
        assertEquals(1f, progress.last().overall)
    }

    private fun stages(asr: AsrEngine, mergeVersion: Int = 1) = listOf(
        ChunkedAsrStage(asr, audio),
        MergeStage(FakeDiarizer(fixture), audio, mergeVersion),
        EmbedStage(FakeEmbedder()),
    )

    private class CountingAsr(private val inner: AsrEngine) : AsrEngine by inner {
        var calls = 0

        override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> {
            calls++
            return inner.transcribe(audio, opts)
        }
    }

    private class KillingChunks(var killAfterPuts: Int) : ChunkStore {
        private val inner = InMemoryChunks()
        val data get() = inner.data

        override suspend fun chunks(episodeId: Long, stage: StageId) = inner.chunks(episodeId, stage)

        override suspend fun put(episodeId: Long, stage: StageId, idx: Int, payload: String) {
            inner.put(episodeId, stage, idx, payload)
            if (inner.puts >= killAfterPuts) throw CancellationException("process killed")
        }

        override suspend fun clear(episodeId: Long, stage: StageId) = inner.clear(episodeId, stage)
    }

    /** Test stand-ins for S2-04/S2-05 stages, just real enough to exercise checkpoints and dependencies. */
    private class ChunkedAsrStage(private val asr: AsrEngine, private val audio: PcmSource) : PipelineStage {
        override val id = StageId.ASR
        override val version = 1

        override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(extra = "audio:${audio.durationMs}")

        override suspend fun run(ctx: StageContext, inputHash: String) {
            val chunkMs = (audio.durationMs + CHUNKS - 1) / CHUNKS
            val done = ctx.doneChunks().toMutableMap()
            for (i in 0 until CHUNKS) {
                if (i in done) continue
                ctx.checkpoint()
                val start = i * chunkMs
                val words = asr.transcribe(audio, AsrOptions(LanguageTag.of("en"), resumeFromMs = start)).toList()
                    .flatMap { it.words }
                    .filter { it.startMs < start + chunkMs }
                val payload = words.joinToString("\n") { "${it.text}|${it.startMs}|${it.endMs}|${it.conf}" }
                ctx.saveChunk(i, payload)
                done[i] = payload
                ctx.progress((i + 1f) / CHUNKS)
            }
            val all = (0 until CHUNKS).flatMap { i ->
                done.getValue(i).lines().filter(String::isNotEmpty).map { line ->
                    val (t, s, e, c) = line.split('|')
                    SemWord(t, s.toLong(), e.toLong(), c.toFloat(), lang = "en")
                }
            }
            ctx.sem.saveWords(ctx.episodeId, all, ctx.stageRecord(asr.id, version, inputHash))
        }
    }

    private class MergeStage(private val diarizer: Diarizer, private val audio: PcmSource, override val version: Int) :
        PipelineStage {
        override val id = StageId.MERGE

        override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.ASR)

        override suspend fun run(ctx: StageContext, inputHash: String) {
            val words = ctx.sem.load(ctx.episodeId).words
            val turns = diarizer.diarize(audio, emptyList()).turns
            fun speakerAt(ms: Long) =
                turns.firstOrNull { ms >= it.range.startMs && ms < it.range.endMs }?.speaker?.value ?: "?"
            val utterances = mutableListOf<Utterance>()
            var first = 0
            words.indices.forEach { i ->
                val last = i == words.lastIndex || speakerAt(words[i + 1].startMs) != speakerAt(words[first].startMs)
                if (last) {
                    val span = words.subList(first, i + 1)
                    utterances +=
                        Utterance(
                            speakerAt(span[0].startMs),
                            span[0].startMs,
                            span.last().endMs,
                            span.joinToString(" ") {
                                it.text
                            },
                            first,
                            i,
                        )
                    first = i + 1
                }
            }
            ctx.sem.saveUtterances(ctx.episodeId, utterances, ctx.stageRecord(diarizer.id, version, inputHash))
        }
    }

    private class EmbedStage(private val embedder: Embedder) : PipelineStage {
        override val id = StageId.EMBED
        override val version = 1

        override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.MERGE)

        override suspend fun run(ctx: StageContext, inputHash: String) {
            val utterances = ctx.sem.load(ctx.episodeId).utterances
            val vectors = embedder.embed(utterances.map { it.text })
            val embeddings = utterances.mapIndexed { i, u ->
                ChunkEmbedding(EmbeddingKind.CHUNK, i, u.startMs, u.endMs, Vector.of(vectors[i]))
            }
            ctx.sem.saveEmbeddings(
                ctx.episodeId,
                EmbeddingKind.CHUNK,
                embeddings,
                ctx.stageRecord(embedder.id, version, inputHash),
            )
        }
    }

    private companion object {
        const val EP = 42L
        const val CHUNKS = 5
    }
}
