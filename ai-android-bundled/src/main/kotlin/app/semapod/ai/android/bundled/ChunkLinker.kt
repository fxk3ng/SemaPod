/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import kotlin.math.sqrt

/** A speaker the diarizer found in one chunk: the voice embedding of their longest turns there, L2-normalised. */
class LocalSpeaker(val chunk: Int, val label: Int, val embedding: FloatArray, val speechMs: Long)

/** The linking's knobs ([ChunkLinker]); the defaults are what ADR-024 measured. */
data class LinkTuning(
    /** Same voice across pieces, judged on minutes of speech each (CAM++). */
    val minSimilarity: Float = 0.5f,
    /** Two speakers of one piece that sound at least this alike are one voice the diarizer split. */
    val sameVoice: Float = 0.75f,
    /** Speakers with less speech in their piece have too thin a voice to stand alone: they join the closest. */
    val minOwnMs: Long = 15_000,
)

/**
 * S3-03a (ADR-024): the speakers of an episode diarized in pieces, linked across pieces by voice.
 * 1. Speakers of one piece that sound the same ([LinkTuning.sameVoice]) become one: the diarizer splits finely on
 *    purpose, because two people it takes for one can't be told apart any more (S5-59).
 * 2. Average-linkage clustering on cosine similarity of those with enough speech ([LinkTuning.minOwnMs]): the two
 *    most similar groups merge while they reach [LinkTuning.minSimilarity]. Two of one piece never merge (the
 *    diarizer told them apart, hearing both). With a known speaker count, merging goes on down to [FLOOR] while
 *    there are more groups than speakers. Then [refined].
 * 3. The short speakers join the group they sound most like (from [FLOOR]); else they stay apart.
 */
object ChunkLinker {
    val DEFAULT = LinkTuning()

    /** Never merge below this, even to reach a known speaker count. */
    const val FLOOR = 0.25f

    /** The episode-wide speaker of each of [speakers], numbered by first appearance (piece order). */
    fun link(speakers: List<LocalSpeaker>, expected: Int? = null, tuning: LinkTuning = DEFAULT): IntArray {
        if (speakers.isEmpty()) return IntArray(0)
        val roots = units(speakers, tuning)
        val order = roots.distinct()
        val unitOf = IntArray(roots.size) { order.indexOf(roots[it]) }
        val units = unitOf.indices.groupBy { unitOf[it] }.toSortedMap().values.map { members ->
            val first = speakers[members.first()]
            LocalSpeaker(first.chunk, first.label, voice(speakers, members), members.sumOf { speakers[it].speechMs })
        }
        val main = units.indices.filter { units[it].speechMs >= tuning.minOwnMs }.ifEmpty { units.indices.toList() }
        val mainLabels = clustered(main.map { units[it] }, expected, tuning.minSimilarity)
        val unitLabels = IntArray(units.size) { -1 }
        main.forEachIndexed { i, u -> unitLabels[u] = mainLabels[i] }
        var next = (mainLabels.maxOrNull() ?: -1) + 1
        val voices = main.indices.groupBy { mainLabels[it] }.mapValues { (_, m) -> voice(units, m.map { main[it] }) }
        for (u in units.indices.filter { unitLabels[it] < 0 }) {
            val best = voices.maxByOrNull { (_, v) -> dot(units[u].embedding, v) }
            unitLabels[u] = best?.takeIf { dot(units[u].embedding, it.value) >= FLOOR }?.key ?: next++
        }
        return numbered(speakers, IntArray(speakers.size) { unitLabels[unitOf[it]] })
    }

    /**
     * Each speaker's unit: of those of one piece with enough speech for a clear voice ([LinkTuning.minOwnMs]), the two
     * most alike groups become one while they are at least [LinkTuning.sameVoice] alike on average (S5-59).
     */
    private fun units(speakers: List<LocalSpeaker>, tuning: LinkTuning): IntArray {
        val unitOf = IntArray(speakers.size) { it }
        val clear = speakers.indices.filter { speakers[it].speechMs >= tuning.minOwnMs }
            .ifEmpty { speakers.indices.toList() }
        for (members in clear.groupBy { speakers[it].chunk }.values) {
            val groups = members.map { listOf(it) }.toMutableList()
            while (groups.size > 1) {
                val pairs = groups.indices.flatMap { a -> (a + 1 until groups.size).map { b -> a to b } }
                val (a, b) = pairs.maxBy { (a, b) -> alike(speakers, groups[a], groups[b]) }
                if (alike(speakers, groups[a], groups[b]) < tuning.sameVoice) break
                groups[a] += groups.removeAt(b)
            }
            groups.forEach { g -> g.forEach { unitOf[it] = g.first() } }
        }
        return unitOf
    }

    /** The average similarity of the voices of [a] and [b]. */
    private fun alike(speakers: List<LocalSpeaker>, a: List<Int>, b: List<Int>): Float =
        a.sumOf { i -> b.sumOf { j -> dot(speakers[i].embedding, speakers[j].embedding).toDouble() } }.toFloat() /
            (a.size * b.size)

    private fun clustered(speakers: List<LocalSpeaker>, expected: Int?, minSimilarity: Float): IntArray {
        val n = speakers.size
        val sim = Array(n) { i -> FloatArray(n) { j -> dot(speakers[i].embedding, speakers[j].embedding) } }
        val groups = speakers.indices.map { mutableListOf(it) }.toMutableList()
        fun merges(s: Float) = s >= minSimilarity || (expected != null && groups.size > expected && s >= FLOOR)
        var next = best(groups, speakers, sim)
        while (next != null && merges(next.third)) {
            groups[next.first].addAll(groups[next.second])
            groups.removeAt(next.second)
            next = best(groups, speakers, sim)
        }
        val first = IntArray(n).also { out -> groups.forEachIndexed { k, g -> g.forEach { out[it] = k } } }
        return refined(speakers, first)
    }

    /**
     * Undoes early merges of the greedy pass: each chunk's speakers go to the episode's speakers (their speech-weighted
     * voices) they fit best together, one each, until nothing moves ([ROUNDS] at most). A chunk with more speakers or
     * the episode with more voices than [MAX_SEARCH] keeps the greedy result.
     */
    private fun refined(speakers: List<LocalSpeaker>, labels: IntArray): IntArray {
        var current = labels
        repeat(ROUNDS) {
            val groups = current.indices.groupBy { current[it] }
            val ids = groups.keys.toList()
            val voices = ids.map { voice(speakers, groups.getValue(it)) }
            val next = current.copyOf()
            speakers.indices.groupBy { speakers[it].chunk }.values.forEach { members ->
                if (members.size <= MAX_SEARCH && ids.size <= MAX_SEARCH) {
                    val choice = bestAssignment(members.map { m -> voices.map { dot(speakers[m].embedding, it) } })
                    members.forEachIndexed { i, m -> next[m] = ids[choice[i]] }
                }
            }
            if (next.contentEquals(current)) return current
            current = next
        }
        return current
    }

    /** For each row of [sim] (a chunk's speaker), a distinct column (an episode speaker) with the largest total. */
    private fun bestAssignment(sim: List<List<Float>>): IntArray {
        val best = IntArray(sim.size)
        var bestScore = Float.NEGATIVE_INFINITY
        val pick = IntArray(sim.size)
        val used = BooleanArray(sim.first().size)
        fun search(row: Int, score: Float) {
            if (row == sim.size) {
                if (score > bestScore) {
                    bestScore = score
                    pick.copyInto(best)
                }
                return
            }
            for (c in used.indices) {
                if (used[c]) continue
                used[c] = true
                pick[row] = c
                search(row + 1, score + sim[row][c])
                used[c] = false
            }
        }
        search(0, 0f)
        return best
    }

    /**
     * [durationMs] in equal pieces of at most [maxMs] (start to end, as `start..end`): a 21-min episode goes in three
     * 7-min pieces, not 10 + 10 + 1, whose last minute would give its speakers thin voices to link by.
     */
    fun pieces(durationMs: Long, maxMs: Long): List<LongRange> {
        if (durationMs <= 0) return emptyList()
        val n = (durationMs + maxMs - 1) / maxMs
        val len = (durationMs + n - 1) / n
        return (0 until n).map { k -> k * len..minOf(durationMs, (k + 1) * len) }
    }

    /** Episode speakers numbered 0, 1, … by first appearance (chunk, then label). */
    private fun numbered(speakers: List<LocalSpeaker>, labels: IntArray): IntArray {
        val order = labels.indices.groupBy { labels[it] }.values
            .sortedBy { g -> g.minOf { speakers[it].chunk * LABELS + speakers[it].label } }
        val out = IntArray(labels.size)
        order.forEachIndexed { k, g -> g.forEach { out[it] = k } }
        return out
    }

    /** The speech-weighted mean embedding of the [members], L2-normalised: the speaker's voice for the episode. */
    fun voice(speakers: List<LocalSpeaker>, members: List<Int>): FloatArray {
        val dim = speakers[members.first()].embedding.size
        val sum = FloatArray(dim)
        members.forEach { m ->
            val w = speakers[m].speechMs.toFloat()
            speakers[m].embedding.forEachIndexed { d, v -> sum[d] += w * v }
        }
        return normalised(sum)
    }

    fun normalised(v: FloatArray): FloatArray {
        val norm = sqrt(v.sumOf { it.toDouble() * it }).toFloat()
        return if (norm == 0f) v else FloatArray(v.size) { v[it] / norm }
    }

    /** The most similar pair of groups that may merge (no chunk in common), with their average similarity. */
    private fun best(
        groups: List<List<Int>>,
        speakers: List<LocalSpeaker>,
        sim: Array<FloatArray>,
    ): Triple<Int, Int, Float>? {
        var best: Triple<Int, Int, Float>? = null
        for (a in groups.indices) {
            for (b in a + 1 until groups.size) {
                val chunksA = groups[a].map { speakers[it].chunk }.toSet()
                if (groups[b].any { speakers[it].chunk in chunksA }) continue
                val s = groups[a].sumOf { i -> groups[b].sumOf { j -> sim[i][j].toDouble() } }.toFloat() /
                    (groups[a].size * groups[b].size)
                if (best == null || s > best.third) best = Triple(a, b, s)
            }
        }
        return best
    }

    private const val LABELS = 1_000
    private const val ROUNDS = 5
    private const val MAX_SEARCH = 8
}

private fun dot(a: FloatArray, b: FloatArray): Float {
    var s = 0f
    for (i in a.indices) s += a[i] * b[i]
    return s
}
