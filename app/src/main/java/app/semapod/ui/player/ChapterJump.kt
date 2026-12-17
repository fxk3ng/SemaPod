/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import app.semapod.sema.core.publisher.Chapter

/** Previous and next chapter from a position, as the chapter buttons and the cover swipe use them (S5-24). */
internal object ChapterJump {
    /** Within this much of a chapter's start, "previous" goes to the chapter before; later, to its own start. */
    const val RESTART_MS = 3_000L

    fun previous(chapters: List<Chapter>, positionMs: Long): Long? {
        val i = chapters.indexAt(positionMs) { it.startMs }
        if (i < 0) return null
        val chapter = chapters[i]
        return if (positionMs - chapter.startMs > RESTART_MS || i == 0) chapter.startMs else chapters[i - 1].startMs
    }

    fun next(chapters: List<Chapter>, positionMs: Long): Long? {
        val i = chapters.indexAt(positionMs) { it.startMs }
        if (i < 0) return chapters.firstOrNull()?.startMs?.takeIf { it > positionMs }
        return chapters.getOrNull(i + 1)?.startMs
    }
}
