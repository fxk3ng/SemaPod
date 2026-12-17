/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled.eval

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A speaker turn in seconds. */
data class Turn(val startS: Double, val endS: Double, val speaker: String) {
    val durationS: Double get() = endS - startS
}

object Rttm {
    // RTTM: SPEAKER <file> <chan> <onset> <dur> <NA> <NA> <speaker> <NA> <NA>
    private const val FIELD_ONSET = 3
    private const val FIELD_DURATION = 4
    private const val FIELD_SPEAKER = 7

    /** Parses NIST RTTM SPEAKER lines: SPEAKER <file> <chan> <onset> <dur> <NA> <NA> <speaker> ... */
    fun parse(text: String): List<Turn> = text.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("SPEAKER") }
        .map { it.split(Regex("\\s+")) }
        .filter { it.size > FIELD_SPEAKER }
        .map { f ->
            val onset = f[FIELD_ONSET].toDouble()
            Turn(onset, onset + f[FIELD_DURATION].toDouble(), f[FIELD_SPEAKER])
        }
        .toList()

    fun crop(turns: List<Turn>, maxS: Double): List<Turn> = turns
        .filter { it.startS < maxS }
        .map { if (it.endS > maxS) it.copy(endS = maxS) else it }
}

/**
 * Diarization error rate, NIST md-eval style, frame-based.
 *
 * - Scored time = all reference speaker time (overlap counts once per active speaker), outside the
 *   no-score collar of ±[collarS] around every reference turn boundary.
 * - Per frame with R reference and H hypothesis speakers, C of them correctly mapped:
 *   miss = max(0, R − H), false alarm = max(0, H − R), confusion = min(R, H) − C.
 * - The reference↔hypothesis speaker mapping maximizes total overlapping time (Hungarian).
 * DER = (miss + FA + confusion) / scored reference speaker time.
 */
data class DerResult(
    val missS: Double,
    val falseAlarmS: Double,
    val confusionS: Double,
    val scoredS: Double,
    val refSpeakers: Int,
    val hypSpeakers: Int,
) {
    val der: Double get() = if (scoredS == 0.0) 0.0 else (missS + falseAlarmS + confusionS) / scoredS

    companion object {
        // Frame-based scoring kept in one place so it reads like the NIST definition.
        @Suppress("CyclomaticComplexMethod")
        fun compute(
            reference: List<Turn>,
            hypothesis: List<Turn>,
            collarS: Double = 0.25,
            frameS: Double = 0.01,
        ): DerResult {
            val refIds = reference.map { it.speaker }.distinct()
            val hypIds = hypothesis.map { it.speaker }.distinct()
            val end = max(reference.maxOfOrNull { it.endS } ?: 0.0, hypothesis.maxOfOrNull { it.endS } ?: 0.0)
            val frames = (end / frameS).roundToInt() + 1
            val ref = activity(reference, refIds, frames, frameS)
            val hyp = activity(hypothesis, hypIds, frames, frameS)
            val scored = scoredMask(reference, frames, frameS, collarS)

            // Overlap matrix (in frames) on scored frames → best mapping.
            val overlap =
                Array(refIds.size) { r ->
                    DoubleArray(hypIds.size) { h -> countBoth(ref[r], hyp[h], scored).toDouble() }
                }
            val maxOverlap = overlap.maxOfOrNull { row -> row.maxOrNull() ?: 0.0 } ?: 0.0
            val mapping = Hungarian.solve(
                Array(refIds.size) { r ->
                    DoubleArray(hypIds.size) { h ->
                        maxOverlap -
                            overlap[r][h]
                    }
                },
            )

            var miss = 0L
            var fa = 0L
            var conf = 0L
            var total = 0L
            for (f in 0 until frames) {
                if (!scored[f]) continue
                var r = 0
                var h = 0
                var correct = 0
                for (i in refIds.indices) if (ref[i][f]) r++
                for (j in hypIds.indices) if (hyp[j][f]) h++
                for (i in refIds.indices) {
                    val mj = mapping[i]
                    if (mj >= 0 && ref[i][f] && hyp[mj][f]) correct++
                }
                total += r
                miss += max(0, r - h)
                fa += max(0, h - r)
                conf += min(r, h) - correct
            }
            return DerResult(miss * frameS, fa * frameS, conf * frameS, total * frameS, refIds.size, hypIds.size)
        }

        private fun activity(turns: List<Turn>, ids: List<String>, frames: Int, frameS: Double): Array<BooleanArray> {
            val index = ids.withIndex().associate { it.value to it.index }
            val act = Array(ids.size) { BooleanArray(frames) }
            for (t in turns) {
                val a = (t.startS / frameS).roundToInt().coerceIn(0, frames)
                val b = (t.endS / frameS).roundToInt().coerceIn(0, frames)
                val row = act[index.getValue(t.speaker)]
                for (f in a until b) row[f] = true
            }
            return act
        }

        private fun scoredMask(reference: List<Turn>, frames: Int, frameS: Double, collarS: Double): BooleanArray {
            val mask = BooleanArray(frames) { true }
            if (collarS <= 0.0) return mask
            for (t in reference) {
                for (edge in doubleArrayOf(t.startS, t.endS)) {
                    val a = ((edge - collarS) / frameS).roundToInt().coerceIn(0, frames)
                    val b = ((edge + collarS) / frameS).roundToInt().coerceIn(0, frames)
                    for (f in a until b) mask[f] = false
                }
            }
            return mask
        }

        private fun countBoth(a: BooleanArray, b: BooleanArray, mask: BooleanArray): Int {
            var n = 0
            for (f in a.indices) if (mask[f] && a[f] && b[f]) n++
            return n
        }
    }
}
