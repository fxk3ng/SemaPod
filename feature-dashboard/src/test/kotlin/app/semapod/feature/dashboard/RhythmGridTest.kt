/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.dashboard

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RhythmGridTest {
    @Test
    fun aMinuteIsTellableFromNothingAndTheMostIsFullColour() {
        assertEquals(Color.White, shade(0, 100, Color.White, Color.Blue))
        assertEquals(Color.White, shade(0, 0, Color.White, Color.Blue))
        assertNotEquals(Color.White, shade(1, 10_000, Color.White, Color.Blue))
        assertEquals(Color.Blue, shade(100, 100, Color.White, Color.Blue))
    }
}
