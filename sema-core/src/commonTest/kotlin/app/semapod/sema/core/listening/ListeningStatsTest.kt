/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.listening

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListeningStatsTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private val utc: (Long) -> Long = { 0 }

    /** 1970-01-05 was a Monday. */
    private val monday = 4 * day

    private fun heard(startMs: Long, minutes: Long, episode: Long = 1, speed: Long = 0, ads: Long = 0) =
        Stretch(episode, startMs, startMs + minutes * min, minutes * min, speedMs = speed * min, adMs = ads * min)

    @Test
    fun aSittingIsWhatIsHeardWithoutALongBreak() {
        assertNull(ListeningStats.usualSessionMs(emptyList()))
        val sittings = listOf(20L, 30L, 40L, 50L, 1L, 60L).flatMapIndexed { i, m ->
            // In two episodes with 5 min between them; half the minutes each.
            val at = i * day
            listOf(heard(at, m / 2, 1), heard(at + (m / 2 + 5) * min, m - m / 2, 2))
        }
        assertEquals(40 * min, ListeningStats.usualSessionMs(sittings)) // the minute is no sitting
        assertNull(ListeningStats.usualSessionMs(sittings.take(8)))
    }

    @Test
    fun aFasterSpeedGetsMoreIntoASitting() {
        val sittings = (0 until 5).map { heard(it * day, 20, speed = 10) }
        assertEquals(30 * min, ListeningStats.usualSessionMs(sittings))
    }

    @Test
    fun theRhythmSplitsAtTheHourAndFollowsLocalTime() {
        val r = ListeningStats.rhythm(listOf(heard(monday + 17 * hour + 45 * min, 60)), utc)
        assertEquals(15 * min to 45 * min, r.cells[17] to r.cells[18])
        assertEquals(60 * min, r.cells.sum())
        assertEquals(0 to 18, r.busiest)
        // Two hours east, Sunday 23:30 is Monday 01:30.
        val east = ListeningStats.rhythm(listOf(heard(monday - 30 * min, 20)), { 2 * hour })
        assertEquals(0 to 1, east.busiest)
        assertNull(ListeningStats.rhythm(emptyList(), utc).busiest)
    }

    @Test
    fun theRecapHasSevenDaysAndTheSevenBefore() {
        val now = monday + 20 * hour
        val r = ListeningStats.recap(
            listOf(
                heard(monday - 13 * day, 10),
                heard(monday - 7 * day + 5 * hour, 25),
                heard(monday - 6 * day, 30, episode = 2, speed = 15, ads = 2),
                heard(monday - 10 * min, 40, episode = 3), // over midnight
            ),
            now,
            utc,
        )
        assertEquals(listOf(30 * min, 0, 0, 0, 0, 10 * min, 30 * min), r.days)
        assertEquals(70 * min to 35 * min, r.heardMs to r.beforeMs)
        assertEquals(17 * min, r.savedMs)
        assertEquals(listOf(3L to 40 * min, 2L to 30 * min), r.episodes)
    }

    @Test
    fun slowerPlaybackIsNotHeldAgainstTheTotal() {
        assertEquals(3 * min, Saved.of(-5 * min, min, 2 * min).totalMs)
    }
}
