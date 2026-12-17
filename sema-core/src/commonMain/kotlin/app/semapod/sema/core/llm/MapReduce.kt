/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

/**
 * Map-reduce over long transcripts for small context windows (Gemini Nano class: ~4k tokens in, short outputs).
 * Map calls run one at a time: on-device engines serve one request at a time anyway, and in order means a cached
 * prefix after an interruption. Reduce is a tree: partial results are packed into groups that fit the budget and
 * reduced level by level until one call can take them all.
 */
class MapReduce(private val chunker: Chunker) {
    suspend fun <M> map(chunks: List<Chunk>, f: suspend (Chunk) -> M): List<M> = chunks.map { f(it) }

    suspend fun reduce(parts: List<String>, budget: Int, f: suspend (List<String>) -> String): String {
        require(parts.isNotEmpty()) { "nothing to reduce" }
        var level = parts
        repeat(MAX_LEVELS) {
            val groups = chunker.pack(level.mapIndexed { i, t -> TextUnit(i, t) }, budget)
            if (groups.size == 1) return f(level)
            val next = groups.map { g -> f(g.units.map { it.text }) }
            check(next.size < level.size) { "reduce made no progress (${level.size} parts)" }
            level = next
        }
        error("reduce did not converge in $MAX_LEVELS levels")
    }

    private companion object {
        const val MAX_LEVELS = 8
    }
}
