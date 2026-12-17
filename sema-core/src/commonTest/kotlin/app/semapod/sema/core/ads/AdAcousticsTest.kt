/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The shape measured in Kettle 23991's breaks (S3-01f), as frames: the show without music, a splice, two spots read
 * over a music bed with a splice between them, a music sting back into the show.
 */
class AdAcousticsTest {
    private val hop = 480L
    private val frame = 975L
    private val splice1 = TimeRange(60_000, 61_500)
    private val splice2 = TimeRange(120_000, 121_200)
    private val sting = 170_000L..172_000L

    private fun acoustics(durationMs: Long = 240_000, bed: (Long) -> Boolean = { it in 61_500L..170_000L }) =
        (0..(durationMs - frame) / hop).map { it * hop + frame / 2 }.let { centers ->
            Acoustics(
                hop,
                frame,
                speech = FloatArray(centers.size) { i ->
                    val t = centers[i]
                    when {
                        t in sting -> 0f
                        listOf(splice1, splice2).any { t >= it.startMs && t < it.endMs } -> 0f
                        else -> 0.9f
                    }
                },
                music = FloatArray(centers.size) { i ->
                    val t = centers[i]
                    when {
                        t in sting -> 0.9f
                        bed(t) -> 0.4f
                        else -> 0.01f
                    }
                },
                silences = listOf(splice1, splice2),
            )
        }

    @Test
    fun splicesAndStingsAreMarkers() {
        val marks = AdAcoustics.markers(acoustics())
        assertEquals(listOf(splice1, splice2), marks.take(2))
        val s = marks[2]
        assertTrue(s.startMs in 169_000..170_500 && s.endMs in 171_500..173_000, "sting at $s")
    }

    @Test
    fun aBedRegionIsCutAtItsMarkersAndItsEdgesSnapToThem() {
        val blocks = AdAcoustics.blocks(acoustics())
        assertEquals(2, blocks.size, "$blocks")
        assertEquals(splice1.endMs, blocks[0].startMs)
        assertEquals(splice2.startMs, blocks[0].endMs)
        assertEquals(splice2.endMs, blocks[1].startMs)
        assertTrue(blocks[1].endMs in 169_000..170_500, "second spot ends at the sting: ${blocks[1]}")
    }

    @Test
    fun withoutAMusicBedThereAreNoBlocksAndAShortBedIsNoSpot() {
        assertTrue(AdAcoustics.blocks(acoustics { false }).isEmpty())
        // 5 s of bed: smoothing blurs it to about 10 s; with no marker its edges move back in, too short for a spot.
        assertTrue(AdAcoustics.blocks(acoustics { it in 200_000L..205_000L }).none { it.startMs >= 180_000 })
    }

    private val score = { base: Float, cues: Set<String> -> base + if (cues.isEmpty()) 0f else 0.2f }

    @Test
    fun anAdTakesTheEdgesOfItsBlockAndAnUnfoundSpotWithACueBecomesAnAd() {
        val blocks = listOf(TimeRange(61_500, 120_000), TimeRange(121_200, 170_000))
        val read = AdSegment(64_000, 117_000, AdType.HOST_READ, "Acme", 0.7f, setOf("llm"))
        val ads = AdAcoustics.apply(listOf(read), blocks, { _, _ -> setOf("url") }, score)
        assertEquals(2, ads.size)
        assertEquals(
            AdSegment(61_500, 120_000, AdType.HOST_READ, "Acme", 0.8f, setOf("llm", AdAcoustics.SIGNAL)),
            ads[0],
        )
        assertEquals(TimeRange(121_200, 170_000), TimeRange(ads[1].startMs, ads[1].endMs))
        assertEquals(0.8f, ads[1].confidence, 1e-6f)
        assertEquals(setOf(AdAcoustics.SIGNAL, "cue:url"), ads[1].signals)
        // No cue in the second block: a bed alone (an intro over theme music) is not an ad.
        assertEquals(1, AdAcoustics.apply(listOf(read), blocks, { _, _ -> emptySet() }, score).size)
    }

    @Test
    fun anAdThatOnlyGrazesABlockKeepsItsEdges() {
        val credits = TimeRange(100_000, 130_000)
        val postRoll = AdSegment(60_000, 102_000, AdType.HOST_READ, "Acme", 0.85f, setOf("llm"))
        assertEquals(
            listOf(postRoll),
            AdAcoustics.apply(listOf(postRoll), listOf(credits), { _, _ ->
                emptySet()
            }, score),
        )
    }

    @Test
    fun twoAdsInOneBlockBecomeOne() {
        val block = TimeRange(0, 60_000)
        val a = AdSegment(2_000, 30_000, AdType.HOST_READ, "A", 0.7f, setOf("llm"))
        val b = AdSegment(31_000, 58_000, AdType.HOST_READ, "B", 0.6f, setOf("cue:url"))
        val one = AdAcoustics.apply(listOf(a, b), listOf(block), { _, _ -> emptySet() }, score).single()
        assertEquals(listOf(0L, 60_000L, 80L), listOf(one.startMs, one.endMs, (one.confidence * 100).toLong()))
        assertEquals("A, B", one.sponsor)
    }
}
