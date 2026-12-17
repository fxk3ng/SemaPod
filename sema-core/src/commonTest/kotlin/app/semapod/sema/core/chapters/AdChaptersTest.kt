/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.Utterance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdChaptersTest {
    /** One utterance every 10 s for 10 minutes. */
    private val utterances = (0 until 60).map { Utterance("S0", it * 10_000L, it * 10_000L + 9_000, "u$it", it, it) }

    /** A host read from 3:00 to 4:00 (Shopify), and 10 s later a second spot to 4:30 (Squarespace): one break. */
    private val ads = listOf(
        AdSegment(180_000, 240_000, AdType.HOST_READ, "Shopify", 0.9f),
        AdSegment(250_000, 270_000, AdType.HOST_READ, "Squarespace", 0.8f),
    )

    @Test
    fun anAdBreakBecomesAChapterAndNoTopicBoundaryStaysInside() {
        val starts = AdChapters(ads).starts(listOf(0L, 200_000L, 400_000L), utterances)
        assertEquals(listOf(0L, 180_000L, 270_000L, 400_000L), starts)
    }

    @Test
    fun aTopicBoundaryAtTheAdsEdgeIsTheSameCut() {
        val starts = AdChapters(ads).starts(listOf(0L, 170_000L, 280_000L), utterances)
        assertEquals(listOf(0L, 180_000L, 270_000L), starts)
    }

    @Test
    fun adUtterancesAndShares() {
        val chapters = AdChapters(ads)
        assertTrue(chapters.isAd(utterances[20]))
        assertFalse(chapters.isAd(utterances[30]))
        assertEquals(1.0, chapters.share(utterances.subList(18, 27)))
        assertEquals(0.0, chapters.share(utterances.subList(0, 18)))
    }

    @Test
    fun theLabelNamesTheSponsorsInTheEpisodesLanguage() {
        val chapters = AdChapters(ads)
        assertEquals("Werbung: Shopify, Squarespace", chapters.label(180_000, 280_000, LanguageTag.of("de")))
        assertEquals("Ad: Shopify", chapters.label(180_000, 245_000, LanguageTag.of("en-US")))
        val unnamed = AdChapters(listOf(ads[0].copy(sponsor = null)))
        assertEquals("広告", unnamed.label(0, 600_000, LanguageTag.of("ja")))
        assertEquals("Ad", unnamed.label(0, 600_000, LanguageTag.of("eo")))
    }

    @Test
    fun withoutAdsNothingChanges() {
        assertEquals(listOf(0L, 200_000L), AdChapters(emptyList()).starts(listOf(0L, 200_000L), utterances))
    }

    @Test
    fun aStoredChapterThatIsMostlyAdIsTold() {
        val chapters = AdChapters(listOf(ads[0].copy(startMs = 100_000, endMs = 160_000)))
        assertEquals(
            listOf(true, true, false, false),
            listOf(100_000L to 160_000L, 90_000L to 170_000L, 0L to 160_000L, 5L to 5L).map { (a, b) ->
                chapters.covers(a, b)
            },
        )
    }
}
