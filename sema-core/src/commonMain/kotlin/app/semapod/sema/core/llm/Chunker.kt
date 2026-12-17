/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

/** A piece of content with a caller-defined id (utterance index, chapter index, ...). */
data class TextUnit(val id: Int, val text: String)

/** Consecutive units that fit one prompt. [part] > 0 marks the pieces of a unit too long for any prompt. */
data class Chunk(val units: List<TextUnit>, val text: String, val tokens: Int) {
    val firstId: Int get() = units.first().id
    val lastId: Int get() = units.last().id
}

/**
 * Packs units into chunks of at most `budget` tokens, measured with the serving engine's own tokenizer
 * ([countTokens]). Units are counted once each; tokenizers are close to additive across a newline, and the
 * joined text of every chunk is counted again before it is accepted, so the budget is never exceeded.
 */
class Chunker(private val countTokens: suspend (String) -> Int, private val separator: String = "\n") {
    suspend fun pack(units: List<TextUnit>, budget: Int, overlapUnits: Int = 0): List<Chunk> {
        require(budget > 0) { "budget $budget" }
        val pieces = units.flatMap { split(it, budget) }
        val sizes = pieces.map { countTokens(it.text) + SEPARATOR_TOKENS }
        val chunks = mutableListOf<Chunk>()
        var start = 0
        while (start < pieces.size) {
            var end = start
            var sum = 0
            while (end < pieces.size && (end == start || sum + sizes[end] <= budget)) sum += sizes[end++]
            var chunk = chunkOf(pieces.subList(start, end))
            while (chunk.tokens > budget && end - start > 1) chunk = chunkOf(pieces.subList(start, --end))
            chunks += chunk
            if (end >= pieces.size) break
            // Overlap repeats the tail of this chunk for context, but every chunk must still advance.
            start = maxOf(start + 1, end - overlapUnits)
        }
        return chunks
    }

    private suspend fun chunkOf(units: List<TextUnit>): Chunk {
        val text = units.joinToString(separator) { it.text }
        return Chunk(units, text, countTokens(text))
    }

    /** Splits a unit longer than [budget] at word boundaries, sized by its tokens-per-word ratio and checked. */
    private suspend fun split(unit: TextUnit, budget: Int): List<TextUnit> {
        val tokens = countTokens(unit.text)
        if (tokens + SEPARATOR_TOKENS <= budget) return listOf(unit)
        val spaced = unit.text.split(' ').filter { it.isNotEmpty() }
        // Chinese, Japanese or Thai: no spaces to split at, so between any two groups of characters.
        val tight = spaced.size * LONGEST_WORD < unit.text.length
        val words = if (tight) unit.text.chunked(TIGHT_GROUP) else spaced
        val out = mutableListOf<TextUnit>()
        var i = 0
        var perPiece = maxOf(1, (words.size.toLong() * budget * SPLIT_FILL / tokens).toInt())
        while (i < words.size) {
            val n = minOf(perPiece, words.size - i)
            val text = words.subList(i, i + n).joinToString(if (tight) "" else " ")
            if (countTokens(text) + SEPARATOR_TOKENS > budget && n > 1) {
                perPiece = n * SPLIT_FILL_NUM / SPLIT_FILL_DEN
                continue
            }
            out += TextUnit(unit.id, text)
            i += n
        }
        return out
    }

    private companion object {
        const val SEPARATOR_TOKENS = 1
        const val SPLIT_FILL = 0.9
        const val SPLIT_FILL_NUM = 9

        /** On average; longer "words" are text without spaces. */
        const val LONGEST_WORD = 40
        const val TIGHT_GROUP = 4
        const val SPLIT_FILL_DEN = 10
    }
}
