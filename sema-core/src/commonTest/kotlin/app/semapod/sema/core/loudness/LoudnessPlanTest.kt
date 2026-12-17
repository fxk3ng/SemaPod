/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoudnessPlanTest {
    @Test
    fun kWeightingAt48kHzIsTheRecommendationsTable() {
        val shelf = KWeighting.shelf(48_000)
        val hp = KWeighting.highPass(48_000)
        val table = listOf(1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585)
        table.zip(listOf(shelf.b0, shelf.b1, shelf.b2, shelf.a1, shelf.a2)).forEach { (t, c) ->
            assertEquals(t, c, 1e-12)
        }
        assertEquals(-1.99004745483398, hp.a1, 1e-12)
        assertEquals(0.99007225036621, hp.a2, 1e-12)
    }

    /**
     * BS.1770-4: a 0 dBFS 997 Hz sine in one channel reads −3.01 LKFS. At 16 kHz (the analysis rate) the bilinear
     * transform warps the shelf, which costs 0.04 dB at 997 Hz.
     */
    @Test
    fun aFullScale997HzSineReadsMinus3Lkfs() {
        listOf(48_000 to 0.01, 16_000 to 0.05).forEach { (fs, tolerance) ->
            val meter = Bs1770.Meter(fs)
            meter.add(FloatArray(fs * 10) { sin(2 * PI * 997 * it / fs).toFloat() })
            val (_, episode) = LoudnessPlan.measure(meter.subBlocks(), emptyList())
            assertEquals(-3.01, episode!!, tolerance, "at $fs Hz")
        }
    }

    @Test
    fun silenceIsGatedOut() {
        val fs = 16_000
        val meter = Bs1770.Meter(fs)
        meter.add(FloatArray(fs * 10)) // digital silence
        meter.add(FloatArray(fs * 10) { (0.1 * sin(2 * PI * 997 * it / fs)).toFloat() })
        assertEquals(-23.01, LoudnessPlan.measure(meter.subBlocks(), emptyList()).second!!, 0.05)
        val quiet = Bs1770.Meter(fs).apply { add(FloatArray(fs * 5)) }
        assertNull(LoudnessPlan.measure(quiet.subBlocks(), emptyList()).second)
    }

    @Test
    fun twoSpeakers12DbApartGetGainsThatAlignThem() {
        val (signal, turns) = TwoSpeakers.signal(16_000, offsetDb = 12.0)
        val meter = Bs1770.Meter(16_000).apply { add(signal) }
        val (levels, episode) = LoudnessPlan.measure(meter.subBlocks(), turns)
        assertEquals(12.0, levels.getValue("A").lufs - levels.getValue("B").lufs, 0.1)
        val curve = LoudnessPlan.curve(turns, levels, episode, targetLufs = -16.0)
        val gainA = curve.gainsDb[0].toDouble()
        assertEquals(-16.0, levels.getValue("A").lufs + gainA, 0.01)
        assertEquals(12.0, (curve.gainsDb.max() - curve.gainsDb.min()).toDouble(), 0.1)
        // The 300 ms pauses fit the 100 ms ramp: each ramp ends where the next turn starts.
        val starts = turns.drop(1).map { it.startMs }.toSet()
        curve.timesMs.toList().drop(1).chunked(2).forEach { (from, to) ->
            assertEquals(LoudnessPlan.DEFAULT_RAMP_MS, to - from)
            assertTrue(to in starts, "ramp ends at $to")
        }
    }

    @Test
    fun aSpeakerWithTooLittleSpeechGetsTheEpisodeGainAndCrosstalkCountsForNobody() {
        val (signal, turns) = TwoSpeakers.signal(16_000, offsetDb = 12.0)
        val guest = Turn(30_000, 40_000, "C") // 10 s, inside A's and B's turns: all crosstalk
        val meter = Bs1770.Meter(16_000).apply { add(signal) }
        val (levels, episode) = LoudnessPlan.measure(meter.subBlocks(), turns + guest)
        assertTrue("C" !in levels)
        val curve = LoudnessPlan.curve(listOf(Turn(0, 8_000, "C")), levels, episode)
        assertEquals((-16.0 - episode!!).toFloat(), curve.gainsDb.single(), 1e-4f)
    }

    @Test
    fun rampsSitInThePauseOrAcrossTheBoundary() {
        assertEquals(900L to 1_000L, LoudnessPlan.rampAt(500, 1_000, 100))
        assertEquals(970L to 1_070L, LoudnessPlan.rampAt(1_000, 1_040, 100)) // 40 ms gap: centred
        assertEquals(950L to 1_050L, LoudnessPlan.rampAt(1_100, 900, 100)) // overlap: centred
        assertTrue(abs(LoudnessPlan.rampAt(0, 10, 100).first) == 0L)
    }
}

/** Speech-like test material: a few partials with a 3 Hz syllable envelope; A and B alternate, B [offsetDb] lower. */
object TwoSpeakers {
    const val TURN_MS = 5_000L
    const val PAUSE_MS = 300L
    const val TURNS = 24

    fun signal(fs: Int, offsetDb: Double, amplitude: Double = 0.5): Pair<FloatArray, List<Turn>> {
        val turns = (0 until TURNS).map { k ->
            val start = k * (TURN_MS + PAUSE_MS)
            Turn(start, start + TURN_MS, if (k % 2 == 0) "A" else "B")
        }
        val total = turns.last().endMs + PAUSE_MS
        val b = amplitude * kotlin.math.exp(-offsetDb / 20 * kotlin.math.ln(10.0))
        val out = FloatArray((total * fs / 1_000).toInt())
        turns.forEach { t ->
            val a = if (t.speaker == "A") amplitude else b
            ((t.startMs * fs / 1_000).toInt() until (t.endMs * fs / 1_000).toInt()).forEach { n ->
                val s = n.toDouble() / fs
                val env = 0.6 + 0.4 * sin(2 * PI * 3 * s)
                val v = sin(2 * PI * 180 * s) + 0.6 * sin(2 * PI * 540 * s) + 0.4 * sin(2 * PI * 1_250 * s) +
                    0.25 * sin(2 * PI * 2_900 * s)
                out[n] = (a * env * v / 2.25).toFloat()
            }
        }
        return out to turns
    }
}
