/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Parallel decode (speed-up, 2026-12-07): segments that seeked a little off still join into the original audio,
 * sample for sample; across a silent boundary, by their first presentation time.
 */
@RunWith(RobolectricTestRunner::class)
class SegmentJoinTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val segments = Segments(lengthUs = 60_000_000L) // 1-minute segments: 3½ min → 3 (the last 1½ min)

    /** Speech-like: noise bursts under a varying tone, 16-bit values; optionally silent in [quiet] (samples). */
    private fun audio(n: Int, quiet: IntRange? = null): ShortArray {
        val r = Random(7)
        return ShortArray(n) { i ->
            if (quiet != null && i in quiet) {
                0
            } else {
                val env = 0.3 + 0.3 * sin(2 * PI * i / 9_000.0)
                (
                    env * (0.5 * sin(2 * PI * (200 + i % 3_000 / 10.0) * i / RATE) + 0.5 * (r.nextFloat() - 0.5)) *
                        Short.MAX_VALUE
                    ).toInt().toShort()
            }
        }
    }

    /** Writes segment k as a decoder would: from its seek point (off by [errors] [k] samples) to its end. */
    private fun decode(x: ShortArray, plan: List<Segment>, errors: List<Int>, join: SegmentJoin): List<Long> =
        plan.mapIndexed { k, s ->
            val from = (s.fromUs * RATE / US).toInt() + errors[k]
            val until = minOf(x.size.toLong(), s.untilUs.coerceAtMost(Long.MAX_VALUE / RATE) * RATE / US).toInt()
            val bytes = ByteBuffer.allocate((until - from) * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(x, from, until - from)
            join.seg(k).writeBytes(bytes.array())
            from * US / RATE
        }

    private fun read(f: File): ShortArray {
        val shorts = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(shorts.remaining()).also { shorts.get(it) }
    }

    private fun joined(x: ShortArray, errors: List<Int>, ptsKnown: Boolean = true): ShortArray {
        val target = File(tmp.root, "1.pcm16")
        val plan = segments.plan(x.size * US / RATE)
        assertEquals(3, plan.size)
        val join = SegmentJoin(tmp.root, target, segments, plan)
        val pts = decode(x, plan, errors, join)
        val count = join.join(if (ptsKnown) pts else pts.map { -1L })
        assertEquals(x.size.toLong(), count)
        return read(target)
    }

    @Test
    fun segmentsThatSeekedOffJoinSampleExact() {
        val x = audio(210 * RATE.toInt())
        // Seeks land up to a few frames early or late; the timestamps are withheld, so only the audio can tell.
        assertArrayEquals(x, joined(x, errors = listOf(0, 1_153, -2_304, 517), ptsKnown = false))
    }

    @Test
    fun aSilentBoundaryJoinsByTheSegmentsTimestamp() {
        // Silent from 1:20 to 2:10: nothing to align on at the 2:00 boundary, so segment 2 goes by its timestamp.
        val x = audio(210 * RATE.toInt(), quiet = 80 * RATE.toInt() until 130 * RATE.toInt())
        assertArrayEquals(x, joined(x, errors = listOf(0, 333, 1_200, -700)))
    }

    /** S3-01j: the head (ten minutes and a second) in four pieces, the last one ending where segment 0 ends. */
    @Test
    fun theHeadIsPlannedAsSegmentZeroOfTheFullDecode() {
        val full = Segments().plan(9_080_000_000L)
        assertEquals(15, full.size) // 151 min: the last segment takes the remaining 11 min
        assertEquals(Segment(0, 601_000_000L), full.first())
        assertEquals(Long.MAX_VALUE, full.last().untilUs)
        val head = Segments(150_000_000L).plan(full.first().untilUs, full.first().untilUs)
        assertEquals(
            listOf(
                Segment(0, 151_000_000L),
                Segment(115_000_000L, 301_000_000L),
                Segment(265_000_000L, 451_000_000L),
                Segment(415_000_000L, 601_000_000L),
            ),
            head,
        )
    }

    private companion object {
        const val RATE = 16_000L
        const val US = 1_000_000L
    }
}
