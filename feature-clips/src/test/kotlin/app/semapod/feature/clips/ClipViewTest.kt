/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import org.junit.Assert.assertEquals
import org.junit.Test

/** S5-14c: zooming, panning, moving the clip as a whole, and the playhead's clock. */
class ClipViewTest {
    private val hour = 3_600_000L

    @Test
    fun zoomKeepsTheAnchorWhereItIs() {
        val v = ClipViewport.zoom(ClipRange(10_000, 50_000), 2.0, anchorMs = 20_000, durationMs = hour)
        assertEquals(ClipRange(15_000, 35_000), v)
        // The anchor sat at a quarter of the view before and does after.
        assertEquals(0.25, (20_000 - v.startMs).toDouble() / v.lengthMs, 1e-9)
    }

    @Test
    fun zoomStopsAtTwoSecondsAndAtTheWholeEpisode() {
        assertEquals(2_000L, ClipViewport.zoom(ClipRange(0, 4_000), 100.0, 1_000, hour).lengthMs)
        assertEquals(ClipRange(0, 60_000), ClipViewport.zoom(ClipRange(10_000, 50_000), 0.01, 20_000, 60_000))
    }

    @Test
    fun panAndShiftStayInsideTheEpisode() {
        assertEquals(ClipRange(0, 10_000), ClipViewport.pan(ClipRange(5_000, 15_000), -9_000, hour))
        assertEquals(ClipRange(50_000, 60_000), ClipViewport.shift(ClipRange(40_000, 50_000), 30_000, 60_000))
        assertEquals(ClipRange(12_000, 42_000), ClipViewport.shift(ClipRange(10_000, 40_000), 2_000, hour))
    }

    @Test
    fun revealMovesTheViewOnlyWhenTheEdgeLeftIt() {
        val v = ClipRange(10_000, 20_000)
        assertEquals(v, ClipViewport.reveal(v, 15_000, hour))
        assertEquals(ClipRange(16_000, 26_000), ClipViewport.reveal(v, 25_000, hour))
    }

    @Test
    fun aClipMovedAsAWholeSnapsBothEdges() {
        val s = ClipEditorState(ClipRange(10_000, 20_000), hour)
        s.shift(1_000)
        assertEquals(ClipRange(11_000, 21_000), s.range)
        s.release(null, listOf(ClipLine(11_300, 11_800, "a"), ClipLine(20_000, 20_500, "b")))
        assertEquals(ClipRange(11_180, 20_620), s.committed)
    }

    @Test
    fun theClockRunsSmoothlyBetweenStepsAndJumpsOnASeek() {
        val c = SmoothClock()
        assertEquals(1_000L, c.at(1_000, 0))
        // The player reports the same position for a while: the playhead runs on in real time.
        assertEquals(1_016L, c.at(1_000, 16), 2L)
        val later = c.at(1_000, 32)
        assertEquals(true, later in 1_025L..1_032L)
        // A loop back to the start: it follows at once.
        assertEquals(500L, c.at(500, 48))
    }

    private fun assertEquals(expected: Long, actual: Long, tolerance: Long) =
        assertEquals(expected.toDouble(), actual.toDouble(), tolerance.toDouble())
}
