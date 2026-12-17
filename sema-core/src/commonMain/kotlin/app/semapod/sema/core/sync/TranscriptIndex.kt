/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sync

import app.semapod.ai.api.Word
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.text.Scripts
import kotlin.math.abs
import kotlin.math.ln

/** Where a probe's recognized words sit in the publisher transcript. Times: [firstMs]/[lastMs] are file time. */
data class ProbeMatch(
    /** File time − publisher time, median over the evidence. */
    val offsetMs: Long,
    /** Start of the first and end of the last recognized content word: content certainly spans these. */
    val firstMs: Long,
    val lastMs: Long,
    val votes: Int,
    /** Evidence in nats ([TranscriptIndex.confirm]); 0 for a free search. */
    val score: Double = 0.0,
)

/**
 * The publisher transcript, indexed for locating what a recognizer heard (S2-03b). Two questions:
 * - [match]: where is this? Recognized word pairs vote for an offset (file time − publisher time); the densest
 *   cluster wins. Pairs, not single words, so frequent words don't drown the signal.
 * - [confirm]: is this content at the offset we expect? Single words count, weighted by how unlikely a chance
 *   match is, so a few stop words in an ad ("und", "the") can't pass for content.
 * Both tolerate recognition errors (ADR-002: ~16 % WER for ML Kit Basic) and interpolated publisher times.
 */
class TranscriptIndex(transcript: List<SemWord>) {
    /** Letter by letter where a script has no spaces: there the two sides cut the same sentence differently (S5-47). */
    private val words = transcript.flatMap { w ->
        letters(w.text, w.startMs, w.endMs) { t, s, e -> w.copy(text = t, startMs = s, endMs = e) }
    }
    private val starts = LongArray(words.size) { words[it].startMs }
    private val norms = words.map { norm(it.text) }
    private val byWord: Map<String, List<Int>> = words.indices.groupBy { norms[it] }
    private val spanMs = maxOf(words.maxOfOrNull { it.endMs } ?: 0L, BAND_MS)
    private val pairs: Map<String, List<Int>> = buildMap<String, MutableList<Int>> {
        for (i in 0 until norms.size - 1) {
            if (norms[i].isNotEmpty() && norms[i + 1].isNotEmpty()) {
                getOrPut("${norms[i]} ${norms[i + 1]}") { mutableListOf() } += i
            }
        }
    }.filterValues { it.size <= maxOf(MIN_RARE, words.size / PAIR_DIVISOR) } // "in der" says nothing about where

    /**
     * Free search within publisher time [publisherFrom]..[publisherTo]. Null when fewer than [minVotes] recognized
     * pairs agree within [clusterMs] (an ad, music, silence, or too few words).
     */
    fun match(heard: List<Word>, publisherFrom: Long, publisherTo: Long, clusterMs: Long, minVotes: Int): ProbeMatch? {
        val recognized = heard.flatMap(::letters)
        val votes = votes(recognized, publisherFrom, publisherTo).sortedBy { it.offset }
        var best = IntRange.EMPTY
        var lo = 0
        for (hi in votes.indices) {
            while (votes[hi].offset - votes[lo].offset > clusterMs) lo++
            if (hi - lo + 1 > best.count()) best = lo..hi
        }
        val cluster = votes.slice(best).distinctBy { it.word }
        if (cluster.size < minVotes) return null
        val offset = cluster.map { it.offset }.sorted()[cluster.size / 2]
        val seeds = cluster.flatMap { listOf(it.word, it.word + 1) }.toSet()
        return extent(recognized, offset, clusterMs, seeds, cluster.size)
    }

    /**
     * Content at about [offsetMs] (± [tolMs])? The evidence is the surprisal of the recognized words that the
     * transcript has within one [BAND_MS] band of offsets: a word occurring n times in an episode of length T matches
     * a band by chance with p ≈ n·band/T, so it adds −ln p. Real speech lines up within recognizer jitter, many
     * words in one band; chance matches in an ad scatter over the whole tolerance. Null below [minScore] (nats).
     */
    fun confirm(heard: List<Word>, offsetMs: Long, tolMs: Long, minScore: Double): ProbeMatch? {
        val recognized = heard.flatMap(::letters)
        val candidates = recognized.indices.flatMap { i ->
            val w = recognized[i]
            byWord[norm(w.text)].orEmpty().map { w.startMs - starts[it] - offsetMs }.filter { abs(it) <= tolMs }
                .map { Candidate(it, i, surprisal(w)) }
        }.sortedBy { it.delta }
        var bestScore = 0.0
        var best = IntRange.EMPTY
        var lo = 0
        for (hi in candidates.indices) {
            while (candidates[hi].delta - candidates[lo].delta > BAND_MS) lo++
            val score = candidates.subList(lo, hi + 1).groupBy { it.word }.values.sumOf { c -> c.maxOf { it.bits } }
            if (score > bestScore) {
                bestScore = score
                best = lo..hi
            }
        }
        if (best.isEmpty() || bestScore < minScore) return null
        val band = candidates.slice(best).distinctBy { it.word }
        val offset = offsetMs + band.map { it.delta }.sorted()[band.size / 2]
        return extent(recognized, offset, tolMs, band.map { it.word }.toSet(), band.size)?.copy(score = bestScore)
    }

    private data class Candidate(val delta: Long, val word: Int, val bits: Double)

    /** −ln of the chance that [w] matches one [BAND_MS] band anywhere in the episode. */
    private fun surprisal(w: Word): Double {
        val n = byWord[norm(w.text)].orEmpty().size
        return if (n == 0) 0.0 else ln(spanMs.toDouble() / (n * BAND_MS)).coerceAtLeast(0.0)
    }

    /**
     * The run of recognized words around the [seeds] (indices into [recognized]) that follows the transcript.
     * From the outermost seeds it grows word by word, each step to one of the next [SKIP_WORDS] transcript words
     * (the recognizer drops and inserts some) at a time consistent with the local offset, which it follows, so a
     * new cue's different timing error doesn't stop it. Ad speech almost never continues the transcript's
     * sentence, so the run ends where the content does; a gap of [RUN_GAP_MS] without a step ends it too.
     */
    private fun extent(recognized: List<Word>, offset: Long, tol: Long, seeds: Set<Int>, votes: Int): ProbeMatch? {
        val order = recognized.indices.sortedBy { recognized[it].startMs }
        // Grow from every seed and keep the longest chain: a chance match inside an ad can be a seed too, but its
        // chain is a word or two, while content's runs on.
        val best = order.indices.filter { order[it] in seeds }.map { from ->
            val right = grow(recognized, order, from, offset, tol, forward = true)
            val left = grow(recognized, order, from, offset, tol, forward = false)
            Triple(left.first, right.first, left.second + right.second)
        }.maxByOrNull { it.third } ?: return null
        return ProbeMatch(offset, recognized[order[best.first]].startMs, recognized[order[best.second]].endMs, votes)
    }

    /**
     * The furthest position in [order] reachable from [from] by following the transcript, and the steps taken.
     * Content's chain steps over a misheard word now and then; a step across [TRIM_SKIPPED] or more unmatched
     * words at the end of the chain is most likely ad speech that happened to fit, so the end is trimmed back.
     */
    private fun grow(
        recognized: List<Word>,
        order: List<Int>,
        from: Int,
        offset: Long,
        tol: Long,
        forward: Boolean,
    ): Pair<Int, Int> {
        val seed = recognized[order[from]]
        var at = nearest(seed, offset, tol) ?: return from to 0
        var ref = seed.startMs - starts[at]
        val chain = mutableListOf(from to 0) // position, unmatched words skipped to get there
        val step = if (forward) 1 else -1
        var k = from + step
        while (k in order.indices) {
            val w = recognized[order[k]]
            val last = recognized[order[chain.last().first]]
            if ((if (forward) w.startMs - last.endMs else last.startMs - w.endMs) > RUN_GAP_MS) break
            val key = norm(w.text)
            val next = (1..SKIP_WORDS).map { at + it * step }.firstOrNull { q ->
                q in starts.indices && norms[q] == key && abs(w.startMs - starts[q] - ref) <= tol
            }
            if (next != null) {
                at = next
                ref = w.startMs - starts[next]
                chain += k to abs(k - chain.last().first) - 1
            }
            k += step
        }
        while (chain.size > 1 && chain.last().second >= TRIM_SKIPPED) chain.removeAt(chain.lastIndex)
        return chain.last().first to chain.size - 1
    }

    /** The transcript position of [w] closest to where [offset] puts it, within [tol]. */
    private fun nearest(w: Word, offset: Long, tol: Long): Int? = byWord[norm(w.text)].orEmpty()
        .filter { abs(w.startMs - starts[it] - offset) <= tol }
        .minByOrNull { abs(w.startMs - starts[it] - offset) }

    private fun votes(recognized: List<Word>, from: Long, to: Long): List<Vote> = buildList {
        for (i in 0 until recognized.size - 1) {
            val a = norm(recognized[i].text)
            val b = norm(recognized[i + 1].text)
            if (a.isEmpty() || b.isEmpty()) continue
            pairs["$a $b"]?.forEach { p -> if (starts[p] in from..to) add(Vote(recognized[i].startMs - starts[p], i)) }
        }
    }

    private data class Vote(val offset: Long, val word: Int)

    companion object {
        private const val MIN_RARE = 3

        /** Word pairs recurring more often than once per this many words don't vote in a free search. */
        private const val PAIR_DIVISOR = 3_000

        /** Words of one publisher cue line up this well (recognizer timing jitter plus interpolation within a cue). */
        private const val BAND_MS = 400L

        /** Words further apart than this (in file time) are separate runs: a pause, or content vs. ad. */
        private const val RUN_GAP_MS = 2_500L

        /** A run's next word is one of this many transcript words ahead: the recognizer drops some. */
        private const val SKIP_WORDS = 4

        /** Unmatched recognized words before a chain's last step that make it suspect (see [grow]). */
        private const val TRIM_SKIPPED = 2

        private fun letters(w: Word): List<Word> =
            letters(w.text, w.startMs, w.endMs) { t, s, e -> w.copy(text = t, startMs = s, endMs = e) }

        /** One piece per letter, its time spread evenly; a word of a script with spaces stays whole. */
        private fun <T> letters(text: String, startMs: Long, endMs: Long, piece: (String, Long, Long) -> T): List<T> {
            val plain = norm(text)
            if (plain.none(Scripts::spaceless)) return listOf(piece(text, startMs, endMs))
            val step = (endMs - startMs).toDouble() / plain.length
            return plain.mapIndexed { i, c ->
                piece(c.toString(), startMs + (step * i).toLong(), startMs + (step * (i + 1)).toLong())
            }
        }

        /** Lowercase letters and digits only: punctuation and casing differ between recognizer and transcript. */
        fun norm(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }
    }
}
