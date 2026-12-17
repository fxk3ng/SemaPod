/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class YuvFrameTest {
    private fun of(rgb: Int): List<Int> = YuvFrame(2, 2).run {
        update(IntArray(4) { rgb }, 0, 2)
        listOf(y[0], u[0], v[0]).map { it.toInt() and 0xFF }
    }

    /** BT.709, limited range: the standard's values for the primaries. */
    @Test
    fun coloursAreBt709() {
        assertEquals(listOf(16, 128, 128), of(0x000000))
        assertEquals(listOf(235, 128, 128), of(0xFFFFFF))
        listOf(0xFF0000 to listOf(63, 102, 240), 0x00FF00 to listOf(173, 42, 26), 0x0000FF to listOf(32, 240, 118))
            .forEach { (rgb, want) ->
                of(rgb).zip(want) { a, b -> assertEquals("%06x".format(rgb), b.toDouble(), a.toDouble(), 1.0) }
            }
    }

    @Test
    fun onlyTheGivenRowsChange() {
        val f = YuvFrame(4, 6)
        f.update(IntArray(8) { 0xFFFFFF }, 2, 2)
        assertEquals(listOf(0, 0, 235, 235, 0, 0), List(6) { f.y[it * 4].toInt() and 0xFF })
        assertEquals(listOf(0, 128, 0), List(3) { f.u[it * 2].toInt() and 0xFF })
    }

    @Test
    fun planesWithGapsAreFilledInPlace() {
        val to = ByteBuffer.allocate(12)
        YuvFrame.copyPlane(byteArrayOf(1, 2, 3, 4), 2, to, rowStride = 6, pixelStride = 2)
        assertArrayEquals(byteArrayOf(1, 0, 2, 0, 0, 0, 3, 0, 4, 0, 0, 0), to.array())
        val packed = ByteBuffer.allocate(6)
        YuvFrame.copyPlane(byteArrayOf(1, 2, 3, 4), 2, packed, rowStride = 3, pixelStride = 1)
        assertArrayEquals(byteArrayOf(1, 2, 0, 3, 4, 0), packed.array())
    }
}
