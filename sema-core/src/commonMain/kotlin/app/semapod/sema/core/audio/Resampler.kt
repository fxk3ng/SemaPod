/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming arbitrary-ratio resampler: band-limited interpolation with a Kaiser-windowed sinc (PLAN S2-04:
 * episode audio → 16 kHz mono for the AI stages).
 *
 * Design, for output rate fo and input rate fi:
 * - Cutoff fc = [CUTOFF_RATIO] · min(fi, fo)/2 (7.5 kHz for 16 kHz output): the −6 dB point of the windowed
 *   sinc, centred in a transition band of width Δf = [TRANSITION_RATIO] · min(fi, fo)/2 (1 kHz). So the passband
 *   is flat to 7 kHz and the stopband starts at the output Nyquist (8 kHz); input content at 8–9 kHz folds only into
 *   the 7–8 kHz transition band, never into the passband.
 * - Kaiser β for [STOPBAND_DB] attenuation: β = 0.1102 (A − 8.7) (Kaiser 1974).
 *   Taps N = (A − 7.95) / (2.285 · 2π Δf/fi), about 241 input samples at 48 kHz.
 *   Measured at 48 → 16 kHz: passband within ±0.0005 dB to 7 kHz, −6.02 dB at 7.5 kHz, ≥ 84 dB down from 8.25 kHz.
 * - The kernel is centred on each output instant (look-ahead of N/2 input samples), so the group delay is zero:
 *   output sample n is exactly input time n · fi/fo. Word timestamps computed on 16 kHz audio stay correct.
 * - Polyphase: for a rational ratio fi/fo = M/L in lowest terms, output instants fall on only L fractional input
 *   positions, so the exact kernel is precomputed once per phase (44.1 → 16 kHz: L = 160; 48 → 16 kHz: L = 1) and
 *   each output sample is a plain dot product. Ratios that would need more than [MAX_POLY_TAPS] coefficients fall
 *   back to a kernel tabulated at [PHASES] points per input sample and linearly interpolated; the table error is
 *   far below the stopband level.
 *
 * Equal rates pass through unchanged. Not thread-safe; one instance per stream.
 */
class Resampler(private val inRate: Int, private val outRate: Int) {
    init {
        require(inRate > 0 && outRate > 0) { "rates must be positive" }
    }

    private val passthrough = inRate == outRate
    private val step = inRate.toDouble() / outRate // input samples per output sample
    private val fc = CUTOFF_RATIO * minOf(inRate, outRate) / 2.0 / inRate // cutoff, cycles per input sample
    private val transition = TRANSITION_RATIO * minOf(inRate, outRate) / 2.0 / inRate
    private val halfWidth = ceil((STOPBAND_DB - KAISER_N_OFFSET) / (KAISER_N_SLOPE * 2 * PI * transition) / 2).toInt()
    private val beta = KAISER_BETA_SLOPE * (STOPBAND_DB - KAISER_BETA_OFFSET)
    private val i0Beta = besselI0(beta)
    private val table = buildKernel()
    private val taps = 2 * halfWidth + 1
    private val gcd = gcd(inRate, outRate)
    private val phaseCount = outRate / gcd // L
    private val inPerPhase = (inRate / gcd).toLong() // M

    /** poly[p][j]: weight of input sample base − halfWidth + j for an output at base + p/L. Null if too large. */
    private val poly: Array<FloatArray>? = if (phaseCount.toLong() * taps <= MAX_POLY_TAPS) {
        Array(phaseCount) { p ->
            FloatArray(taps) { j -> windowedSinc(p.toDouble() / phaseCount + halfWidth - j).toFloat() }
        }
    } else {
        null
    }

    // Input history: samples [bufferStart, bufferStart + filled) of the input stream.
    private var buffer = FloatArray(0)
    private var filled = 0
    private var bufferStart = 0L
    private var nextOut = 0L // index of the next output sample
    private var inputEnded = false

    /** Feeds input; returns the output samples that are fully determined so far. */
    fun process(input: FloatArray): FloatArray {
        if (passthrough) return input.copyOf()
        append(input)
        return drain(complete = false)
    }

    /** Ends the stream: emits the tail (the missing look-ahead is treated as silence). */
    fun flush(): FloatArray {
        if (passthrough) return FloatArray(0)
        inputEnded = true
        return drain(complete = true)
    }

    private fun drain(complete: Boolean): FloatArray {
        val totalIn = bufferStart + filled
        // The whole stream yields ceil(totalIn · fo/fi) samples (exact integer arithmetic, no float drift);
        // before the end, only those whose look-ahead is already buffered.
        val lastOut = if (complete) {
            (totalIn * outRate + inRate - 1) / inRate - 1
        } else {
            floor((totalIn - 1 - halfWidth) / step).toLong()
        }
        if (lastOut < nextOut) return FloatArray(0)
        val out = FloatArray((lastOut - nextOut + 1).toInt())
        for (i in out.indices) out[i] = sampleOut(nextOut + i)
        nextOut = lastOut + 1
        discardBefore(nextOut * inPerPhase / phaseCount - halfWidth)
        return out
    }

    /** Output sample [n], at input time n · M/L. */
    private fun sampleOut(n: Long): Float {
        val weights = poly ?: return sampleAt(n * step)
        val num = n * inPerPhase
        val w = weights[(num % phaseCount).toInt()]
        val start = num / phaseCount - halfWidth - bufferStart
        // At the stream's start or end part of the kernel lies on silence.
        return if (start < 0 ||
            start + taps > filled
        ) {
            edgeDot(buffer, filled, start, w)
        } else {
            dot(buffer, start.toInt(), w)
        }
    }

    private fun sampleAt(t: Double): Float {
        val first = ceil(t - halfWidth).toLong()
        val last = floor(t + halfWidth).toLong()
        var acc = 0.0
        for (k in first..last) {
            val idx = k - bufferStart
            if (idx < 0 || idx >= filled) continue // before the stream start or past its end: silence
            acc += buffer[idx.toInt()] * kernel(t - k)
        }
        return acc.toFloat()
    }

    /** Linearly interpolated table lookup of the windowed sinc at offset [x] input samples. */
    private fun kernel(x: Double): Double {
        val pos = abs(x) * PHASES
        val i = pos.toInt()
        if (i >= table.size - 1) return 0.0
        val frac = pos - i
        return table[i] + (table[i + 1] - table[i]) * frac
    }

    private fun buildKernel(): DoubleArray = DoubleArray(halfWidth * PHASES + 2) { j ->
        windowedSinc(j.toDouble() / PHASES)
    }

    /** The Kaiser-windowed sinc at [x] input samples from the centre; 0 beyond [halfWidth]. */
    private fun windowedSinc(x: Double): Double {
        val ax = abs(x)
        if (ax > halfWidth) return 0.0
        val r = ax / halfWidth
        val window = besselI0(beta * sqrt(1 - r * r)) / i0Beta
        val arg = 2 * fc * ax
        val sinc = if (arg == 0.0) 1.0 else sin(PI * arg) / (PI * arg)
        return 2 * fc * sinc * window
    }

    private fun append(input: FloatArray) {
        check(!inputEnded) { "process() after flush()" }
        if (filled + input.size >
            buffer.size
        ) {
            buffer = buffer.copyOf(maxOf(buffer.size * 2, filled + input.size, MIN_BUFFER))
        }
        input.copyInto(buffer, filled)
        filled += input.size
    }

    private fun discardBefore(index: Long) {
        val drop = (index - bufferStart).coerceIn(0, filled.toLong()).toInt()
        if (drop == 0) return
        buffer.copyInto(buffer, 0, drop, filled)
        filled -= drop
        bufferStart += drop
    }

    companion object {
        const val CUTOFF_RATIO = 0.9375 // 7.5 kHz of 8 kHz
        const val TRANSITION_RATIO = 0.125 // 1 kHz of 8 kHz
        const val STOPBAND_DB = 80.0
        const val PHASES = 512
        private const val KAISER_BETA_SLOPE = 0.1102
        private const val KAISER_BETA_OFFSET = 8.7
        private const val KAISER_N_OFFSET = 7.95
        private const val KAISER_N_SLOPE = 2.285
        private const val MIN_BUFFER = 4096

        /** Most polyphase coefficients kept (4 MB of floats); beyond, the interpolated table is used. */
        private const val MAX_POLY_TAPS = 1_000_000L

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        private const val BESSEL_TERMS = 40
        private const val SERIES_EPSILON = 1e-17

        /** Zeroth-order modified Bessel function of the first kind, by its power series (converges fast for β ≤ 10). */
        internal fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val q = x * x / 4
            for (k in 1..BESSEL_TERMS) {
                term *= q / (k.toDouble() * k)
                sum += term
                if (term < sum * SERIES_EPSILON) break
            }
            return sum
        }
    }
}

/** Σ x[from + j] · w[j] with four independent sums, so the adds don't wait on each other. */
@Suppress("MagicNumber") // the unrolled offsets
private fun dot(x: FloatArray, from: Int, w: FloatArray): Float {
    var a0 = 0f
    var a1 = 0f
    var a2 = 0f
    var a3 = 0f
    var j = 0
    val quads = w.size - w.size % 4
    while (j < quads) {
        a0 += x[from + j] * w[j]
        a1 += x[from + j + 1] * w[j + 1]
        a2 += x[from + j + 2] * w[j + 2]
        a3 += x[from + j + 3] * w[j + 3]
        j += 4
    }
    while (j < w.size) {
        a0 += x[from + j] * w[j]
        j++
    }
    return (a0 + a1) + (a2 + a3)
}

/** As [dot], counting samples outside x[0, filled) as silence. */
private fun edgeDot(x: FloatArray, filled: Int, from: Long, w: FloatArray): Float {
    var acc = 0f
    for (j in w.indices) {
        val idx = from + j
        if (idx >= 0 && idx < filled) acc += x[idx.toInt()] * w[j]
    }
    return acc
}

/** Interleaved frames → mono by averaging the channels (keeps a mono source's level; no pan law). */
object Downmix {
    fun toMono(interleaved: FloatArray, channels: Int): FloatArray {
        require(channels > 0 && interleaved.size % channels == 0) { "not whole frames" }
        if (channels == 1) return interleaved.copyOf()
        val frames = interleaved.size / channels
        val scale = 1f / channels
        return FloatArray(frames) { f ->
            var acc = 0f
            for (c in 0 until channels) acc += interleaved[f * channels + c]
            acc * scale
        }
    }
}

/**
 * Float → 16-bit PCM with TPDF dither (difference of two uniform variates, ±1 LSB peak): the quantisation error
 * becomes signal-independent white noise at ≈ −96 dBFS + 4.8 dB, instead of distortion correlated with quiet
 * passages. Deterministic for a given [seed], so re-decoding gives identical PCM (and identical analysis).
 */
class Ditherer(seed: Long = 0x5EAD_0D17L) {
    private var state = seed

    fun toPcm16(samples: FloatArray): ShortArray = ShortArray(samples.size) { i ->
        val dither = nextUniform() - nextUniform() // triangular on (−1, 1) LSB
        val v = samples[i] * FULL_SCALE + dither
        v.coerceIn(MIN_PCM, MAX_PCM).let { kotlin.math.round(it).toInt().toShort() }
    }

    /** Uniform on [0, 1) from a 64-bit LCG (Knuth MMIX constants); plenty for dither. */
    private fun nextUniform(): Float {
        state = state * LCG_MUL + LCG_ADD
        return ((state ushr LCG_SHIFT).toFloat()) / LCG_RANGE
    }

    private companion object {
        const val FULL_SCALE = 32_768f
        const val MIN_PCM = -32_768f
        const val MAX_PCM = 32_767f
        const val LCG_MUL = 6364136223846793005L
        const val LCG_ADD = 1442695040888963407L
        const val LCG_SHIFT = 40
        const val LCG_RANGE = 16_777_216f // 2^24
    }
}
