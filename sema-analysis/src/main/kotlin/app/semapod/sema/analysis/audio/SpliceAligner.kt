/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import kotlin.math.sqrt

/**
 * Where a resumed decode joins the PCM already on disk (S2-04d). After a seek, the extractor's reported time is
 * not sample-accurate (VBR MP3 seeks by table; the decoder needs a few frames to settle after a jump). So the
 * resumed output ("probe") is matched against the last stored second ("reference") by normalised
 * cross-correlation: coarse on a 4:1 box-decimated copy, then exact at full rate around the best coarse lag.
 */
object SpliceAligner {
    /** Below this the reference is too quiet to align on (≈ −50 dBFS RMS). */
    const val MIN_RMS = 0.003f

    /** Minimum normalised correlation at full rate; a fresh resampler phase and dither keep it below 1. */
    const val MIN_CORRELATION = 0.8

    private const val DECIMATE = 4
    private const val REFINE = 2 * DECIMATE

    /** The index in [probe] where [reference] starts, or null when it isn't found with confidence. */
    fun find(reference: FloatArray, probe: FloatArray): Int? {
        if (reference.isEmpty() || probe.size < reference.size || rms(reference) < MIN_RMS) return null
        val r = decimate(reference)
        val p = decimate(probe)
        val coarse = (0..p.size - r.size).maxByOrNull { correlation(r, p, it) } ?: 0
        val around = (coarse * DECIMATE - REFINE).coerceAtLeast(
            0,
        )..(coarse * DECIMATE + REFINE).coerceAtMost(probe.size - reference.size)
        return around.maxByOrNull { correlation(reference, probe, it) }
            ?.takeIf { correlation(reference, probe, it) >= MIN_CORRELATION }
    }

    fun rms(x: FloatArray): Float = if (x.isEmpty()) 0f else sqrt(x.sumOf { it.toDouble() * it } / x.size).toFloat()

    private fun decimate(x: FloatArray) = FloatArray(x.size / DECIMATE) { i ->
        var s = 0f
        for (k in 0 until DECIMATE) s += x[i * DECIMATE + k]
        s / DECIMATE
    }

    private fun correlation(r: FloatArray, p: FloatArray, lag: Int): Double {
        var rp = 0.0
        var rr = 0.0
        var pp = 0.0
        for (i in r.indices) {
            val a = r[i].toDouble()
            val b = p[lag + i].toDouble()
            rp += a * b
            rr += a * a
            pp += b * b
        }
        return if (rr == 0.0 || pp == 0.0) 0.0 else rp / sqrt(rr * pp)
    }
}
