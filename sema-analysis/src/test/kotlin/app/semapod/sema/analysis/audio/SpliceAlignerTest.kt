/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class SpliceAlignerTest {
    private val fs = 16_000

    /** Speech-like: partials with drifting pitch and a syllable envelope, plus some noise. */
    private fun audio(n: Int, seed: Int = 1): FloatArray {
        val rnd = Random(seed)
        return FloatArray(n) { i ->
            val t = i.toDouble() / fs
            val f0 = 140 + 30 * sin(2 * PI * 0.7 * t)
            val env = 0.5 + 0.5 * sin(2 * PI * 3.3 * t)
            (0.2 * env * (sin(2 * PI * f0 * t) + 0.5 * sin(2 * PI * 3 * f0 * t)) + 0.01 * rnd.nextDouble(-1.0, 1.0))
                .toFloat()
        }
    }

    @Test
    fun findsTheExactSampleWhereTheStoredTailRecurs() {
        val signal = audio(20 * fs)
        val reference = signal.copyOfRange(10 * fs, 11 * fs)
        // The resumed decode started 3.2 s early (seek error) and differs by a fresh dither.
        val start = 10 * fs - 51_234
        val rnd = Random(7)
        val probe = FloatArray(7 * fs) { signal[start + it] + rnd.nextFloat() * 2e-4f - 1e-4f }
        assertEquals(51_234, SpliceAligner.find(reference, probe))
    }

    @Test
    fun aHalfSampleShiftStillAlignsToTheNearestSample() {
        // A resampler restarted at another phase: the probe is the signal half a sample later.
        val a = audio(12 * fs)
        val shifted = FloatArray(a.size - 1) { (a[it] + a[it + 1]) / 2 }
        val reference = a.copyOfRange(5 * fs, 6 * fs)
        val at = SpliceAligner.find(reference, shifted.copyOfRange(2 * fs, 9 * fs))!!
        assertEquals(3 * fs.toDouble(), at.toDouble(), 1.0)
    }

    @Test
    fun silenceOrOtherAudioIsNoMatch() {
        assertNull(SpliceAligner.find(FloatArray(fs), audio(7 * fs)))
        assertNull(SpliceAligner.find(audio(fs, seed = 1).copyOfRange(0, fs), audio(7 * fs, seed = 2).reversedArray()))
    }
}

class ResumeTest {
    /** 62.5 µs per sample: an integer µs-per-sample seeked 29 s early an hour in (2026-12-07, Kettle on the Pixel). */
    @Test
    fun theSeekLandsLeadSecondsBeforeTheReferenceEvenHoursIn() {
        val hour = 3_600L * 16_000
        assertEquals((3_600L - 1 - Resume.LEAD_S) * 1_000_000, Resume(hour, FloatArray(0)).seekUs)
        assertEquals(0L, Resume(16_000, FloatArray(0)).seekUs)
    }
}
