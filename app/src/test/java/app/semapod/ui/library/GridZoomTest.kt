/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

class GridZoomTest {
    @Test
    fun pinchStepsScaleTheTileAndStopAtTheLimits() {
        var cell = LibraryLayout.DEFAULT_CELL_DP.toFloat()
        cell = LibraryLayout.zoomCell(cell, 1.5f)
        assertEquals(168f, cell, 0.01f)
        repeat(10) { cell = LibraryLayout.zoomCell(cell, 1.5f) }
        assertEquals(LibraryLayout.MAX_CELL_DP.toFloat(), cell, 0.01f)
        repeat(20) { cell = LibraryLayout.zoomCell(cell, 0.5f) }
        assertEquals(LibraryLayout.MIN_CELL_DP.toFloat(), cell, 0.01f)
    }

    @Test
    fun theDefaultLayoutKeepsTheOldTileWidth() {
        assertEquals(112, LibraryLayout().gridCellDp)
    }
}
