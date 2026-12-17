/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

/** Which chapters an episode shows: the user's own, else the publisher's listed ones, else the AI's. */
object ChapterPrecedence {
    fun effective(user: List<Chapter>, publisher: List<Chapter>, ai: List<Chapter>): List<Chapter> =
        user.ifEmpty { publisher.filter { it.toc } }.ifEmpty { ai }.sortedBy { it.startMs }

    /** Index of the chapter playing at [ms] in start-sorted [chapters]; -1 before the first or when empty. */
    fun indexAt(chapters: List<Chapter>, ms: Long): Int = chapters.indexOfLast { it.startMs <= ms }
}
