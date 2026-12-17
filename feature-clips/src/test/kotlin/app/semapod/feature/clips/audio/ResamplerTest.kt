/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class ResamplerTest {
    private fun tone(hz: Double, rate: Int, seconds: Double, amp: Double = 0.5) =
        FloatArray((rate * seconds).toInt()) { (amp * sin(2 * PI * hz * it / rate)).toFloat() }

    private fun all(r: Resampler, input: FloatArray) = r.process(input) + r.flush()

    /** Amplitude of [hz] in the middle half of [x] (quadrature correlation over whole periods). */
    private fun amplitude(x: FloatArray, hz: Double, rate: Int): Double {
        val period = rate / hz
        val n = ((x.size / 2) / period).toInt() * period
        val from = x.size / 4
        var s = 0.0
        var c = 0.0
        for (i in 0 until n.toInt()) {
            val t = 2 * PI * hz * (from + i) / rate
            s += x[from + i] * sin(t)
            c += x[from + i] * cos(t)
        }
        return 2 * sqrt(s * s + c * c) / n.toInt()
    }

    private fun db(ratio: Double) = 20 * log10(ratio)

    @Test
    fun oneSecondIn44kIsOneSecondOut48k() {
        assertEquals(48_000, all(Resampler(44_100, 48_000, 1), FloatArray(44_100)).size)
        assertEquals(2 * 16_000, all(Resampler(48_000, 16_000, 2), FloatArray(2 * 48_000)).size)
    }

    @Test
    fun aTonePassesAtItsLevelAndFrequency() {
        val out = all(Resampler(44_100, 48_000, 1), tone(1_000.0, 44_100, 2.0))
        assertEquals("1 kHz level within 0.01 dB", 0.0, db(amplitude(out, 1_000.0, 48_000) / 0.5), 0.01)
        val high = all(Resampler(44_100, 48_000, 1), tone(15_000.0, 44_100, 2.0))
        assertEquals("15 kHz level within 0.05 dB", 0.0, db(amplitude(high, 15_000.0, 48_000) / 0.5), 0.05)
    }

    @Test
    fun imagesAndAliasesAreSuppressed() {
        // Up: a 21 kHz tone's image lands at 44.1 - 21 = 23.1 kHz, below the new 24 kHz Nyquist frequency.
        val up = all(Resampler(44_100, 48_000, 1), tone(21_000.0, 44_100, 2.0))
        val image = db(amplitude(up, 23_100.0, 48_000) / 0.5)
        assertTrue("image at $image dB", image < -60)
        // Down: 10 kHz can't exist at 16 kHz; it would alias to 6 kHz.
        val down = all(Resampler(48_000, 16_000, 1), tone(10_000.0, 48_000, 2.0))
        val alias = db(amplitude(down, 6_000.0, 16_000) / 0.5)
        assertTrue("alias at $alias dB", alias < -60)
    }

    @Test
    fun dcStaysAndChannelsStaySeparate() {
        val input = FloatArray(2 * 44_100) { if (it % 2 == 0) 0.25f else -0.5f }
        val out = all(Resampler(44_100, 48_000, 2), input)
        val mid = out.size / 2 / 2 * 2
        assertEquals(0.25, out[mid].toDouble(), 1e-4)
        assertEquals(-0.5, out[mid + 1].toDouble(), 1e-4)
    }

    @Test
    fun chunksGiveTheSameAsOneGo() {
        val input = tone(440.0, 44_100, 0.5)
        val whole = all(Resampler(44_100, 48_000, 1), input)
        val r = Resampler(44_100, 48_000, 1)
        val rnd = Random(3)
        var at = 0
        var pieces = FloatArray(0)
        while (at < input.size) {
            val n = minOf(rnd.nextInt(1, 3_000), input.size - at)
            pieces += r.process(input.copyOfRange(at, at + n))
            at += n
        }
        pieces += r.flush()
        assertArrayEquals(whole, pieces, 0f)
        assertTrue(abs(whole.size - 24_000) <= 1)
    }

    /** 44.1 → 47.999 kHz has 47,999 phases: too many to tabulate, so the interpolated kernel runs. */
    @Test
    fun oddRatesUseTheInterpolatedKernelAndStillPass() {
        val out = all(Resampler(44_100, 47_999, 1), tone(1_000.0, 44_100, 2.0))
        assertEquals(47_999 * 2, out.size)
        assertEquals("1 kHz within 0.01 dB", 0.0, db(amplitude(out, 1_000.0, 47_999) / 0.5), 0.01)
    }
}
