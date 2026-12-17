/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdSkipPolicyTest {
    private val preRoll = SkipSegment(0, 27_000)
    private val midRoll = SkipSegment(600_000, 660_000)
    private val policy = AdSkipPolicy().apply { update(listOf(midRoll, preRoll)) }

    @Test
    fun playingOrStartingInsideAnAdJumpsToItsEnd() {
        assertEquals(preRoll, policy.target(0))
        assertEquals(preRoll, policy.target(12_000)) // resumed in the middle of the pre-roll
        assertEquals(midRoll, policy.target(600_050))
        assertNull(policy.target(27_000))
        assertNull(policy.target(300_000))
    }

    @Test
    fun underASecondLeftPlaysOn() {
        assertNull(policy.target(659_200))
    }

    @Test
    fun seekingBackIntoASkippedAdPlaysIt() {
        policy.skipped(midRoll)
        policy.seeked(660_000) // the jump itself lands at the end: nothing changes
        assertEquals(midRoll, policy.target(600_100))
        policy.seeked(610_000)
        assertNull(policy.target(610_100))
        assertEquals(preRoll, policy.target(100)) // other ads still skip
    }

    @Test
    fun seekingIntoAnAdNotYetSkippedStillSkipsIt() {
        policy.seeked(630_000)
        assertEquals(midRoll, policy.target(630_000))
    }

    @Test
    fun undoWaivesAndANewEpisodeStartsClean() {
        policy.waive(preRoll)
        assertNull(policy.target(1_000))
        policy.reset()
        policy.update(listOf(preRoll))
        assertEquals(preRoll, policy.target(1_000))
    }

    @Test
    fun adjacentSegmentsMergeAndEmptyOnesVanish() {
        val merged = AdSkipPolicy.merge(
            listOf(SkipSegment(10_000, 20_000), SkipSegment(21_000, 30_000), SkipSegment(5_000, 5_000)),
        )
        assertEquals(listOf(SkipSegment(10_000, 30_000)), merged)
    }

    @Test
    fun anUpdateKeepsTheWaiverOfAnUnchangedSegment() {
        policy.skipped(midRoll)
        policy.seeked(610_000)
        policy.update(listOf(preRoll, midRoll))
        assertNull(policy.target(620_000))
    }
}
