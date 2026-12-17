/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.ads.AdScoring.Span
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdScoreTest {
    private val hour = 3_600_000L

    @Test
    fun aPerfectSkipperFindsEveryAdAndCutsNothing() {
        val truth = listOf(Span(0, 30_000), Span(1_800_000, 1_890_000))
        val s = AdScoring.score(truth, truth, hour)
        assertEquals(1.0, s.recall)
        assertEquals(1.0, s.timeRecall)
        assertEquals(0.0, s.falseSkipRate)
        assertEquals(0L, s.medianEdgeErrorMs)
        assertTrue(s.meetsTargets)
    }

    @Test
    fun anAdCountsAsFoundFromEightyPercentSkipped() {
        val truth = listOf(Span(100_000, 200_000))
        assertEquals(1, AdScoring.score(truth, listOf(Span(120_000, 200_000)), hour).found)
        assertEquals(0, AdScoring.score(truth, listOf(Span(121_000, 200_000)), hour).found)
    }

    @Test
    fun edgeErrorsAreSignedHeardOrCut() {
        // Starts 2 s late (2 s of ad heard), ends 1 s late (1 s of content cut).
        val hit = AdScoring.score(listOf(Span(100_000, 160_000)), listOf(Span(102_000, 161_000)), hour).hits.single()
        assertEquals(2_000L, hit.startErrorMs)
        assertEquals(1_000L, hit.endErrorMs)
    }

    @Test
    fun skippingContentCountsAgainstNonAdTime() {
        // 60 s ad found exactly, plus 36 s of content skipped elsewhere: 36 s over 3540 s of non-ad time.
        val s = AdScoring.score(listOf(Span(0, 60_000)), listOf(Span(0, 60_000), Span(600_000, 636_000)), hour)
        assertEquals(36_000L, s.falseSkipMs)
        assertEquals(36_000.0 / 3_540_000, s.falseSkipRate, 1e-12)
        assertTrue(s.meetsTargets)
        // The edge spilling into content is a false skip too.
        val spill = AdScoring.score(listOf(Span(0, 60_000)), listOf(Span(0, 70_000)), hour)
        assertEquals(10_000L, spill.falseSkipMs)
    }

    @Test
    fun aMissedAdHasNoEdges() {
        val s = AdScoring.score(listOf(Span(0, 60_000), Span(900_000, 960_000)), listOf(Span(0, 60_000)), hour)
        assertEquals(0.5, s.recall)
        assertFalse(s.meetsTargets)
        assertNull(s.hits[1].startErrorMs)
        assertNull(AdScoring.score(listOf(Span(0, 60_000)), emptyList(), hour).medianEdgeErrorMs)
    }

    @Test
    fun overlappingSkipsAreCountedOnce() {
        val s = AdScoring.score(listOf(Span(0, 60_000)), listOf(Span(0, 40_000), Span(20_000, 60_000)), hour)
        assertEquals(60_000L, s.skippedAdMs)
        assertEquals(0L, s.falseSkipMs)
    }

    @Test
    fun skippedFollowsThePlayersDefaultRule() {
        val ads = listOf(
            AdSegment(0, 30_000, AdType.PREROLL, null, 0.9f),
            AdSegment(40_000, 50_000, AdType.MIDROLL, null, 0.79f),
            AdSegment(50_000, 70_000, AdType.DAI, null, 0.8f),
        )
        val sponsor = listOf(SponsorChapters.Span(65_000, 90_000, "Sponsors"))
        assertEquals(listOf(Span(0, 30_000), Span(50_000, 90_000)), AdScoring.skipped(ads, sponsor))
    }

    @Test
    fun episodesPoolIntoOneScore() {
        val a = AdScoring.score(listOf(Span(0, 60_000)), listOf(Span(0, 60_000)), hour)
        val b = AdScoring.score(listOf(Span(0, 60_000)), emptyList(), hour)
        val p = AdScoring.pool(listOf(a, b))
        assertEquals(0.5, p.recall)
        assertEquals(120_000L, p.adMs)
        assertEquals(2 * (hour - 60_000), p.nonAdMs)
    }
}
