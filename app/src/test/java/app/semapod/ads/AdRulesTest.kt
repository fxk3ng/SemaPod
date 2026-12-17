/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ads

import app.semapod.ai.api.TimeRange
import app.semapod.player.playback.OpenedAudio
import app.semapod.sema.core.ads.Gap
import app.semapod.sema.core.ads.Piece
import app.semapod.sema.core.ads.StreamMap
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.sem.SemAdEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdRulesTest {
    private fun ad(startMs: Long, type: AdType, confidence: Float, endMs: Long = startMs + 30_000) =
        SemAdEntity(1, startMs, endMs, type, sponsor = null, confidence = confidence, signals = "t")

    private val ads = listOf(
        ad(0, AdType.DAI, 0.9f), // inserted, measured edges
        ad(600_000, AdType.HOST_READ, 0.85f), // host read with cues
        ad(1_200_000, AdType.HOST_READ, 0.7f), // host read without cues: mark only
    )
    private val chapters = listOf(
        PublisherChapterEntity(1, 900_000, 960_000, "Sponsor: Example Mattress", null, null, true),
        PublisherChapterEntity(1, 960_000, 2_000_000, "Interview", null, null, true),
    )

    private fun skips(playHostReads: Boolean = false) =
        AdRules.marks(ads, chapters, playHostReads).map { it.startMs to it.skip }

    @Test
    fun confidentAdsAndSponsorChaptersSkip() {
        assertEquals(
            listOf(0L to true, 600_000L to true, 900_000L to true, 1_200_000L to false),
            skips(),
        )
    }

    @Test
    fun supportTheCreatorPlaysHostReadsButSkipsInsertedAds() {
        assertEquals(
            listOf(0L to true, 600_000L to false, 900_000L to false, 1_200_000L to false),
            skips(playHostReads = true),
        )
    }

    @Test
    fun inAnotherCopyOfTheAudioDetectedAdsAreOnlyMarkedButSponsorChaptersStillSkip() {
        assertEquals(
            listOf(0L to false, 600_000L to false, 900_000L to true, 1_200_000L to false),
            AdRules.marks(ads, chapters, false, sameAudio = false).map { it.startMs to it.skip },
        )
    }

    /**
     * S5-71: the stream has a 20 s pre-roll and a 45 s ad where the analysed copy had the 30 s one at 0 (so 15 s
     * longer from there): the host read moves by 35 s and skips, the stream's own two ads skip as inserted.
     */
    private val stream = StreamMap(
        bytes = 9,
        coveredMs = 2_100_000,
        complete = true,
        pieces = listOf(Piece(20_000, 50_000, 20_000), Piece(95_000, 2_100_000, 35_000)),
        gaps = listOf(
            Gap(TimeRange(0, 20_000), TimeRange(0, 0)),
            Gap(TimeRange(50_000, 95_000), TimeRange(30_000, 60_000)),
        ),
    )

    @Test
    fun inAMatchedStreamAdsMoveAndItsOwnInsertedAdsSkip() {
        val oneAd = listOf(ad(30_000, AdType.DAI, 0.9f, endMs = 60_000), ad(600_000, AdType.HOST_READ, 0.85f))
        val marks = AdRules.marks(oneAd, emptyList(), false, sameAudio = false, stream = stream)
        assertEquals(
            listOf(
                AdMark(1_000, 19_000, skip = true, inserted = true),
                AdMark(51_000, 94_000, skip = true, inserted = true),
                AdMark(635_000, 665_000, skip = true, inserted = false),
            ),
            marks,
        )
    }

    @Test
    fun pastThePartMatchedSoFarAdsAreOnlyMarkedWhereTheLastShiftPutsThem() {
        val start = stream.copy(
            coveredMs = 300_000,
            complete = false,
            pieces = listOf(stream.pieces[0], Piece(95_000, 300_000, 35_000)),
        )
        val marks = AdRules.marks(listOf(ad(600_000, AdType.HOST_READ, 0.85f)), emptyList(), false, false, start)
        assertEquals(listOf(635_000L to false), marks.filter { !it.inserted }.map { it.startMs to it.skip })
    }

    @Test
    fun theAnalysedCopyIsTheOneWithTheSameLength() {
        val stream = OpenedAudio(50_000_000, local = false)
        val file = OpenedAudio(50_000_000, local = true)
        assertTrue(AudioMatch.same(analysed = 50_000_000, opened = stream, downloadedBytes = null))
        assertFalse(AudioMatch.same(analysed = 50_000_000, opened = stream.copy(bytes = 50_480_000), null))
        assertTrue(AudioMatch.same(analysed = 50_000_000, opened = file, downloadedBytes = 50_000_000))
    }

    @Test
    fun analysesFromBeforeTheRecordTrustOnlyTheDownload() {
        assertTrue(AudioMatch.same(analysed = null, opened = OpenedAudio(1, local = true), downloadedBytes = 1))
        assertFalse(AudioMatch.same(analysed = null, opened = OpenedAudio(1, local = false), downloadedBytes = null))
    }

    @Test
    fun beforeAnythingWasOpenedTheDownloadDecidesAndAStreamNeverSkips() {
        assertTrue(AudioMatch.same(analysed = 7, opened = null, downloadedBytes = 7))
        assertFalse(AudioMatch.same(analysed = 7, opened = null, downloadedBytes = 8))
        assertFalse(AudioMatch.same(analysed = 7, opened = null, downloadedBytes = null))
    }
}
