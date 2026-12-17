/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.search

import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.sem.FtsQuery

/** One matching stretch of one episode. A lexical [snippet] marks matched words with [Snippet.OPEN]/[Snippet.CLOSE]. */
data class SearchHit(val episodeId: Long, val startMs: Long, val endMs: Long, val snippet: String)

enum class MatchKind { TEXT, MEANING }

/** One result: a chapter, or the whole episode when it has none, with the hit to jump to. */
data class ChapterCard(
    val episodeId: Long,
    /** -1 and null title: the episode has no chapters. */
    val chapterIndex: Int,
    val chapterTitle: String?,
    val chapterStartMs: Long,
    val hitMs: Long,
    val snippet: String,
    val matches: Set<MatchKind>,
    /** Word matches in this chapter (meaning matches aren't counted). */
    val textHits: Int,
    val score: Double,
)

data class SearchResults(val cards: List<ChapterCard>, val semanticUsed: Boolean)

/** Storage side of library search (sema-data implements it over FTS and the vector index). */
interface SearchIndex {
    /**
     * [match] is a MATCH expression from [FtsQuery]. Analysed episodes' hits first, then publisher transcripts;
     * within each, newest episode first and in time order (fusion breaks hit-count ties by this order).
     * With [person] only what that speaker says in analysed episodes (S3-04).
     */
    suspend fun lexical(match: String, limit: Int, person: String? = null): List<SearchHit>

    /**
     * Hits whose embedding from [modelId] is within [minScore] cosine of [query], best first. With [person] only
     * stretches where that speaker has a real part, starting with their words (S3-04).
     */
    suspend fun semantic(
        query: FloatArray,
        modelId: String,
        limit: Int,
        minScore: Float,
        person: String? = null,
    ): List<SearchHit>

    /** The chapters the episode shows ([app.semapod.sema.core.publisher.ChapterPrecedence]), start-sorted. */
    suspend fun chapters(episodeId: Long): List<Chapter>
}

/**
 * Library-wide search (PLAN S2-10): word matches from the full-text indexes plus meaning matches from the chunk
 * embeddings, fused per chapter. Without an embedder (none installed, quota, wrong language) it is word search
 * only and says so in [SearchResults.semanticUsed].
 */
class LibrarySearch(
    private val index: SearchIndex,
    private val router: CapabilityRouter?,
    private val hitLimit: Int = HIT_LIMIT,
    private val minSemanticScore: Float = MIN_SEMANTIC_SCORE,
) {
    /** [person]: only what this speaker says ([SpokenBy]). */
    suspend fun search(text: String, maxCards: Int = MAX_CARDS, person: String? = null): SearchResults {
        val match = FtsQuery.build(text) ?: return SearchResults(emptyList(), semanticUsed = false)
        val lexical = index.lexical(match, hitLimit, person)
        val semantic = semantic(text.trim(), person)
        val chapters = (lexical + semantic.orEmpty()).map {
            it.episodeId
        }.distinct().associateWith { index.chapters(it) }
        return SearchResults(ResultFusion.cards(lexical, semantic.orEmpty(), chapters, maxCards), semantic != null)
    }

    private suspend fun semantic(text: String, person: String?): List<SearchHit>? = if (router == null ||
        text.length < MIN_SEMANTIC_CHARS
    ) {
        null
    } else {
        try {
            router.withEmbedder { e ->
                index.semantic(e.embed(listOf(text)).single(), e.id, hitLimit, minSemanticScore, person)
            }
        } catch (_: NoProviderException) {
            null
        }
    }

    companion object {
        const val HIT_LIMIT = 500
        const val MAX_CARDS = 50

        /** Shorter queries are prefixes being typed: embedding "so" says nothing about "sourdough". */
        const val MIN_SEMANTIC_CHARS = 4

        /** Cosine floor for meaning-only matches; model dependent, revisit with real embedders (DT-014). */
        const val MIN_SEMANTIC_SCORE = 0.35f
    }
}

/**
 * Groups hits into chapter cards and ranks the cards by reciprocal-rank fusion: each list ranks the cards (word
 * matches by how many hits the chapter holds, meaning matches by best similarity) and a card scores
 * Σ 1/(k + rank). Robust to the two lists' incomparable scores, no tuning beyond k.
 */
object ResultFusion {
    const val RRF_K = 60

    private data class Key(val episodeId: Long, val chapterIndex: Int)

    fun cards(
        lexical: List<SearchHit>,
        semantic: List<SearchHit>,
        chapters: Map<Long, List<Chapter>>,
        max: Int,
    ): List<ChapterCard> {
        fun key(h: SearchHit) =
            Key(h.episodeId, chapters[h.episodeId].orEmpty().indexOfLast { it.startMs <= h.startMs })
        val byLexical = lexical.groupBy(::key)
        val bySemantic = semantic.groupBy(::key) // first hit per card is its best: input is best first
        val score = HashMap<Key, Double>()
        byLexical.entries.sortedByDescending { it.value.size }.forEachIndexed { rank, (k, _) -> score[k] = rrf(rank) }
        bySemantic.keys.forEachIndexed { rank, k -> score[k] = (score[k] ?: 0.0) + rrf(rank) }
        return score.entries.sortedWith(
            compareByDescending<Map.Entry<Key, Double>> {
                it.value
            }.thenByDescending { it.key.episodeId },
        )
            .take(max)
            .map { (k, s) ->
                val words = byLexical[k].orEmpty()
                val best = words.firstOrNull() ?: bySemantic.getValue(k).first()
                val chapter = chapters[k.episodeId].orEmpty().getOrNull(k.chapterIndex)
                ChapterCard(
                    episodeId = k.episodeId,
                    chapterIndex = k.chapterIndex,
                    chapterTitle = chapter?.title,
                    chapterStartMs = chapter?.startMs ?: 0,
                    hitMs = best.startMs,
                    snippet = best.snippet,
                    matches = buildSet {
                        if (words.isNotEmpty()) add(MatchKind.TEXT)
                        if (k in bySemantic) add(MatchKind.MEANING)
                    },
                    textHits = words.size,
                    score = s,
                )
            }
    }

    private fun rrf(rank: Int) = 1.0 / (RRF_K + rank + 1)
}

/** Match markers inside lexical snippets; control characters, so they never collide with transcript text. */
object Snippet {
    const val OPEN = "\u0002"
    const val CLOSE = "\u0003"

    /** The plain text and the ranges that were marked. Unbalanced markers are dropped. */
    fun parse(marked: String): Pair<String, List<IntRange>> {
        val text = StringBuilder()
        val ranges = mutableListOf<IntRange>()
        var open = -1
        marked.forEach { c ->
            when (c.toString()) {
                OPEN -> open = text.length

                CLOSE -> {
                    if (open in 0 until text.length) ranges += open until text.length
                    open = -1
                }

                else -> text.append(c)
            }
        }
        return text.toString() to ranges
    }
}
