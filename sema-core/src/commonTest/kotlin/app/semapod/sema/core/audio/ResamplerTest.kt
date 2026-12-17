/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Measured properties of the 16 kHz resampler; see the design notes on [Resampler]. */
class ResamplerTest {
    @Test
    fun passbandIsFlatWithinAHundredthOfADecibel() {
        for ((fi, f) in listOf(
            48_000 to 1_000.0,
            48_000 to 6_500.0,
            44_100 to 3_000.0,
            22_050 to 6_900.0,
            8_000 to 1_000.0,
        )) {
            val out = resample(sine(f, fi, seconds = 2.0), fi)
            val gainDb = 20 * log10(amplitudeAt(out.steady(), f, OUT))
            assertTrue(abs(gainDb) < 0.01, "$f Hz from $fi Hz: $gainDb dB")
        }
    }

    @Test
    fun contentAboveTheOutputNyquistIsAttenuatedBy75DbOrMore() {
        // 9 kHz would fold to 7 kHz, 12 kHz to 4 kHz, 20 kHz to 4 kHz: all inside the passband if not filtered.
        for ((fi, f) in listOf(48_000 to 9_000.0, 48_000 to 12_000.0, 44_100 to 20_000.0)) {
            val out = resample(sine(f, fi, seconds = 2.0), fi).steady()
            val levelDb = 20 * log10(rms(out) * sqrt(2.0)) // relative to the full-scale input sine
            assertTrue(levelDb < -75, "$f Hz from $fi Hz leaks at $levelDb dB")
        }
    }

    @Test
    fun zeroGroupDelayKeepsTimestamps() {
        val input = FloatArray(3 * 48_000).also { it[48_000] = 1f } // click at exactly 1.000 s
        val out = resample(input, 48_000)
        val peak = out.indices.maxBy { abs(out[it]) }
        assertEquals(16_000, peak)
        val input44 = FloatArray(2 * 44_100).also { it[44_100] = 1f }
        assertEquals(16_000, resample(input44, 44_100).let { o -> o.indices.maxBy { abs(o[it]) } })
    }

    @Test
    fun outputLengthMatchesTheRateRatio() {
        assertEquals(48_000, resample(FloatArray(3 * 48_000), 48_000).size)
        assertEquals(16_000, resample(FloatArray(44_100), 44_100).size)
        assertEquals(32_000, resample(FloatArray(16_000), 8_000).size)
    }

    @Test
    fun arbitraryBlockSizesGiveTheSameOutputAsOneBlock() {
        val input = sine(1_234.5, 44_100, seconds = 1.5)
        val whole = resample(input, 44_100)
        val r = Resampler(44_100, OUT)
        val rnd = Random(5)
        val parts = mutableListOf<Float>()
        var i = 0
        while (i < input.size) {
            val n = minOf(input.size - i, rnd.nextInt(1, 3_000))
            parts += r.process(input.copyOfRange(i, i + n)).toList()
            i += n
        }
        parts += r.flush().toList()
        assertEquals(whole.size, parts.size)
        assertTrue(whole.indices.all { abs(whole[it] - parts[it]) < 1e-6f })
    }

    @Test
    fun equalRatesPassThrough() {
        val input = sine(440.0, OUT, seconds = 0.1)
        val r = Resampler(OUT, OUT)
        assertTrue(input.contentEquals(r.process(input) + r.flush()))
    }

    @Test
    fun downmixAveragesChannels() {
        assertTrue(
            floatArrayOf(0.5f, 0f, -0.5f).contentEquals(Downmix.toMono(floatArrayOf(1f, 0f, 0f, 0f, -0.5f, -0.5f), 2)),
        )
    }

    @Test
    fun tpdfDitherGivesHalfAnLsbOfWhiteErrorAndIsDeterministic() {
        val x = sine(997.0, OUT, seconds = 1.0, amplitude = 0.5)
        val pcm = Ditherer(seed = 1).toPcm16(x)
        val errLsb = DoubleArray(x.size) { pcm[it] - x[it] * 32_768.0 }
        val errRms = sqrt(errLsb.sumOf { it * it } / errLsb.size)
        // Rounding (1/12 LSB²) + TPDF (2/12 LSB²) = 1/4 LSB² → 0.5 LSB RMS.
        assertTrue(errRms in 0.45..0.55, "error $errRms LSB")
        assertTrue(abs(errLsb.average()) < 0.02)
        assertTrue(pcm.contentEquals(Ditherer(seed = 1).toPcm16(x)))
        assertTrue(Ditherer().toPcm16(FloatArray(10_000)).all { it in -1..1 })
    }

    private fun resample(x: FloatArray, fi: Int): FloatArray = Resampler(fi, OUT).let { it.process(x) + it.flush() }

    private fun sine(f: Double, fs: Int, seconds: Double, amplitude: Double = 1.0) =
        FloatArray((fs * seconds).toInt()) { (amplitude * sin(2 * PI * f * it / fs)).toFloat() }

    /** The middle, away from the start/end transients of the finite input. */
    private fun FloatArray.steady() = copyOfRange(size / 4, size * 3 / 4)

    /** Least-squares amplitude of a sinusoid of known frequency (quadrature correlation). */
    private fun amplitudeAt(y: FloatArray, f: Double, fs: Int): Double {
        var c = 0.0
        var s = 0.0
        y.forEachIndexed { n, v ->
            c += v * cos(2 * PI * f * n / fs)
            s += v * sin(2 * PI * f * n / fs)
        }
        return 2 * sqrt(c * c + s * s) / y.size
    }

    private fun rms(y: FloatArray) = sqrt(y.sumOf { it.toDouble() * it } / y.size)

    private companion object {
        const val OUT = 16_000
    }
}
