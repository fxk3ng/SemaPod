/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

/** The waveform's view of the episode (S5-14c): zooming and panning it, and moving the clip as a whole. */
object ClipViewport {
    /**
     * The view zoomed by [factor] (> 1 closer) around [anchorMs], which stays where it is on screen (S5-14c). At
     * least [ClipEdit.MIN_VIEW_MS], at most the episode, and inside it.
     */
    fun zoom(view: ClipRange, factor: Double, anchorMs: Long, durationMs: Long): ClipRange {
        val length = (view.lengthMs / factor).toLong().coerceIn(minOf(ClipEdit.MIN_VIEW_MS, durationMs), durationMs)
        val at = (anchorMs - view.startMs).toDouble() / view.lengthMs.coerceAtLeast(1)
        return place((anchorMs - at * length).toLong(), length, durationMs)
    }

    /** The view moved by [deltaMs], inside the episode. */
    fun pan(view: ClipRange, deltaMs: Long, durationMs: Long): ClipRange =
        place(view.startMs + deltaMs, view.lengthMs, durationMs)

    /** The clip moved by [deltaMs] as a whole, its length kept, inside the episode. */
    fun shift(range: ClipRange, deltaMs: Long, durationMs: Long): ClipRange =
        place(range.startMs + deltaMs, range.lengthMs, durationMs)

    /** The view moved just enough to show [ms] with a margin of a tenth of the view; unchanged when it shows. */
    fun reveal(view: ClipRange, ms: Long, durationMs: Long): ClipRange {
        val margin = view.lengthMs / MARGIN_PARTS
        return when {
            ms < view.startMs + margin -> pan(view, ms - margin - view.startMs, durationMs)
            ms > view.endMs - margin -> pan(view, ms + margin - view.endMs, durationMs)
            else -> view
        }
    }

    private fun place(startMs: Long, lengthMs: Long, durationMs: Long): ClipRange {
        val length = lengthMs.coerceAtMost(durationMs)
        val start = startMs.coerceIn(0, durationMs - length)
        return ClipRange(start, start + length)
    }

    private const val MARGIN_PARTS = 10
}
