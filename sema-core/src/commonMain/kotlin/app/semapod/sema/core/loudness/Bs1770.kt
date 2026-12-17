/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/** Biquad coefficients with a0 normalised to 1: y[n] = b0·x[n] + b1·x[n−1] + b2·x[n−2] − a1·y[n−1] − a2·y[n−2]. */
data class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)

/**
 * K-weighting (ITU-R BS.1770-4, §2.1) at any sample rate. The recommendation tabulates the two biquads for 48 kHz
 * only. Here they come from their analog prototypes by the bilinear transform with pre-warping (K = tan(π·f0/fs)),
 * with prototype parameters that reproduce the 48 kHz table to 1e-14:
 * - stage 1, high shelf (head acoustics): f0 = 1681.97 Hz, +4.00 dB, Q = 0.7072;
 * - stage 2, high pass (RLB): f0 = 38.135 Hz, Q = 0.5003; its numerator stays (1, −2, 1) as in the table.
 */
object KWeighting {
    fun shelf(fs: Int): Biquad {
        val k = tan(PI * SHELF_F0 / fs)
        val vh = TEN.pow(SHELF_DB / DB_PER_DECADE)
        val vb = vh.pow(SHELF_VB_EXP)
        val a0 = 1 + k / SHELF_Q + k * k
        return Biquad(
            b0 = (vh + vb * k / SHELF_Q + k * k) / a0,
            b1 = 2 * (k * k - vh) / a0,
            b2 = (vh - vb * k / SHELF_Q + k * k) / a0,
            a1 = 2 * (k * k - 1) / a0,
            a2 = (1 - k / SHELF_Q + k * k) / a0,
        )
    }

    fun highPass(fs: Int): Biquad {
        val k = tan(PI * HP_F0 / fs)
        val a0 = 1 + k / HP_Q + k * k
        return Biquad(1.0, HP_B1, 1.0, a1 = 2 * (k * k - 1) / a0, a2 = (1 - k / HP_Q + k * k) / a0)
    }

    private const val SHELF_F0 = 1681.974450955533
    private const val SHELF_DB = 3.999843853973347
    private const val SHELF_Q = 0.7071752369554196
    private const val SHELF_VB_EXP = 0.4996667741545416
    private const val HP_F0 = 38.13547087602444
    private const val HP_Q = 0.5003270373238773
    private const val HP_B1 = -2.0
    private const val DB_PER_DECADE = 20.0
    private const val TEN = 10.0
}

/**
 * Loudness of mono PCM per BS.1770-4: K-weighted mean square in 100 ms steps ([subBlocks]); a gating block is four
 * consecutive steps (400 ms, 75 % overlap). Mono, so the channel weights don't apply.
 */
object Bs1770 {
    const val STEP_MS = 100
    const val STEPS_PER_BLOCK = 4
    const val ABSOLUTE_GATE_LUFS = -70.0
    const val RELATIVE_GATE_LU = -10.0
    private const val OFFSET = -0.691
    private const val MS_PER_S = 1_000
    private const val DB_PER_DECADE_POWER = 10.0
    private const val STATE = 4
    private const val X1 = 0
    private const val X2 = 1
    private const val Y1 = 2
    private const val Y2 = 3

    fun lufs(meanSquare: Double): Double = OFFSET + DB_PER_DECADE_POWER * log10(meanSquare)

    fun meanSquare(lufs: Double): Double = 10.0.pow((lufs - OFFSET) / DB_PER_DECADE_POWER)

    /** Running K-weighting filter over a long signal fed in pieces; emits the mean square of each 100 ms step. */
    class Meter(private val sampleRate: Int) {
        private val shelf = KWeighting.shelf(sampleRate)
        private val highPass = KWeighting.highPass(sampleRate)
        private val step = sampleRate * STEP_MS / MS_PER_S
        private val s = DoubleArray(STATE)
        private val h = DoubleArray(STATE)
        private var sum = 0.0
        private var n = 0
        private val steps = ArrayList<Double>()

        fun add(samples: FloatArray) {
            samples.forEach { x ->
                val y1 = run(shelf, x.toDouble(), s)
                val y2 = run(highPass, y1, h)
                sum += y2 * y2
                if (++n == step) {
                    steps += sum / step
                    sum = 0.0
                    n = 0
                }
            }
        }

        /** Mean square per complete 100 ms step so far; step i covers [i·100, (i+1)·100) ms. */
        fun subBlocks(): DoubleArray = steps.toDoubleArray()

        /** Direct form I; [z] = x1, x2, y1, y2. */
        private fun run(f: Biquad, x: Double, z: DoubleArray): Double {
            val y = f.b0 * x + f.b1 * z[X1] + f.b2 * z[X2] - f.a1 * z[Y1] - f.a2 * z[Y2]
            z[X2] = z[X1]
            z[X1] = x
            z[Y2] = z[Y1]
            z[Y1] = y
            return y
        }
    }

    /** Mean square of the 400 ms block starting at step [first]. */
    fun block(steps: DoubleArray, first: Int): Double =
        (first until first + STEPS_PER_BLOCK).sumOf { steps[it] } / STEPS_PER_BLOCK

    /** Gated integrated loudness of [blocks] (mean squares), or null when every block is below the gates. */
    fun integrated(blocks: List<Double>): Double? {
        val absolute = blocks.filter { lufs(it) > ABSOLUTE_GATE_LUFS }
        if (absolute.isEmpty()) return null
        val gate = lufs(absolute.average()) + RELATIVE_GATE_LU
        val relative = absolute.filter { lufs(it) > gate }
        return relative.takeIf { it.isNotEmpty() }?.let { lufs(it.average()) }
    }
}
