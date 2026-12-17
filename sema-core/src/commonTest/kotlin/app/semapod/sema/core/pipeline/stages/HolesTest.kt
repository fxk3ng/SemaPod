/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class HolesTest {
    private fun words(vararg startsToEnds: Pair<Long, Long>) = startsToEnds.map { (s, e) -> Word("w", s, e, 0.8f) }

    @Test
    fun aHoleIsAStretchWithoutWordsAlsoAtTheEdges() {
        val found = Holes.find(words(5_000L to 5_500L, 6_000L to 6_400L, 12_000L to 12_300L), 20_000)
        assertEquals(listOf(TimeRange(0, 5_000), TimeRange(6_400, 12_000), TimeRange(12_300, 20_000)), found)
    }

    /** ML Kit only tells when words start: the one before the hole lasts to the one after it. */
    @Test
    fun aLongWordHidesNoHole() =
        assertEquals(listOf(TimeRange(2_000, 9_000)), Holes.find(words(1_000L to 9_000L, 9_000L to 9_400L), 10_000))

    @Test
    fun pausesAndLongMusicAreNoHoles() {
        assertEquals(emptyList(), Holes.find(words(0L to 1_000L, 4_900L to 5_000L, 90_000L to 90_500L), 91_000))
    }

    /** More holes than worth a second look: the longest win, and come in time order. */
    @Test
    fun theLongestHolesGoFirst() = runTest {
        val windows = AsrWindows.plan(40 * AsrWindows.WINDOW_MS, null)
        // Talk for 24 s of each window, for 20 s of every second one.
        val done = windows.associate { w ->
            val talk = if (w.idx % 2 == 0) 24 else 20
            w.idx to List(talk) { Word("w$it", w.own.startMs + it * 1_000L, w.own.startMs + it * 1_000L + 900, 0.8f) }
        }
        assertEquals((1 until 40 step 2).toList(), Holes.windows(windows, done, loud(windows)).map { it.idx })
    }

    private fun loud(windows: List<AsrWindows.Window>) = object : PcmSource {
        override val sampleRate = 16_000
        override val durationMs = windows.last().own.endMs

        override suspend fun read(range: TimeRange) =
            FloatArray(((range.endMs - range.startMs) * sampleRate / 1_000).toInt()) { 0.1f }
    }
}
