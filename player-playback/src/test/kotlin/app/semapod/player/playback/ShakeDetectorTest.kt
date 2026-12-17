/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShakeDetectorTest {
    private val still = Triple(0f, 0f, 9.81f)
    private val jolt = Triple(20f, 5f, 9.81f) // about 2.3 g

    /** Feeds [samples] (ms, acceleration) and says whether any completed a shake. */
    private fun ShakeDetector.feed(vararg samples: Pair<Long, Triple<Float, Float, Float>>) =
        samples.map { (t, a) -> sample(t, a.first, a.second, a.third) }.any { it }

    @Test
    fun twoJoltsWithinASecondAreAShake() {
        assertTrue(ShakeDetector().feed(0L to jolt, 100L to still, 400L to jolt))
    }

    @Test
    fun oneJoltIsABumpEvenOverSeveralSamples() {
        assertFalse(ShakeDetector().feed(0L to jolt, 20L to jolt, 40L to jolt, 60L to still))
    }

    @Test
    fun joltsTooFarApartOrTooWeakAreNot() {
        assertFalse(ShakeDetector().feed(0L to jolt, 1_500L to jolt))
        assertFalse(ShakeDetector().feed(0L to Triple(12f, 0f, 9.81f), 300L to Triple(12f, 0f, 9.81f)))
    }

    @Test
    fun aShakeCountsOnceThenStartsOver() {
        val d = ShakeDetector()
        assertTrue(d.feed(0L to jolt, 300L to jolt))
        assertFalse(d.feed(600L to jolt))
        assertTrue(d.feed(900L to jolt))
    }
}
