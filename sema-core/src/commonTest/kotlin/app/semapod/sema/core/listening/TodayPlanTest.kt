/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.listening

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import kotlin.test.Test
import kotlin.test.assertEquals

class TodayPlanTest {
    private val min = 60_000L

    /** Chapters of the given lengths in minutes, named "a0", "a1"… */
    private fun episode(id: Long, name: String, vararg lengths: Long, at: Long = 0): Unfinished {
        val starts = lengths.runningFold(0L) { a, l -> a + l }
        return Unfinished(
            id,
            at * min,
            starts.last() * min,
            lengths.indices.map { Chapter(starts[it] * min, null, "$name$it", ChapterSource.AI) },
        )
    }

    private fun titles(budget: Long, vararg e: Unfinished) = TodayPlan.pick(e.toList(), budget * min).map { it.title }

    @Test
    fun episodesTakeTurnsAndKeepTheirOrder() {
        assertEquals(
            listOf("a0", "a1", "b0"),
            titles(30, episode(1, "a", 10, 10, 20), episode(2, "b", 10, 10)),
        )
    }

    @Test
    fun aChapterBegunGoesOnFromThereAndAHeardOneIsGone() {
        val plan = TodayPlan.pick(listOf(episode(1, "a", 10, 10, 10, at = 14)), 30 * min)
        assertEquals(listOf("a1" to 6 * min, "a2" to 10 * min), plan.map { it.title to it.lengthMs })
        assertEquals(14 * min, plan.first().startMs)
    }

    @Test
    fun nothingIsSkippedToFillTheRest() {
        assertEquals(listOf("a0"), titles(25, episode(1, "a", 10, 30, 5)))
    }

    @Test
    fun aLongChapterAloneIsStillAPlan() {
        assertEquals(listOf("a0"), titles(20, episode(1, "a", 45, 5)))
        assertEquals(emptyList(), titles(20))
    }

    @Test
    fun theStripStaysShort() {
        assertEquals(TodayPlan.MAX_CHAPTERS, titles(600, episode(1, "a", *LongArray(20) { 5 })).size)
    }
}
