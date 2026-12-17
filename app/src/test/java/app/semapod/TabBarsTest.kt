/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** S5-15: the tab bar leaves on a real scroll down, comes back on one up, and ignores jitter. */
class TabBarsTest {
    @Test
    fun aScrollDownHidesAndAScrollUpShows() {
        val bar = BarVisibility(THRESHOLD)
        bar.follow(-10f)
        assertTrue("jitter keeps it", bar.shown)
        bar.follow(-15f)
        assertFalse(bar.shown)
        bar.follow(10f)
        bar.follow(-5f)
        bar.follow(10f)
        assertFalse("a change of direction starts over", bar.shown)
        bar.follow(25f)
        assertTrue(bar.shown)
    }

    @Test
    fun switchedOffItStays() {
        val bar = BarVisibility(THRESHOLD)
        bar.enabled = false
        bar.follow(-100f)
        assertTrue(bar.shown)
    }

    @Test
    fun onlyWhatTheContentScrolledHidesItAndAPullAtTheTopShowsIt() {
        val bar = BarVisibility(THRESHOLD)
        val drag = NestedScrollSource.UserInput
        // A page that can't scroll: the drag down the content goes nowhere.
        bar.connection.onPostScroll(Offset.Zero, Offset(0f, -100f), drag)
        assertTrue(bar.shown)
        bar.connection.onPostScroll(Offset(0f, -100f), Offset.Zero, drag)
        assertFalse(bar.shown)
        // At the top: the list consumes nothing of the pull, which still brings the bar back.
        bar.connection.onPostScroll(Offset.Zero, Offset(0f, 100f), drag)
        assertTrue(bar.shown)
    }

    private companion object {
        const val THRESHOLD = 24f
    }
}
