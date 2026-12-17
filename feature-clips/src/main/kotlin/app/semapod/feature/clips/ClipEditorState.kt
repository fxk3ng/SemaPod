/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/**
 * The clip editor's edits (S5-14). [range] follows a drag live; [committed] changes when a drag ends or a button
 * moves an edge, and is what the edge words and the preview go by. [window] is the stretch the waveform shows: free
 * to zoom and pan (S5-14c), and moved along when a button puts an edge out of sight.
 */
@Stable
class ClipEditorState(initial: ClipRange, private val durationMs: Long) {
    var range by mutableStateOf(initial)
        private set
    var committed by mutableStateOf(initial)
        private set
    var window by mutableStateOf(ClipEdit.window(ClipView.WHOLE, initial, durationMs))
        private set
    var snap by mutableStateOf(true)
    var loop by mutableStateOf(false)
    var format by mutableStateOf<ClipFormat?>(null)
    var fadeInMs by mutableLongStateOf(0L)
    var fadeOutMs by mutableLongStateOf(0L)

    /** The fades chosen (S5-14c); with a fade an MP3 clip is encoded instead of copied (S5-21). */
    val fades: ClipFades get() = ClipFades(fadeInMs, fadeOutMs)

    /** S4-02: the player's sound on the clip instead of the episode's own. */
    var processed by mutableStateOf(false)

    /** S4-03: ads inside the clip are left out. */
    var skipAds by mutableStateOf(false)

    /** The clip as it is heard and made. */
    fun cut(data: ClipData, range: ClipRange = committed) = ClipCut(
        range = range,
        fades = fades,
        without = data.ads.takeIf { skipAds }.orEmpty(),
        sound = data.sound?.takeIf { processed },
    )

    /** Export progress 0–1 while a clip is made, else null. */
    var progress by mutableStateOf<Float?>(null)

    fun edge(edge: ClipEdge) = if (edge == ClipEdge.START) range.startMs else range.endMs

    /** A drag of one edge (live). */
    fun move(edge: ClipEdge, ms: Long) {
        range = when (edge) {
            ClipEdge.START -> ClipEdit.withStart(range, ms)
            ClipEdge.END -> ClipEdit.withEnd(range, ms, durationMs)
        }
    }

    /** A drag of the whole clip (live): its length stays. */
    fun shift(deltaMs: Long) {
        range = ClipViewport.shift(range, deltaMs, durationMs)
    }

    /**
     * A drag ended: snap the moved edge ([edge]; both when the clip moved as a whole, [edge] null) to a word edge
     * when asked and known, then commit.
     */
    fun release(edge: ClipEdge?, edges: List<ClipLine>) {
        if (snap && edges.isNotEmpty()) {
            if (edge != ClipEdge.END) move(ClipEdge.START, ClipEdit.snapStart(range.startMs, edges))
            if (edge != ClipEdge.START) move(ClipEdge.END, ClipEdit.snapEnd(range.endMs, edges))
        }
        committed = range
    }

    /** A button: exact, no snapping; the view follows the edge if it left it. */
    fun set(edge: ClipEdge, ms: Long) {
        move(edge, ms)
        committed = range
        window = ClipViewport.reveal(window, edge(edge), durationMs)
    }

    fun nudge(edge: ClipEdge, deltaMs: Long) = set(edge, edge(edge) + deltaMs)

    /** Pinch or zoom buttons: [factor] > 1 is closer, around [anchorMs] (the middle of the view by default). */
    fun zoom(factor: Double, anchorMs: Long = (window.startMs + window.endMs) / 2) {
        window = ClipViewport.zoom(window, factor, anchorMs, durationMs)
    }

    fun pan(deltaMs: Long) {
        window = ClipViewport.pan(window, deltaMs, durationMs)
    }

    /** Shows [view] of the clip: all of it, or a close-up of one edge. */
    fun show(view: ClipView) {
        window = ClipEdit.window(view, committed, durationMs)
    }

    /** Takes over how a kept clip was cut (S4-05). */
    fun take(kept: KeptClip) {
        fadeInMs = kept.fades.inMs
        fadeOutMs = kept.fades.outMs
        processed = kept.processed
        skipAds = kept.withoutAds
    }

    companion object {
        private const val LOOP = 5
        private const val FORMAT = 6
        private const val FADE_IN = 7
        private const val FADE_OUT = 8
        private const val PROCESSED = 9
        private const val SKIP_ADS = 10

        fun saver(durationMs: Long) = Saver<ClipEditorState, List<Any?>>(
            save = { s ->
                listOf(
                    s.range.startMs,
                    s.range.endMs,
                    s.window.startMs,
                    s.window.endMs,
                    s.snap,
                    s.loop,
                    s.format?.name,
                    s.fadeInMs,
                    s.fadeOutMs,
                    s.processed,
                    s.skipAds,
                )
            },
            restore = { v ->
                val (start, end, windowStart, windowEnd, snap) = v
                ClipEditorState(ClipRange(start as Long, end as Long), durationMs).also { s ->
                    s.window = ClipRange(windowStart as Long, windowEnd as Long)
                    s.snap = snap as Boolean
                    s.loop = v[LOOP] as Boolean
                    s.format = (v[FORMAT] as String?)?.let(ClipFormat::valueOf)
                    s.fadeInMs = v[FADE_IN] as Long
                    s.fadeOutMs = v[FADE_OUT] as Long
                    s.processed = v[PROCESSED] as Boolean
                    s.skipAds = v[SKIP_ADS] as Boolean
                }
            },
        )
    }
}
