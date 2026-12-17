/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.listening

import app.semapod.sema.core.publisher.Chapter

/** An episode not finished yet, with the chapters it shows and how far it was played. */
data class Unfinished(val episodeId: Long, val positionMs: Long, val durationMs: Long?, val chapters: List<Chapter>)

/** A chapter to hear today, from where it was left. */
data class PlannedChapter(val episodeId: Long, val title: String, val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/** The Today strip (S4-08): unplayed chapters that together fill a usual sitting. */
object TodayPlan {
    private const val MIN_CHAPTER_MS = 60_000L
    const val MAX_CHAPTERS = 8

    /**
     * Takes the next unplayed chapter of each of [episodes] in turn, so the strip has variety but nobody is thrown
     * into the middle of a conversation: an episode whose next chapter doesn't fit is done. When nothing fits,
     * the first chapter alone is the plan. Chapters of one episode stay together in their order.
     */
    fun pick(episodes: List<Unfinished>, budgetMs: Long): List<PlannedChapter> {
        val next = episodes.map { ArrayDeque(unplayed(it)) }
        val picked = List(episodes.size) { mutableListOf<PlannedChapter>() }
        var left = budgetMs
        var count = 0
        var open = next.indices.filter { next[it].isNotEmpty() }
        while (open.isNotEmpty() && count < MAX_CHAPTERS) {
            open = open.filter { i ->
                val c = next[i].firstOrNull()?.takeIf { it.lengthMs <= left && count < MAX_CHAPTERS }
                if (c != null) {
                    picked[i] += next[i].removeFirst()
                    left -= c.lengthMs
                    count++
                }
                c != null
            }
        }
        return picked.flatten().ifEmpty { listOfNotNull(next.firstNotNullOfOrNull { it.firstOrNull() }) }
    }

    /** From the position on; a chapter begun is offered from there, its last minute is as good as heard. */
    private fun unplayed(e: Unfinished): List<PlannedChapter> = e.chapters.mapIndexedNotNull { i, c ->
        val title = c.title.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
        val end = c.endMs ?: e.chapters.getOrNull(i + 1)?.startMs ?: e.durationMs ?: return@mapIndexedNotNull null
        PlannedChapter(e.episodeId, title, maxOf(c.startMs, e.positionMs), end).takeIf { it.lengthMs >= MIN_CHAPTER_MS }
    }
}
