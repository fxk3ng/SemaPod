/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.MergeStage
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.core.summary.SummaryStage
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LexicalEmbedderTest {
    private val embedder = LexicalEmbedder()

    /** Three 12-minute topics with their own words in a common stream of talk, an utterance every 5 s. */
    private fun topicTalk(): List<Utterance> {
        val topics = listOf(
            "rakete mond orbit astronaut startrampe triebwerk landung kapsel umlaufbahn schwerkraft",
            "tomate pasta knoblauch pfanne rezept olivenöl basilikum ofen teig gewürz",
            "bundestag koalition wahlkampf minister haushalt opposition gesetz abstimmung partei kanzler",
        ).map { it.split(' ') }
        val talk = "heute gesprochen gesagt finde wirklich spannend frage antwort beispiel moment gerade richtig"
            .split(' ')
        val random = Random(7)
        return (0 until 3 * 12 * 12).map { i ->
            val topic = topics[i / (12 * 12)]
            val words = List(12) { if (it % 3 == 0) topic.random(random) else talk.random(random) }
            Utterance("A", i * 5_000L, i * 5_000L + 4_800L, words.joinToString(" "), i * 12, i * 12 + 11)
        }
    }

    @Test
    fun vectorsAreUnitLengthAndStopWordsDoNotCount() = runTest {
        val (a, b, empty) = embedder.embed(listOf("Die Raketen und der Mond", "the rockets of the moon", "und der die"))
        listOf(a, b, empty).forEach { v -> assertEquals(1.0, v.sumOf { (it * it).toDouble() }, 1e-4) }
        assertEquals(listOf("raket", "mond"), LexicalEmbedder.tokens("Die Raketen und der Mond"))
        assertEquals(LexicalEmbedder.tokens("Rakete"), LexicalEmbedder.tokens("Raketen"))
        assertTrue(Vector.of(a) cosine Vector.of(embedder.vector("Mond Raketen")) > 0.99f)
    }

    /**
     * Three 12-minute topics with their own words in a common stream of talk: the chapter starts come out within
     * 30 s of the true changes, the precision the snapper then refines.
     */
    @Test
    fun textTilingOverLexicalVectorsFindsTheTopicChanges() = runTest {
        val utterances = topicTalk()
        val blocks = TopicSegmenter.blocks(utterances)
        val vectors = embedder.embed(blocks.map { it.text }).map(Vector::of)
        val found = TopicSegmenter.boundaries(vectors, blocks.map { it.startMs }, 36 * 60_000L, Granularity.NORMAL)
        assertEquals(2, found.size, "$found")
        listOf(12 * 60_000L, 24 * 60_000L).zip(found) { truth, b -> assertTrue(abs(b.timeMs - truth) <= 30_000, "$b") }
    }

    /**
     * S2-12, the chain the phone runs: ASR's words → MERGE without a diarizer → EMBED through the router's lexical
     * fallback → CHAPTERS and SUMMARIES without a model: the chapters stand, unchecked and untitled.
     */
    @Test
    fun thePhonesChainPlacesChaptersFromWordsAlone() = runTest {
        val words = topicTalk().flatMap { u ->
            u.text.split(' ').mapIndexed { k, w -> SemWord(w, u.startMs + k * 350L, u.startMs + k * 350L + 300L, 0.9f) }
        }
        val sem = InMemorySem()
        val asr = object : PipelineStage {
            override val id = StageId.ASR
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "w"

            override suspend fun run(ctx: StageContext, inputHash: String) =
                ctx.sem.saveWords(ctx.episodeId, words, ctx.stageRecord("rec", version, inputHash))
        }
        val router = DefaultCapabilityRouter(AiProviders(embedders = listOf(LexicalEmbedder())))
        val stages = listOf(
            asr,
            MergeStage(),
            EmbedStage(router),
            ChapterStage(LlmRunner(router, InMemoryLlmCache()), { emptyList() }),
            SummaryStage(LlmRunner(router, InMemoryLlmCache()), { emptyList() }),
        )
        assertIs<PipelineOutcome.Done>(PipelineRunner(stages, sem, InMemoryChunks()) { 1L }.run(1))
        val model = sem.load(1)
        assertEquals("lexical-hash/v1", model.stages.getValue(StageId.EMBED.key).modelId)
        assertEquals("texttiling", model.stages.getValue(StageId.CHAPTERS.key).modelId)
        assertEquals("skip:no llm", model.stages.getValue(StageId.SUMMARIES.key).modelId)
        val starts = model.chapters.map { it.startMs }
        assertEquals(3, starts.size, "$starts")
        assertEquals(0L, starts.first())
        listOf(12 * 60_000L, 24 * 60_000L).zip(starts.drop(1)) { t, s -> assertTrue(abs(s - t) <= 30_000, "$starts") }
    }
}
