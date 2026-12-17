/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** S3-06: compressor (static curve, attack, release), de-esser, trim, and changes of profile without clicks. */
class VoiceChainTest {
    private val fs = 48_000
    private val comp = Compressor(thresholdDb = -26.0, ratio = 3.0, kneeDb = 6.0, attackMs = 5.0, releaseMs = 100.0)

    private fun sine(hz: Double, rmsDb: Double, seconds: Double) = FloatArray((fs * seconds).toInt()) {
        (sqrt(2.0) * 10.0.pow(rmsDb / 20) * sin(2 * PI * hz * it / fs)).toFloat()
    }

    private fun VoiceChain.run(x: FloatArray, each: (Int) -> Unit = {}): FloatArray {
        val y = FloatArray(x.size)
        for (i in x.indices) {
            frame(x, i, y, i)
            each(i)
        }
        return y
    }

    private fun rmsDb(x: FloatArray, from: Int = x.size / 2) =
        Decibels.ofPower((from until x.size).sumOf { x[it].toDouble() * x[it] } / (x.size - from))

    @Test
    fun theStaticCurveHasItsThresholdKneeAndRatio() {
        assertEquals(0.0, comp.reductionDb(-40.0), 0.0)
        assertEquals(0.0, comp.reductionDb(-29.0), 1e-9) // where the knee starts
        assertEquals(2.0, comp.reductionDb(-23.0), 1e-9) // and ends: 3 dB over · (1 − 1/3)
        assertEquals(0.5, comp.reductionDb(-26.0), 1e-9) // at the threshold: slope · knee / 8
        assertEquals(4.0, comp.reductionDb(-20.0), 1e-9)
    }

    @Test
    fun aSteadyToneComesOutWhereTheCurveSays() {
        listOf(-40.0, -26.0, -16.0, -6.0).forEach { level ->
            val chain = VoiceChain(1, fs).apply { configure(VoiceProfile(compressor = comp)) }
            val out = rmsDb(chain.run(sine(1_000.0, level, 2.0)))
            assertEquals("$level", level - comp.reductionDb(level) + comp.makeupDb, out, 0.1)
        }
    }

    @Test
    fun attackAndReleaseTakeTheirTime() {
        val chain = VoiceChain(1, fs).apply { configure(VoiceProfile(compressor = comp)) }
        chain.run(sine(1_000.0, -60.0, 1.0)) // settles at no reduction
        val full = comp.reductionDb(-10.0)
        var up = -1
        chain.run(sine(1_000.0, -10.0, 1.0)) { if (up < 0 && chain.compressionDb >= full * 0.63) up = it }
        var down = -1
        chain.run(sine(1_000.0, -60.0, 1.0)) { if (down < 0 && chain.compressionDb <= full * 0.37) down = it }
        // The time constants, plus what the 10 ms level detector needs to see the change.
        assertTrue("attack ${up * 1_000.0 / fs}", up * 1_000.0 / fs in 5.0..15.0)
        assertTrue("release ${down * 1_000.0 / fs}", down * 1_000.0 / fs in 100.0..160.0)
    }

    @Test
    fun sibilanceIsHeldAndAVowelIsNot() {
        val profile = VoiceProfile(deEssDb = 8.0)
        listOf(-12.0, -30.0).forEach { level ->
            val s = VoiceChain(1, fs).apply { configure(profile) }
            assertEquals("s at $level", level - 8.0, rmsDb(s.run(sine(6_500.0, level, 1.0))), 0.3)
            val a = VoiceChain(1, fs).apply { configure(profile) }
            assertEquals("a at $level", level, rmsDb(a.run(sine(300.0, level, 1.0))), 0.05)
        }
    }

    @Test
    fun allChannelsGetOneGain() {
        val chain = VoiceChain(2, fs).apply { configure(VoiceProfile(compressor = comp)) }
        val mono = sine(1_000.0, -10.0, 1.0)
        val x = FloatArray(mono.size * 2) { mono[it / 2] * if (it % 2 == 0) 1f else 0.25f }
        val y = FloatArray(x.size)
        for (i in mono.indices) chain.frame(x, 2 * i, y, 2 * i)
        for (i in mono.size / 2 until mono.size) assertEquals(y[2 * i] * 0.25f, y[2 * i + 1], 1e-6f)
    }

    @Test
    fun noProfileIsTheIdentity() {
        val shaper = VoiceShaper(1, fs)
        val x = sine(440.0, -10.0, 0.1)
        val y = x.copyOf()
        for (i in y.indices) {
            shaper.use(VoiceProfile.NONE)
            shaper.frame(y, i)
        }
        assertArrayEquals(x, y, 0f)
    }

    @Test
    fun aChangeOfProfileDoesNotClick() {
        val shaper = VoiceShaper(1, fs)
        val x = sine(200.0, -23.0, 1.0)
        val y = x.copyOf()
        for (i in y.indices) {
            shaper.use(
                if (i in
                    fs / 4 until fs / 2
                ) {
                    VoiceProfile(trimDb = 6.0, highPassHz = 80.0)
                } else {
                    VoiceProfile.NONE
                },
            )
            shaper.frame(y, i)
        }
        // The largest step of the louder sine, with 5 % for the fade's own slope.
        val step = 2 * sin(PI * 200 / fs) * sqrt(2.0) * 10.0.pow((-23.0 + 6) / 20) * 1.05
        for (i in 1 until y.size) assertTrue("$i", abs(y[i] - y[i - 1]) <= step)
        assertEquals(-17.0, rmsDb(y.copyOfRange(fs / 4, fs / 2)), 0.15)
        assertEquals(-23.0, rmsDb(y, from = fs * 3 / 4), 0.05)
    }

    @Test
    fun presetsKeepTheReferenceLevelAndNarrowTheRange() {
        listOf(VoiceProfile.BOOST, VoiceProfile.NIGHT, VoiceProfile.REMOTE_MIC).forEach { p ->
            fun out(level: Double) = rmsDb(
                VoiceChain(1, fs).apply { configure(p.copy(presenceDb = 0.0)) }.run(sine(1_000.0, level, 2.0)),
            )
            assertEquals("$p", -16.0, out(-16.0), 0.1)
            assertTrue("$p", out(-10.0) - out(-30.0) < 16.0)
        }
    }

    @Test
    fun twoProfilesOnOneVoiceKeepTheStrongerPart() {
        val both = VoiceProfile.REMOTE_MIC.copy(trimDb = 2.0) + VoiceProfile.NIGHT
        assertEquals(110.0, both.highPassHz, 0.0)
        assertEquals(5.5, both.presenceDb, 1e-9)
        assertEquals(8.0, both.deEssDb, 0.0)
        assertEquals(2.0, both.trimDb, 0.0)
        assertEquals(VoiceProfile.NIGHT.compressor, both.compressor)
        assertEquals(VoiceProfile.BOOST, VoiceProfile.NONE + VoiceProfile.BOOST)
    }

    @Test
    fun theScheduleHoldsEachProfileFromItsTimeOn() {
        val s = VoiceSchedule(longArrayOf(1_000, 2_000), listOf(VoiceProfile.NIGHT, VoiceProfile.BOOST))
        assertEquals(VoiceProfile.NONE, s.at(999))
        assertEquals(VoiceProfile.NIGHT, s.at(1_000))
        assertEquals(VoiceProfile.NIGHT, s.at(1_999))
        assertEquals(VoiceProfile.BOOST, s.at(9_000))
    }
}
