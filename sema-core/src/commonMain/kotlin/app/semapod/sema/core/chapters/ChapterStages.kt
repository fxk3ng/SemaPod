/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.llm.LlmOutputException
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.PromptTemplate
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.pipeline.LlmPause
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.prompts.Prompts
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.core.text.TextLanguage
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Stage 8: ~10 s blocks of utterances → one embedding each (chaptering now, library search in S2-10). */
class EmbedStage(private val router: CapabilityRouter) : PipelineStage {
    override val id = StageId.EMBED
    override val version = 1

    override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.MERGE)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val blocks = TopicSegmenter.blocks(ctx.sem.load(ctx.episodeId).utterances)
        var modelId = "none"
        val vectors = mutableListOf<FloatArray>()
        blocks.chunked(BATCH).forEachIndexed { i, batch ->
            ctx.checkpoint()
            vectors += router.withEmbedder { e ->
                modelId = e.id
                e.embed(batch.map { it.text })
            }
            ctx.progress((i + 1f) * BATCH / blocks.size)
        }
        val embeddings = blocks.zip(vectors) { b, v ->
            ChunkEmbedding(EmbeddingKind.CHUNK, b.idx, b.startMs, b.endMs, Vector.of(v))
        }
        ctx.sem.saveEmbeddings(
            ctx.episodeId,
            EmbeddingKind.CHUNK,
            embeddings,
            ctx.stageRecord(modelId, version, inputHash),
        )
    }

    private companion object {
        const val BATCH = 32
    }
}

/** The publisher's chapters of an episode (S1-07 import); empty when it has none. */
fun interface PublisherChaptersSource {
    suspend fun chapters(episodeId: Long): List<Chapter>
}

/**
 * Stage 9: AI chapter placement (PLAN S2-07). Publisher chapters win: with two or more listed publisher chapters
 * the stage stores no AI chapters (titles and summaries for them come from S2-08); without a transcript it stores
 * none either. Otherwise TextTiling over the
 * block embeddings proposes boundaries, each is snapped to an utterance start and, when [verify] is on, an LLM
 * checks the text on both sides and drops boundaries that don't change topic. Titles are left empty for S2-08.
 */
class ChapterStage(
    private val llm: LlmRunner,
    private val publisher: PublisherChaptersSource,
    private val granularity: () -> Granularity = { Granularity.NORMAL },
    /** Not part of the input hash: finished chapters stay when the setting changes (S5-45). */
    private val verify: () -> Boolean = { true },
) : PipelineStage {
    override val id = StageId.CHAPTERS

    // 2 (S5-12b): ad breaks are chapters of their own; no topic boundary inside one.
    override val version = 2

    override suspend fun inputHash(ctx: StageContext): String {
        val pub = publisher.chapters(ctx.episodeId).filter { it.toc }.joinToString(",") { it.startMs.toString() }
        return ctx.upstreamHash(
            StageId.MERGE,
            StageId.EMBED,
            StageId.ADS,
            extra = "g=${granularity()};v=true;p=${Hashing.fnv1a64Hex(
                pub,
            )};${Prompts.versionKey("chapters-verify")}",
        )
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        if (publisher.chapters(ctx.episodeId).count { it.toc } >= MIN_PUBLISHER_CHAPTERS) {
            ctx.sem.saveChapters(
                ctx.episodeId,
                ChapterSource.AI,
                emptyList(),
                ctx.stageRecord("skip:publisher", version, inputHash),
            )
            return
        }
        val sem = ctx.sem.load(ctx.episodeId)
        val utterances = sem.utterances
        if (utterances.isEmpty()) {
            // S5-62: no transcript (no recognizer yet): no chapters, not one untitled "Chapter 1" over everything.
            val record = ctx.stageRecord("skip:empty", version, inputHash)
            ctx.sem.saveChapters(ctx.episodeId, ChapterSource.AI, emptyList(), record)
            return
        }
        val blocks = sem.embeddings.filter { it.kind == EmbeddingKind.CHUNK }.sortedBy { it.idx }
        val durationMs = utterances.lastOrNull()?.endMs ?: 0L
        val proposed = TopicSegmenter.boundaries(
            blocks.map {
                it.vector
            },
            blocks.map { it.startMs },
            durationMs,
            granularity(),
        )
        val ads = AdChapters(sem.ads)
        // Boundaries inside an ad break or at its edges aren't topic changes; the breaks get their own below.
        val topical = proposed.map { BoundarySnapper.snap(it.timeMs, utterances) }.distinct()
        val snapped = ads.starts(listOf(0L) + topical, utterances).filter { it in topical }
        var modelId = "texttiling"
        val kept = if (verify() && snapped.isNotEmpty()) {
            modelId += "+llm"
            val lang = TextLanguage.ofEpisode(sem.words)
            try {
                snapped.filter { t ->
                    ctx.checkpoint()
                    isTopicChange(t, utterances, lang)
                }
            } catch (e: NoProviderException) {
                LlmPause.ifForNow(e) // busy or in the background: check the rest later (S2-14)
                // No model on this phone (or none for this language): the boundaries stand unchecked (S2-12).
                modelId = "texttiling"
                snapped
            }
        } else {
            snapped
        }
        val starts = ads.starts(listOf(0L) + kept, utterances)
        val chapters = starts.map { Chapter(startMs = it, endMs = null, title = "", source = ChapterSource.AI) }
        ctx.sem.saveChapters(ctx.episodeId, ChapterSource.AI, chapters, ctx.stageRecord(modelId, version, inputHash))
    }

    /** True unless the LLM is fairly sure both sides are one topic; an LLM that can't answer keeps the boundary. */
    @Suppress("SwallowedException") // by design: no usable answer from any model → keep the boundary
    private suspend fun isTopicChange(t: Long, utterances: List<Utterance>, lang: LanguageTag): Boolean {
        val budget = llm.contentBudget(VERIFY_PROMPT, emptyMap(), lang) / 2
        val count = llm.tokenCounter(lang)
        val before = sideText(
            utterances.filter {
                it.startMs < t
            }.asReversed(),
            budget,
            count,
        ).reversed().joinToString(" ")
        val after = sideText(utterances.filter { it.startMs >= t }, budget, count).joinToString(" ")
        val prompt = VERIFY_PROMPT.render(mapOf("before" to before, "after" to after))
        return try {
            llm.json("chapters-verify", prompt, VERIFY_SCHEMA, lang, VERIFY_MAX_OUTPUT) { e ->
                val o = e.jsonObject
                val newTopic =
                    o.getValue("newTopic").jsonPrimitive.booleanOrNull ?: error("newTopic must be true or false")
                newTopic || (o["confidence"]?.jsonPrimitive?.doubleOrNull ?: 1.0) < SAME_TOPIC_CONFIDENCE
            }
        } catch (e: LlmOutputException) {
            true
        }
    }

    /** Utterance texts from the boundary outward while they fit [budget] tokens and [SIDE_MS] of audio. */
    private suspend fun sideText(outward: List<Utterance>, budget: Int, count: suspend (String) -> Int): List<String> {
        val out = mutableListOf<String>()
        var used = 0
        for (u in outward) {
            val n = count(u.text) + 1
            if (used + n > budget || (outward.first().startMs - u.startMs).let { kotlin.math.abs(it) } > SIDE_MS) break
            out += u.text
            used += n
        }
        return out
    }

    companion object {
        const val MIN_PUBLISHER_CHAPTERS = 2
        private const val SIDE_MS = 90_000L
        private const val VERIFY_MAX_OUTPUT = 64
        private const val SAME_TOPIC_CONFIDENCE = 0.6

        val VERIFY_PROMPT: PromptTemplate get() = Prompts.get("chapters-verify", null)

        const val VERIFY_SCHEMA = """{"type":"object","required":["newTopic"],"properties":{
            "newTopic":{"type":"boolean"},"confidence":{"type":"number"}}}"""
    }
}
