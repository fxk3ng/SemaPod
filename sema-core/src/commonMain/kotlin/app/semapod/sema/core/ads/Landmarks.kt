/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** Landmark hashes of a stretch of audio: [hashes] [i] was anchored at frame [frames] [i] (sorted; frames of 32 ms). */
class Prints(val hashes: IntArray, val frames: IntArray) {
    val size get() = hashes.size
}

/**
 * Audio fingerprints from spectral peak pairs (S3-01g, ADR-019), after Wang, "An Industrial-Strength Audio Search
 * Algorithm" (ISMIR 2003); our own implementation.
 *
 * - **Spectrogram:** 16 kHz mono, Hann window of [N] samples (64 ms), hop [HOP] (32 ms); log magnitude of bins
 *   1…[BINS] (15.6 Hz to 4 kHz, where speech and music carry their peaks and low-rate encodes keep them).
 * - **Peaks:** a bin that is the maximum of its ±[T_NB] frames × ±[F_NB] bins neighbourhood and lies more than
 *   [THRESHOLD] (natural log, ≈ 17 dB) above its frame's mean. Measured on Kettle: 7–8 peaks a second.
 * - **Hashes:** each peak pairs with the next [FAN] peaks 1…[DT_MAX] frames later and within ±[DF_MAX] bins:
 *   f1 (8 bits) · f2 − f1 (7 bits) · Δt (7 bits). About 26 hashes a second.
 *
 * A gain change, a different encoder or bit rate, and resampling keep the peaks; a different mix or recording of the
 * same script does not (Kettle's two odoo cuts don't match each other).
 */
object Landmarks {
    const val RATE = 16_000
    const val N = 1_024
    const val HOP = 512
    const val HOP_MS = HOP * 1_000L / RATE
    const val BINS = 256
    const val T_NB = 8
    const val F_NB = 12
    const val THRESHOLD = 2f
    const val FAN = 4
    const val DT_MAX = 40
    const val DF_MAX = 60
    private const val DF_BIAS = 64
    private const val F_SHIFT = 14
    private const val DF_SHIFT = 7
    private const val TINY = 1e-6f

    /** Anchors per piece: about a minute; the piece reads [T_NB] frames before and [DT_MAX] + [T_NB] after. */
    private const val PIECE = 2_048

    /** Frame [i] of [range] starts at range.startMs + i·[HOP_MS]; frames are whole, so the last one ends in range. */
    suspend fun of(
        audio: PcmSource,
        range: TimeRange = TimeRange(0, audio.durationMs),
        checkpoint: suspend (Float) -> Unit = {},
    ): Prints {
        require(audio.sampleRate == RATE) { "landmarks need $RATE Hz, got ${audio.sampleRate}" }
        val samples = (range.endMs - range.startMs) * RATE / MS_PER_S
        val frames = if (samples < N) 0 else ((samples - N) / HOP + 1).toInt()
        val hashes = IntList()
        val at = IntList()
        val spectra = Spectra()
        var c0 = 0
        while (c0 < frames) {
            checkpoint(c0.toFloat() / frames)
            val c1 = minOf(frames, c0 + PIECE)
            val first = maxOf(0, c0 - T_NB)
            val last = minOf(frames, c1 + DT_MAX + T_NB) // exclusive
            val x = audio.read(
                TimeRange(range.startMs + first * HOP_MS, range.startMs + (last - 1) * HOP_MS + N * MS_PER_S / RATE),
            )
            val s = Array(last - first) { spectra.row(x, it * HOP) }
            val peaks = peaks(s, first, frames, from = c0, until = minOf(frames, c1 + DT_MAX))
            pair(peaks, c0, c1, hashes, at)
            c0 = c1
        }
        return Prints(hashes.toArray(), at.toArray())
    }

    /** Peaks of frames [from]..[until) as (frame shl 8 or bin), frame then bin order; rows of [s] start at [first]. */
    private fun peaks(s: Array<FloatArray>, first: Int, frames: Int, from: Int, until: Int): IntArray {
        val rowMax = Array(s.size) { r -> slidingMax(s[r]) }
        val out = IntList()
        for (t in from until until) {
            val row = s[t - first]
            val thr = row.average().toFloat() + THRESHOLD
            for (f in 0 until BINS) {
                val v = row[f]
                if (v <= thr || v < rowMax[t - first][f]) continue
                var top = true
                for (u in maxOf(0, t - T_NB)..minOf(frames - 1, t + T_NB)) {
                    if (rowMax[u - first][f] > v) {
                        top = false
                        break
                    }
                }
                if (top) out.add((t shl FRAME_SHIFT) or f)
            }
        }
        return out.toArray()
    }

    /** Max over ±[F_NB] bins at each bin. */
    private fun slidingMax(row: FloatArray) = FloatArray(BINS) { f ->
        var m = Float.NEGATIVE_INFINITY
        for (g in maxOf(0, f - F_NB)..minOf(BINS - 1, f + F_NB)) if (row[g] > m) m = row[g]
        m
    }

    private fun pair(peaks: IntArray, c0: Int, c1: Int, hashes: IntList, at: IntList) {
        for (i in peaks.indices) {
            val t1 = peaks[i] ushr FRAME_SHIFT
            if (t1 !in c0 until c1) continue
            val f1 = peaks[i] and BIN_MASK
            var k = 0
            var j = i + 1
            while (j < peaks.size && k < FAN) {
                val t2 = peaks[j] ushr FRAME_SHIFT
                val dt = t2 - t1
                if (dt > DT_MAX) break
                val df = (peaks[j] and BIN_MASK) - f1
                if (dt >= 1 && abs(df) <= DF_MAX) {
                    hashes.add(hash(f1, df, dt))
                    at.add(t1)
                    k++
                }
                j++
            }
        }
    }

    fun hash(f1: Int, df: Int, dt: Int) = (f1 shl F_SHIFT) or ((df + DF_BIAS) shl DF_SHIFT) or dt

    /** A peak is (frame shl 8) or bin: [BINS] fits in 8 bits, frames up to 2^23 (74 hours) in the rest. */
    private const val FRAME_SHIFT = 8
    private const val BIN_MASK = 0xFF
    private const val MS_PER_S = 1_000L

    /** Hann-windowed log-magnitude spectra; one instance per thread (it keeps its buffers). */
    private class Spectra {
        private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
        private val re = FloatArray(N)
        private val im = FloatArray(N)
        private val fft = Fft(N)

        /** Log magnitude of bins 1..[BINS] of the frame at [offset] in [x] (zero beyond its end). */
        fun row(x: FloatArray, offset: Int): FloatArray {
            for (i in 0 until N) {
                re[i] = if (offset + i < x.size) x[offset + i] * window[i] else 0f
                im[i] = 0f
            }
            fft.transform(re, im)
            return FloatArray(BINS) { b -> ln(sqrt(re[b + 1] * re[b + 1] + im[b + 1] * im[b + 1]) + TINY) }
        }
    }
}

/** In-place iterative radix-2 complex FFT of a fixed power-of-two size. */
class Fft(private val n: Int) {
    init {
        require(n > 1 && n and (n - 1) == 0) { "size must be a power of two: $n" }
    }

    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { (-sin(2 * PI * it / n)).toFloat() }
    private val bits = n.countTrailingZeroBits()
    private val reverse = IntArray(n) { i ->
        var r = 0
        for (b in 0 until bits) if (i and (1 shl b) != 0) r = r or (1 shl (bits - 1 - b))
        r
    }

    fun transform(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) {
            val j = reverse[i]
            if (j > i) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            for (start in 0 until n step size) {
                for (k in 0 until half) {
                    val c = cosT[k * step]
                    val s = sinT[k * step]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
            }
            size *= 2
        }
    }
}

/** A growable IntArray (no boxing for the hundred thousand hashes of an episode). */
internal class IntList(capacity: Int = 1_024) {
    private var a = IntArray(capacity)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }

    operator fun get(i: Int) = a[i]

    fun toArray(): IntArray = a.copyOf(size)
}
