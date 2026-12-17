/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import kotlin.test.Test
import kotlin.test.assertEquals

class AsrWindowsTest {
    @Test
    fun windowsOwnDisjointRangesWithOverlappingFeedsAndSkipSilence() {
        val all = AsrWindows.plan(95_000, speech = null)
        assertEquals(4, all.size)
        assertEquals(TimeRange(90_000, 95_000), all.last().own)
        assertEquals(listOf(0L, 28_000L, 58_000L, 88_000L), all.map { it.feedFromMs })
        assertEquals(listOf(32_000L, 62_000L, 92_000L, 95_000L), all.map { it.readUntilMs })
        assertEquals(all.zipWithNext().map { (a, b) -> a.own.endMs == b.own.startMs }, List(3) { true })

        // Speech only up to 55 s and again from 100 s: the 60–90 s window has nothing to hear.
        val speech = listOf(TimeRange(0, 55_000), TimeRange(100_000, 120_000))
        assertEquals(listOf(0, 1, 3), AsrWindows.plan(120_000, speech).map { it.idx })
    }

    @Test
    fun midpointOwnershipAndBoundaryDedupKeepEachWordOnce() {
        val (w0, w1) = AsrWindows.plan(60_000, null)
        // "boundary" straddles 30 s: midpoint 30 050 → owned by window 1 only.
        val pass0 = listOf(word("before", 29_000, 29_700), word("boundary", 29_800, 30_300))
        val pass1 = listOf(word("boundary", 29_800, 30_300), word("after", 30_400, 30_900))
        val merged = AsrWindows.merge(listOf(AsrWindows.owned(pass0, w0), AsrWindows.owned(pass1, w1)))
        assertEquals(listOf("before", "boundary", "after"), merged.map { it.text })

        // Jitter: the second pass puts the same word 120 ms earlier, so both windows claim it → de-duplicated.
        val jitter0 = listOf(word("Hello,", 29_850, 30_100))
        val jitter1 = listOf(word("hello", 29_970, 30_250), word("world", 30_300, 30_700))
        val merged2 = AsrWindows.merge(listOf(AsrWindows.owned(jitter0, w0), AsrWindows.owned(jitter1, w1)))
        assertEquals(listOf("Hello,", "world"), merged2.map { it.text })

        // A genuinely repeated word ("very very") further apart is kept.
        val repeat = listOf(listOf(word("very", 10_000, 10_300), word("very", 10_400, 10_700)))
        assertEquals(2, AsrWindows.merge(repeat).size)
    }

    private fun word(t: String, s: Long, e: Long) = Word(t, s, e, 0.9f)
}
