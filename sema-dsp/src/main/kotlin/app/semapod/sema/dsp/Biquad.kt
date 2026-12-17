/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // the 2s and 1s of the filter formulas

package app.semapod.sema.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * One second-order section, a0 normalised to 1. The designs are the bilinear transforms of their analog prototypes
 * (R. Bristow-Johnson's audio EQ cookbook): with w0 = 2π·f0/fs and α = sin(w0)/(2Q), the gain at f0 is exact at any
 * sample rate; towards Nyquist the curve is compressed, as the transform does.
 */
class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** |H| in dB at [hz], evaluated on the unit circle. */
    fun responseDb(hz: Double, fs: Int): Double {
        val w = 2 * PI * hz / fs
        val num = hypot(b0 + b1 * cos(w) + b2 * cos(2 * w), b1 * sin(w) + b2 * sin(2 * w))
        val den = hypot(1 + a1 * cos(w) + a2 * cos(2 * w), a1 * sin(w) + a2 * sin(2 * w))
        return Decibels.ofAmplitude(num / den)
    }

    companion object {
        /** Butterworth alignment: −3 dB at f0, no peak. */
        const val BUTTERWORTH = 0.7071067811865476

        /** 12 dB/octave high pass. */
        fun highPass(f0: Double, fs: Int, q: Double = BUTTERWORTH): Biquad {
            val (c, alpha) = warp(f0, fs, q)
            val b = (1 + c) / 2
            return normalised(b, -2 * b, b, 1 + alpha, -2 * c, 1 - alpha)
        }

        /** Bell of [db] at f0; 0 dB at DC and Nyquist. [q] is the bandwidth at half the gain in dB. */
        fun peaking(f0: Double, fs: Int, q: Double, db: Double): Biquad {
            val (c, alpha) = warp(f0, fs, q)
            val a = Decibels.toAmplitude(db / 2)
            return normalised(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
        }

        /** Band pass with 0 dB and zero phase at f0. */
        fun bandPass(f0: Double, fs: Int, q: Double): Biquad {
            val (c, alpha) = warp(f0, fs, q)
            return normalised(alpha, 0.0, -alpha, 1 + alpha, -2 * c, 1 - alpha)
        }

        private fun warp(f0: Double, fs: Int, q: Double): Pair<Double, Double> {
            val w0 = 2 * PI * f0 / fs
            return cos(w0) to sin(w0) / (2 * q)
        }

        // The six coefficients of a transfer function are its parameters.
        @Suppress("LongParameterList")
        private fun normalised(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }
}

/** Decibel conversions, amplitude (20·log) and power (10·log). */
internal object Decibels {
    private const val AMPLITUDE = 20.0
    private const val POWER = 10.0
    private const val BASE = 10.0

    fun toAmplitude(db: Double): Double = BASE.pow(db / AMPLITUDE)

    fun ofAmplitude(x: Double): Double = AMPLITUDE * kotlin.math.log10(x)

    fun ofPower(x: Double): Double = POWER * kotlin.math.log10(x)
}

/**
 * A [Biquad] running on [channels] channels: transposed direct form II with double states, which keeps a low
 * corner (80 Hz at 48 kHz: poles 0.7 % inside the unit circle) free of quantisation noise.
 *
 * Denormals: after the input falls silent the state decays by the pole radius per sample, so from [TINY] it needs
 * more than a second to reach the denormal range. [flushDenormals], called once per buffer, zeroes it long before.
 */
internal class BiquadFilter(channels: Int) {
    private var c = IDENTITY
    private val s1 = DoubleArray(channels)
    private val s2 = DoubleArray(channels)

    fun set(biquad: Biquad?) {
        c = biquad ?: IDENTITY
    }

    fun reset() {
        s1.fill(0.0)
        s2.fill(0.0)
    }

    fun process(x: Double, channel: Int): Double {
        val y = c.b0 * x + s1[channel]
        s1[channel] = c.b1 * x - c.a1 * y + s2[channel]
        s2[channel] = c.b2 * x - c.a2 * y
        return y
    }

    fun flushDenormals() {
        for (i in s1.indices) {
            if (kotlin.math.abs(s1[i]) < TINY) s1[i] = 0.0
            if (kotlin.math.abs(s2[i]) < TINY) s2[i] = 0.0
        }
    }

    private companion object {
        const val TINY = 1e-20
        val IDENTITY = Biquad(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}
