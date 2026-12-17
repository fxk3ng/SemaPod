/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Band-limited sample-rate conversion for Opus clips (S5-14; Opus runs at 48 kHz, most podcasts at 44.1 kHz).
 *
 * Windowed sinc (Kaiser, β = [BETA]), [ZEROS] zero crossings each side, cutoff at [ROLLOFF] × the lower Nyquist
 * frequency. The kernel is tabulated at [PHASES] steps per input sample and linearly interpolated between them.
 * Output positions are exact rationals (n × inRate / outRate), so the rate never drifts over an hour. Upsampling
 * 44.1 → 48 kHz this is 73 taps: passband to about 19 kHz, stopband from 22.05 kHz where the images begin, about
 * 80 dB down (Kaiser's estimate; the tests check 60 dB at 23.1 kHz). A first design with 16 zero crossings left
 * that image at -31 dB: too short a kernel for a 3 kHz transition band.
 *
 * Interleaved float samples in, interleaved out; [process] as often as needed, then [flush] once.
 */
class Resampler(private val inRate: Int, private val outRate: Int, private val channels: Int) {
    private val cutoff = ROLLOFF * 0.5 * minOf(1.0, outRate.toDouble() / inRate)
    private val scale = 2 * cutoff
    private val half = ZEROS / (2 * cutoff)
    private val table = FloatArray((half * PHASES).toInt() + 2) { i -> kernel(i.toDouble() / PHASES).toFloat() }

    /** Taps either side of an output's centre, on the input axis. */
    private val reach = half.toInt() + 1

    /**
     * Exact weights per output phase when the rate ratio has few phases (44.1 → 48 kHz: 160): every output is then a
     * plain dot product, no interpolation (S5-14 on the Pixel: 0.7 s per second of audio before, in a debug build).
     */
    private val phases = (outRate / gcd(inRate, outRate)).takeIf { it <= MAX_EXACT_PHASES }
    private val exact: FloatArray? = phases?.let { count ->
        val width = 2 * reach + 1
        FloatArray(count * width) { k ->
            val phase = k / width
            val d = k % width - reach
            // Output n sits frac = (n * inRate mod outRate) / outRate past an input sample; that is phase / count.
            val frac = phase.toDouble() / count
            kernel(kotlin.math.abs(d - frac)).toFloat()
        }
    }

    /** Input kept for kernels still to be computed: frames [bufStart] until [bufStart] + [bufFrames]. */
    private var buf = FloatArray(INITIAL * channels)
    private var bufStart = 0L
    private var bufFrames = 0
    private var inFrames = 0L
    private var produced = 0L

    /** The first [frames] frames of [input] (interleaved); returns the output that is complete so far. */
    fun process(input: FloatArray, frames: Int = input.size / channels): FloatArray {
        append(input, frames)
        inFrames += frames
        return run(limit = Long.MAX_VALUE, until = inFrames)
    }

    /** Everything still pending, padded with silence: out has round(in × outRate / inRate) frames in total. */
    fun flush(): FloatArray {
        val total = (inFrames * outRate + inRate / 2) / inRate
        append(FloatArray((half.toInt() + 2) * channels), half.toInt() + 2)
        return run(limit = total, until = inFrames + half.toInt() + 2)
    }

    private fun run(limit: Long, until: Long): FloatArray {
        val out = FloatArrayBuilder()
        while (produced < limit) {
            // Centre of output frame n on the input axis: n * inRate / outRate, as integer + fraction.
            val num = produced * inRate
            val centre = num / outRate
            val frac = (num % outRate).toDouble() / outRate
            val hi = centre + reach
            if (hi >= until) break
            val lo = centre - reach
            for (c in 0 until channels) out.add(sum(lo, hi, centre, frac, c))
            produced++
        }
        trim((produced * inRate / outRate) - half.toLong() - 1)
        return out.toArray()
    }

    private fun sum(lo: Long, hi: Long, centre: Long, frac: Double, c: Int): Float {
        val w = exact
        return if (w != null) dot(w, centre, c) else interpolated(lo, hi, centre, frac, c)
    }

    /** Output [produced]'s sample of channel [c] from the exact weights of its phase. */
    private fun dot(w: FloatArray, centre: Long, c: Int): Float {
        val width = 2 * reach + 1
        val base = (produced * inRate % outRate / (outRate / phases!!)).toInt() * width
        var acc = 0f
        val first = centre - reach
        val from = maxOf(0L, bufStart - first).toInt()
        val to = minOf(width.toLong(), bufStart + bufFrames - first).toInt()
        var at = ((first + from - bufStart).toInt()) * channels + c
        for (j in from until to) {
            acc += w[base + j] * buf[at]
            at += channels
        }
        return acc
    }

    private fun interpolated(lo: Long, hi: Long, centre: Long, frac: Double, c: Int): Float {
        var acc = 0.0
        for (i in maxOf(lo, bufStart)..minOf(hi, bufStart + bufFrames - 1)) {
            val x = kotlin.math.abs(i - centre - frac)
            if (x >= half) continue
            val p = x * PHASES
            val k = p.toInt()
            val w = table[k] + (table[k + 1] - table[k]) * (p - k).toFloat()
            acc += w * buf[((i - bufStart).toInt()) * channels + c]
        }
        return acc.toFloat()
    }

    private fun append(input: FloatArray, frames: Int) {
        val need = (bufFrames + frames) * channels
        if (need > buf.size) buf = buf.copyOf(maxOf(need, buf.size * 2))
        input.copyInto(buf, bufFrames * channels, 0, frames * channels)
        bufFrames += frames
    }

    /** Drops input before frame [keepFrom]: no kernel reaches back that far any more. */
    private fun trim(keepFrom: Long) {
        val drop = (keepFrom - bufStart).coerceIn(0, bufFrames.toLong()).toInt()
        if (drop == 0) return
        buf.copyInto(buf, 0, drop * channels, bufFrames * channels)
        bufFrames -= drop
        bufStart += drop
    }

    /** The windowed sinc at [x] input samples from the centre, scaled for unity DC gain. */
    private fun kernel(x: Double): Double {
        if (x >= half) return 0.0
        val t = 2 * cutoff * x
        val sinc = if (t == 0.0) 1.0 else sin(PI * t) / (PI * t)
        val r = x / half
        return scale * sinc * besselI0(BETA * sqrt(1 - r * r)) / besselI0(BETA)
    }

    private class FloatArrayBuilder {
        private var a = FloatArray(INITIAL)
        private var n = 0

        fun add(v: Float) {
            if (n == a.size) a = a.copyOf(a.size * 2)
            a[n++] = v
        }

        fun toArray() = a.copyOf(n)
    }

    companion object {
        const val ZEROS = 34
        const val PHASES = 512
        const val BETA = 8.0
        const val ROLLOFF = 0.93
        private const val INITIAL = 4096
        private const val EPSILON = 1e-12
        private const val MAX_EXACT_PHASES = 4096

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        /** The modified Bessel function of the first kind, order 0 (power series; converges fast for β ≤ 10). */
        fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > EPSILON * sum) {
                val f = x / (2 * k)
                term *= f * f
                sum += term
                k++
            }
            return sum
        }
    }
}
