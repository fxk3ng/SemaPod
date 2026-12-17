/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueMoveTest {
    @Test
    fun movesLikeThePlayersMoveMediaItem() {
        val q = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), q.moved(0, 2))
        assertEquals(listOf("d", "a", "b", "c"), q.moved(3, 0))
        assertEquals(q, q.moved(1, 1))
        assertEquals(q, q.moved(1, 9)) // out of range: unchanged
    }
}
