/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.TopK
import app.semapod.sema.core.sem.Vector

data class VectorHit(
    val episodeId: Long,
    val kind: EmbeddingKind,
    val idx: Int,
    val startMs: Long,
    val endMs: Long,
    val score: Float,
)

/**
 * Brute-force cosine nearest neighbours over `sem_embedding` (PLAN S2-01: "brute-force cosine first; ADR if
 * switching"). Streams rows in keyset pages and keeps a top-k heap, so memory stays at one page whatever the
 * library size. Cost is one dot product per stored vector: a 1 000-episode library with ~60 chunks of 384 dims
 * each is ~23 M multiply-adds per query. Measure on a phone before replacing it with an ANN index.
 */
class SemVectorStore(private val dao: SemDao, private val pageSize: Int = DEFAULT_PAGE) {
    suspend fun nearest(
        query: Vector,
        modelId: String,
        kind: EmbeddingKind,
        k: Int,
        episodeId: Long? = null,
        minScore: Float = -1f,
        /** Only these episodes; null: all. */
        episodes: Set<Long>? = null,
    ): List<VectorHit> {
        val top = TopK<VectorHit>(k)
        var after = 0L
        while (true) {
            val page = dao.embeddingPage(modelId, kind, episodeId, after, pageSize)
            page.forEach { row ->
                if (row.dim == query.dim && (episodes == null || row.episodeId in episodes)) {
                    val score = query cosine Vector.fromBytes(row.vector)
                    if (score >=
                        minScore
                    ) {
                        top.offer(score, VectorHit(row.episodeId, row.kind, row.idx, row.startMs, row.endMs, score))
                    }
                }
            }
            if (page.size < pageSize) break
            after = page.last().rowId
        }
        return top.result().map { it.second }
    }

    private companion object {
        const val DEFAULT_PAGE = 512
    }
}
