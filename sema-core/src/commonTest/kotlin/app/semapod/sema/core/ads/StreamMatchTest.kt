/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S5-71: two fills of one episode, with other inserted ads, matched by sound. */
class StreamMatchTest {
    private val fs = 16_000

    /** Three random tones, new every 100 ms of [seed]'s own time: deterministic "audio" per seed. */
    private fun tone(seed: Int, i: Long): Float {
        val r = Random(seed * 1_000_003 + (i / (fs / 10)).toInt())
        return 0.1f * (0 until 3).sumOf { sin(2 * PI * (200.0 + r.nextDouble() * 3_600) * i / fs) }.toFloat()
    }

    /** A part of a fill: [ms] of [seed]'s audio from [fromMs] of it. */
    private data class Part(val seed: Int, val fromMs: Long, val ms: Long)

    private fun fill(vararg parts: Part) = object : PcmSource {
        override val sampleRate = fs
        override val durationMs = parts.sumOf { it.ms }

        override suspend fun read(range: TimeRange): FloatArray {
            val from = range.startMs * fs / 1_000
            val to = minOf(range.endMs, durationMs) * fs / 1_000
            return FloatArray((to - from).coerceAtLeast(0).toInt()) { k ->
                var i = from + k
                var out = 0f
                for (p in parts) {
                    val n = p.ms * fs / 1_000
                    if (i < n) {
                        out = tone(p.seed, p.fromMs * fs / 1_000 + i)
                        break
                    }
                    i -= n
                }
                out
            }
        }
    }

    private val show = 1
    private val minute = 60_000L

    /** The analysed copy: 4 min of the show, a 30 s ad, 4 more min. */
    private val analysed = fill(Part(show, 0, 4 * minute), Part(9, 0, 30_000), Part(show, 4 * minute, 4 * minute))

    /** The stream: a 20.013 s pre-roll (off the frame grid), the same 4 min, a 45 s ad, the same 4 min. */
    private val stream = fill(
        Part(7, 0, 20_013),
        Part(show, 0, 4 * minute),
        Part(8, 0, 45_000),
        Part(show, 4 * minute, 4 * minute),
    )

    private suspend fun print(p: PcmSource) = EpisodePrint(p.durationMs, Landmarks.of(p))

    private fun near(expected: Long, actual: Long, slack: Long = 1_500) =
        assertTrue(abs(expected - actual) <= slack, "expected about $expected, got $actual")

    @Test
    fun theShowsAudioIsFoundAroundOtherInsertedAds() = runTest {
        val map = StreamMatch.align(print(analysed), Landmarks.of(stream), stream.durationMs, 1L, complete = true)
        assertEquals(2, map.pieces.size, "pieces: ${map.pieces}")
        val (a, b) = map.pieces
        near(20_013, a.startMs)
        near(20_013, a.shiftMs, slack = 64)
        near(20_013 + 4 * minute, a.endMs)
        near(20_013 + 4 * minute + 45_000, b.startMs)
        near(20_013 + 45_000 - 30_000, b.shiftMs, slack = 64)

        // The stream's own ads: the pre-roll, and the 45 s that took the analysed 30 s ad's place.
        val ads = map.ads(listOf(TimeRange(4 * minute, 4 * minute + 30_000)), { it }, { _, r -> r }, { it })
        val own = map.gaps.mapNotNull { StreamMatch.inserted(it, emptyList()) }
        assertEquals(2, own.size, "inserted: $own")
        near(0, own[0].startMs, slack = 1_200)
        near(20_013, own[0].endMs)
        near(20_013 + 4 * minute, own[1].startMs)
        near(20_013 + 4 * minute + 45_000, own[1].endMs)
        // Never into the show's audio.
        assertTrue(own[1].startMs >= a.endMs && own[1].endMs <= b.startMs)
        // The analysed ad isn't in the stream (its spot isn't), so only the stream's own two are left.
        assertEquals(own, ads)
    }

    @Test
    fun aHostReadMovesWithTheShowsAudio() = runTest {
        val map = StreamMatch.align(print(analysed), Landmarks.of(stream), stream.durationMs, 1L, complete = true)
        // A read inside the show's audio after the analysed ad: at 6 min in the analysed copy.
        val read = TimeRange(6 * minute, 6 * minute + 40_000)
        val moved = assertNotNull(map.streamRange(read))
        near(6 * minute + 20_013 + 15_000, moved.startMs, slack = 100)
        near(moved.startMs + 40_000, moved.endMs, slack = 100)
    }

    @Test
    fun aStreamOfAnotherEpisodeMatchesNothing() = runTest {
        val other = fill(Part(5, 0, 6 * minute))
        val map = StreamMatch.align(print(analysed), Landmarks.of(other), other.durationMs, 1L, complete = true)
        assertTrue(map.pieces.isEmpty(), "pieces: ${map.pieces}")
        assertNull(map.streamRange(TimeRange(minute, 2 * minute)))
        assertTrue(map.ads(listOf(TimeRange(minute, 2 * minute)), { it }, { _, r -> r }, { it }).isEmpty())
    }

    @Test
    fun aStartOfTheStreamIsMatchedAsFarAsItGoes() = runTest {
        val start = fill(Part(7, 0, 20_013), Part(show, 0, 3 * minute))
        val map = StreamMatch.align(print(analysed), Landmarks.of(start), start.durationMs, 1L, complete = false)
        assertEquals(1, map.pieces.size)
        // No gap after the last piece of an incomplete stream: what follows isn't known yet.
        assertEquals(1, map.gaps.size)
        assertNull(map.streamRange(TimeRange(5 * minute, 5 * minute + 30_000)))
    }

    @Test
    fun aGapOfEqualLengthIsAnAdOnlyWhereTheAnalysedCopyHadOne() {
        val gap = Gap(TimeRange(100_000, 130_000), TimeRange(80_000, 110_000))
        assertNull(StreamMatch.inserted(gap, emptyList()))
        assertEquals(
            TimeRange(101_000, 129_000),
            StreamMatch.inserted(gap, listOf(TimeRange(80_000, 110_000))),
        )
        // Too short to be an ad.
        assertNull(StreamMatch.inserted(Gap(TimeRange(0, 4_000), TimeRange(0, 0)), emptyList()))
    }

    /** A start that grows in steps has the landmarks one pass over the whole would have. */
    @Test
    fun growingPrintsAreThoseOfOnePass() = runTest {
        val whole = fill(Part(7, 0, 20_013), Part(show, 0, 3 * minute))
        val growing = GrowingPrints()
        for (ms in listOf(40_000L, 41_000L, 97_777L, whole.durationMs)) {
            growing.extend(
                object : PcmSource by whole {
                    override val durationMs = ms
                },
            )
        }
        val one = StreamMatch.thin(Landmarks.of(whole))
        val step = growing.prints
        assertEquals(whole.durationMs, growing.doneMs)
        assertEquals(
            one.frames.toList().zip(one.hashes.toList()).toSet(),
            step.frames.toList().zip(step.hashes.toList()).toSet(),
        )
        assertEquals(one.size, step.size)
    }

    @Test
    fun printAndMapSurviveTheirStorage() = runTest {
        val p = print(fill(Part(show, 0, minute)))
        val back = assertNotNull(EpisodePrint.decode(p.encode()))
        val thin = StreamMatch.thin(p.prints)
        assertEquals(p.durationMs, back.durationMs)
        assertTrue(thin.hashes.contentEquals(back.prints.hashes))
        assertTrue(thin.frames.contentEquals(back.prints.frames))
        assertNull(EpisodePrint.decode("nonsense"))

        val map = StreamMap(
            42,
            60_000,
            false,
            listOf(Piece(1_000, 50_000, 900)),
            listOf(Gap(TimeRange(0, 1_000), TimeRange(0, 100))),
        )
        assertEquals(map, StreamMap.decode(map.encode()))
        assertNull(StreamMap.decode("{"))
    }
}
