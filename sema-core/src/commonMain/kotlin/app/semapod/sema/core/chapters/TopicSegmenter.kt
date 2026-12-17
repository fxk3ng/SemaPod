/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.core.text.Scripts
import kotlin.math.abs
import kotlin.math.sqrt

/** How fine AI chapters are: the shortest chapter the segmenter will produce. */
enum class Granularity(val minChapterMs: Long) {
    COARSE(minutes = 10),
    NORMAL(minutes = 5),
    FINE(minutes = 2),
    ;

    constructor(minutes: Int) : this(minutes * MS_PER_MINUTE)
}

private const val MS_PER_MINUTE = 60_000L

/** A run of utterances embedded as one vector (stage 8). */
data class Block(val idx: Int, val startMs: Long, val endMs: Long, val text: String)

/** A proposed chapter start, with the depth of the similarity valley it came from. */
data class Boundary(val timeMs: Long, val depth: Double)

/**
 * TextTiling-style topic segmentation over block embeddings (Hearst 1997, block comparison, with dense vectors
 * instead of term counts):
 * 1. At each gap between blocks, the cosine between the mean vector of the [WINDOW] blocks before and after.
 * 2. Smoothed by a 3-tap moving average.
 * 3. Depth of each valley: how far the curve climbs on both sides before turning down.
 * 4. Valleys deeper than mean − sd/2 (and ≥ 35 % of the deepest) become candidates; the deepest win, at least
 *    one minimum chapter length apart and half of one from either end.
 * 5. Each boundary is refined against the whole segments on both sides ([refine]).
 */
object TopicSegmenter {
    const val BLOCK_MS = 10_000L
    const val WINDOW = 6

    /** Consecutive utterances grouped into blocks of at least [targetMs]; the last block may be shorter. */
    fun blocks(utterances: List<Utterance>, targetMs: Long = BLOCK_MS): List<Block> {
        val out = mutableListOf<Block>()
        var first = 0
        for (i in utterances.indices) {
            val last = i == utterances.lastIndex
            if (utterances[i].endMs - utterances[first].startMs >= targetMs || last) {
                val span = utterances.subList(first, i + 1)
                out += Block(out.size, span.first().startMs, span.last().endMs, Scripts.join(span.map { it.text }))
                first = i + 1
            }
        }
        return out
    }

    /** Similarity at gap i, between block i and block i + 1. */
    fun similarity(vectors: List<Vector>, window: Int = WINDOW): DoubleArray =
        DoubleArray(maxOf(0, vectors.size - 1)) { i ->
            val left = mean(vectors.subList(maxOf(0, i - window + 1), i + 1))
            val right = mean(vectors.subList(i + 1, minOf(vectors.size, i + 1 + window)))
            (left cosine right).toDouble()
        }

    fun smooth(x: DoubleArray): DoubleArray = DoubleArray(x.size) { i ->
        val lo = maxOf(0, i - 1)
        val hi = minOf(x.lastIndex, i + 1)
        (lo..hi).sumOf { x[it] } / (hi - lo + 1)
    }

    /** Depth of each gap; zero where the curve isn't at a local minimum. */
    fun depth(sim: DoubleArray): DoubleArray = DoubleArray(sim.size) { i ->
        val isMin = (i == 0 || sim[i] <= sim[i - 1]) && (i == sim.lastIndex || sim[i] <= sim[i + 1])
        if (!isMin) return@DoubleArray 0.0
        var l = i
        while (l > 0 && sim[l - 1] >= sim[l]) l--
        var r = i
        while (r < sim.lastIndex && sim[r + 1] >= sim[r]) r++
        (sim[l] - sim[i]) + (sim[r] - sim[i])
    }

    /** Candidate chapter starts from block embeddings ([starts]: the start time of each block). */
    fun boundaries(
        vectors: List<Vector>,
        starts: List<Long>,
        durationMs: Long,
        granularity: Granularity,
    ): List<Boundary> {
        val depth = if (vectors.size < 2 * WINDOW) DoubleArray(0) else depth(smooth(similarity(vectors)))
        val valleys = depth.indices.filter { depth[it] > 0 }
        if (valleys.isEmpty()) return emptyList()
        val mean = valleys.sumOf { depth[it] } / valleys.size
        val sd = sqrt(valleys.sumOf { (depth[it] - mean) * (depth[it] - mean) } / valleys.size)
        val cutoff = maxOf(mean - sd * CUTOFF_SD, valleys.maxOf { depth[it] } * MIN_RELATIVE_DEPTH)
        val minLen = granularity.minChapterMs
        val chosen = mutableListOf<Int>() // block index where a chapter starts
        valleys.filter { depth[it] >= cutoff }.sortedByDescending { depth[it] }.forEach { gap ->
            val t = starts[gap + 1]
            val fits = t >= minLen / 2 && durationMs - t >= minLen / 2 && chosen.none { abs(starts[it] - t) < minLen }
            if (fits) chosen += gap + 1
        }
        val depthAt = chosen.associateWith { depth[it - 1] }
        return refine(vectors, chosen.sorted()).map { Boundary(starts[it.first], depthAt.getValue(it.second)) }
    }

    /**
     * Moves each boundary (block index) up to [REFINE_BLOCKS] blocks, staying between its neighbours, to where the
     * segments on both sides are most coherent: max ‖Σ left‖ + ‖Σ right‖ over the unit vectors of the two whole
     * segments, i.e. the sum of every block's cosine to its own segment's centroid. The valley of the 60 s window
     * curve is broad; minutes of context on each side place the change far more precisely.
     * Returns (refined, original) pairs.
     */
    fun refine(vectors: List<Vector>, boundaries: List<Int>): List<Pair<Int, Int>> {
        if (boundaries.isEmpty()) return emptyList()
        val dim = vectors.first().dim
        val prefix = Array(vectors.size + 1) { DoubleArray(dim) }
        vectors.forEachIndexed { i, v -> for (d in 0 until dim) prefix[i + 1][d] = prefix[i][d] + v[d] }
        fun norm(from: Int, to: Int) =
            sqrt((0 until dim).sumOf { d -> (prefix[to][d] - prefix[from][d]).let { it * it } })
        val b = boundaries.toMutableList()
        repeat(REFINE_PASSES) {
            for (i in b.indices) {
                val lo = maxOf(b.getOrElse(i - 1) { 0 } + 1, b[i] - REFINE_BLOCKS)
                val hi = minOf(b.getOrElse(i + 1) { vectors.size } - 1, b[i] + REFINE_BLOCKS)
                val left = b.getOrElse(i - 1) { 0 }
                val right = b.getOrElse(i + 1) { vectors.size }
                b[i] = (lo..hi).maxBy { j -> norm(left, j) + norm(j, right) }
            }
        }
        return b.zip(boundaries)
    }

    private fun mean(vs: List<Vector>): Vector {
        val acc = FloatArray(vs.first().dim)
        vs.forEach { v -> for (d in acc.indices) acc[d] += v[d] }
        return Vector.of(acc)
    }

    /** TextTiling's liberal cutoff (Hearst 1997): mean − sd/2 of the valley depths. */
    private const val CUTOFF_SD = 0.5

    /** Valleys shallower than this share of the deepest one are noise, whatever the distribution. */
    private const val MIN_RELATIVE_DEPTH = 0.35
    private const val REFINE_BLOCKS = 4
    private const val REFINE_PASSES = 2
}

/**
 * Moves a boundary onto the most plausible utterance start within ±[windowMs]: long pauses and speaker changes
 * score, distance from the proposed time costs. A topic change in a podcast almost always starts a sentence and
 * very often follows a pause or a hand-over.
 */
object BoundarySnapper {
    const val WINDOW_MS = 10_000L
    private const val PAUSE_CAP_MS = 3_000.0
    private const val TURN_BONUS = 0.3

    fun snap(timeMs: Long, utterances: List<Utterance>, windowMs: Long = WINDOW_MS): Long {
        val best = (1 until utterances.size)
            .filter { abs(utterances[it].startMs - timeMs) <= windowMs }
            .maxByOrNull { i ->
                val u = utterances[i]
                val prev = utterances[i - 1]
                val pause = (u.startMs - prev.endMs).coerceIn(0, PAUSE_CAP_MS.toLong()) / PAUSE_CAP_MS
                val turn = if (u.speakerId != prev.speakerId) TURN_BONUS else 0.0
                pause * 2 + turn - abs(u.startMs - timeMs).toDouble() / windowMs
            }
        return best?.let { utterances[it].startMs } ?: timeMs
    }
}

/** Boundary precision/recall/F1 with one-to-one matching within a tolerance (PLAN S2-07: ±15 s). */
object BoundaryMetrics {
    data class Score(val precision: Double, val recall: Double, val f1: Double)

    fun score(predicted: List<Long>, truth: List<Long>, toleranceMs: Long): Score {
        val pairs = predicted.indices.flatMap { p ->
            truth.indices.map { t -> Triple(p, t, abs(predicted[p] - truth[t])) }
        }
            .filter { it.third <= toleranceMs }
            .sortedBy { it.third }
        val usedP = mutableSetOf<Int>()
        val usedT = mutableSetOf<Int>()
        pairs.forEach { (p, t, _) ->
            if (p !in usedP && t !in usedT) {
                usedP += p
                usedT += t
            }
        }
        val precision = if (predicted.isEmpty()) 1.0 else usedP.size.toDouble() / predicted.size
        val recall = if (truth.isEmpty()) 1.0 else usedT.size.toDouble() / truth.size
        val f1 = if (precision + recall == 0.0) 0.0 else 2 * precision * recall / (precision + recall)
        return Score(precision, recall, f1)
    }
}
