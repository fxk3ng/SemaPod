/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.fake.FakeEmbedder
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.ScriptedLlm
import app.semapod.sema.core.llm.ok
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChapteringTest {
    private fun runner(
        sem: InMemorySem,
        llm: ScriptedLlm?,
        publisher: List<Chapter> = emptyList(),
        granularity: Granularity,
    ) = DefaultCapabilityRouter(
        AiProviders(embedders = listOf(FakeEmbedder(dim = 256)), llm = listOfNotNull(llm)),
    ).let { router ->
        PipelineRunner(
            listOf(
                EmbedStage(router),
                ChapterStage(
                    LlmRunner(router, InMemoryLlmCache()),
                    { publisher },
                    { granularity },
                    verify = { llm != null },
                ),
            ),
            sem,
            InMemoryChunks(),
        ) { 1L }
    }

    private suspend fun chapterStarts(f: ChapterFixtures.Fixture, llm: ScriptedLlm? = null): List<Long> {
        val sem = InMemorySem()
        sem.saveMerged(EP, emptyList(), f.utterances, emptyList(), StageRecord("merge", "merge", 1, f.name, 1))
        runner(sem, llm, granularity = f.granularity).run(EP)
        return sem.load(EP).chapters.map { it.startMs }
    }

    @Test
    fun goldenFixturesReachBoundaryF1OfAtLeast07Within15s() = runTest {
        ChapterFixtures.ALL.forEach { f ->
            val starts = chapterStarts(f)
            assertEquals(0L, starts.first())
            val score = BoundaryMetrics.score(starts.drop(1), f.truthMs, toleranceMs = 15_000)
            println(
                "CHAPTERS ${f.name}: P=%.2f R=%.2f F1=%.2f (%d found, %d true)".format(
                    score.precision,
                    score.recall,
                    score.f1,
                    starts.size - 1,
                    f.truthMs.size,
                ),
            )
            assertTrue(score.f1 >= 0.7, "${f.name}: $score")
            // Every boundary sits on an utterance start, never mid-sentence.
            assertTrue(starts.drop(1).all { s -> f.utterances.any { it.startMs == s } })
        }
    }

    @Test
    fun theLlmCheckDropsBoundariesItCallsTheSameTopic() = runTest {
        val f = ChapterFixtures.ALL.first()
        val yes = ScriptedLlm("llm") { _, _ -> ok("""{"newTopic": true, "confidence": 0.9}""") }
        assertEquals(chapterStarts(f), chapterStarts(f, yes))
        assertTrue(yes.requests.isNotEmpty() && yes.requests.all { "BEFORE:" in it.prompt && "AFTER:" in it.prompt })

        val no = ScriptedLlm("llm") { _, _ -> ok("""{"newTopic": false, "confidence": 0.8}""") }
        assertEquals(listOf(0L), chapterStarts(f, no))
        val unsure = ScriptedLlm("llm") { _, _ -> ok("""{"newTopic": false, "confidence": 0.3}""") }
        assertEquals(chapterStarts(f), chapterStarts(f, unsure))
        val broken = ScriptedLlm("llm") { _, _ -> ok("maybe?") }
        assertEquals(chapterStarts(f), chapterStarts(f, broken)) // can't answer → keep the boundary
    }

    @Test
    fun coarserGranularityGivesFewerChapters() = runTest {
        val f = ChapterFixtures.ALL.first()
        val counts = Granularity.entries.associateWith { chapterStarts(f.copy(granularity = it)).size }
        assertTrue(counts.getValue(Granularity.COARSE) <= counts.getValue(Granularity.NORMAL))
        assertTrue(counts.getValue(Granularity.NORMAL) <= counts.getValue(Granularity.FINE))
        // Never shorter than the minimum length.
        Granularity.entries.forEach { g ->
            val s = chapterStarts(f.copy(granularity = g))
            // Refinement (≤ 4 blocks) and snapping (≤ 10 s) may move each boundary a little: 2 × 50 s slack.
            val slack = 100_000L
            assertTrue(s.drop(1).zipWithNext().all { (a, b) -> b - a >= g.minChapterMs - slack }, "$g: $s")
            assertTrue(s.size < 2 || s[1] >= g.minChapterMs / 2 - slack, "$g: $s")
        }
    }

    @Test
    fun publisherChaptersWinOnPlacement() = runTest {
        val f = ChapterFixtures.ALL.first()
        val sem = InMemorySem()
        sem.saveMerged(EP, emptyList(), f.utterances, emptyList(), StageRecord("merge", "merge", 1, "x", 1))
        val pub =
            listOf(
                Chapter(0, null, "Intro", ChapterSource.PUBLISHER),
                Chapter(400_000, null, "Main", ChapterSource.PUBLISHER),
            )
        runner(sem, null, pub, Granularity.NORMAL).run(EP)
        assertTrue(sem.load(EP).chapters.isEmpty())
        assertEquals("skip:publisher", sem.stages(EP).getValue("chapters").modelId)
    }

    @Test
    fun noTranscriptMakesNoChapter() = runTest {
        // S5-62: analysed before the phone had a recognizer, an episode showed one untitled "Chapter 1".
        val sem = InMemorySem()
        sem.saveMerged(EP, emptyList(), emptyList(), emptyList(), StageRecord("merge", "merge", 1, "x", 1))
        runner(sem, null, granularity = Granularity.NORMAL).run(EP)
        assertTrue(sem.load(EP).chapters.isEmpty())
        assertEquals("skip:empty", sem.stages(EP).getValue("chapters").modelId)
    }

    @Test
    fun metricsMatchOneToOne() {
        val s = BoundaryMetrics.score(listOf(100_000, 110_000, 500_000), listOf(105_000, 300_000), 15_000)
        assertEquals(1.0 / 3, s.precision, 1e-9) // two predictions near one true boundary count once
        assertEquals(0.5, s.recall, 1e-9)
        assertEquals(BoundaryMetrics.Score(1.0, 1.0, 1.0), BoundaryMetrics.score(emptyList(), emptyList(), 1))
    }

    private companion object {
        const val EP = 3L
    }
}
