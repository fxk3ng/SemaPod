/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** S3-06: the filters' frequency responses, from the coefficients and measured on the running filter. */
class BiquadTest {
    private val rates = listOf(16_000, 22_050, 44_100, 48_000, 96_000)

    @Test
    fun highPassIsButterworthAtEveryRate() = rates.forEach { fs ->
        val h = Biquad.highPass(80.0, fs)
        assertEquals("$fs", -3.01, h.responseDb(80.0, fs), 0.01)
        // 12 dB per octave below the corner, flat above.
        assertEquals("$fs", -12.0, h.responseDb(10.0, fs) - h.responseDb(20.0, fs), 0.1)
        assertEquals("$fs", 0.0, h.responseDb(1_000.0, fs), 0.01)
    }

    @Test
    fun peakingHitsItsGainAtTheCentreAndNothingAtTheEnds() = rates.forEach { fs ->
        listOf(4.0, -6.0).forEach { db ->
            val h = Biquad.peaking(3_500.0, fs, 0.8, db)
            assertEquals("$fs", db, h.responseDb(3_500.0, fs), 1e-6)
            assertEquals("$fs", 0.0, h.responseDb(50.0, fs), 0.05)
        }
    }

    @Test
    fun theDeEssersCutIsExactAtItsCentreAndLeavesVowelsAlone() {
        // H = 1 + (g − 1)·B, as the chain runs it: at the centre B = 1, so H = g.
        val fs = 48_000
        val band = Biquad.bandPass(VoiceChain.SIBILANCE_HZ, fs, VoiceChain.SIBILANCE_Q)
        assertEquals(0.0, band.responseDb(VoiceChain.SIBILANCE_HZ, fs), 1e-6)
        assertTrue(band.responseDb(500.0, fs) < -20.0)
    }

    @Test
    fun theRunningFilterMeasuresLikeItsFormula() {
        val fs = 48_000
        val design = Biquad.highPass(80.0, fs)
        listOf(40.0, 80.0, 200.0).forEach { hz ->
            val filter = BiquadFilter(1).apply { set(design) }
            var sum = 0.0
            val n = fs * 2
            repeat(n) { i ->
                val y = filter.process(sin(2 * PI * hz * i / fs), 0)
                if (i >= fs) sum += y * y
            }
            assertEquals(design.responseDb(hz, fs), Decibels.ofAmplitude(sqrt(2 * sum / fs)), 0.02)
        }
    }

    @Test
    fun silenceLeavesNoDenormals() {
        val filter = BiquadFilter(1).apply { set(Biquad.highPass(80.0, 48_000)) }
        filter.process(1.0, 0)
        var y = 1.0
        repeat(1_000) {
            repeat(480) { y = filter.process(0.0, 0) }
            filter.flushDenormals()
            assertTrue("$y", y == 0.0 || kotlin.math.abs(y) > java.lang.Double.MIN_NORMAL)
        }
        assertEquals(0.0, y, 0.0)
    }
}
