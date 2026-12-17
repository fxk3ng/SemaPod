/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
// BT.709's matrix, limited range, in 8-bit fixed point.
@file:Suppress("MagicNumber")

package app.semapod.feature.clips.video

import java.nio.ByteBuffer

/**
 * A video frame as encoders take it (S4-04): BT.709 limited range, 4:2:0. Little of an audiogram moves, so [update]
 * converts only the rows that changed and the rest stays.
 */
class YuvFrame(val width: Int, val height: Int) {
    init {
        require(width % 2 == 0 && height % 2 == 0) { "4:2:0 needs even sizes" }
    }

    val y = ByteArray(width * height)
    val u = ByteArray(width * height / 4)
    val v = ByteArray(width * height / 4)

    /** [argb] is [rows] full rows from [top]; both even. Alpha is ignored. */
    fun update(argb: IntArray, top: Int, rows: Int) {
        require(top % 2 == 0 && rows % 2 == 0) { "4:2:0 needs even rows" }
        for (row in 0 until rows) {
            for (x in 0 until width) {
                val p = argb[row * width + x]
                val luma = 47 * (p shr 16 and 0xFF) + 157 * (p shr 8 and 0xFF) + 16 * (p and 0xFF)
                y[(top + row) * width + x] = (16 + (luma + 128 shr 8)).toByte()
            }
        }
        for (row in 0 until rows step 2) for (x in 0 until width step 2) chroma(argb, top, row, x)
    }

    private fun chroma(argb: IntArray, top: Int, row: Int, x: Int) {
        val at = row * width + x
        val p0 = argb[at]
        val p1 = argb[at + 1]
        val p2 = argb[at + width]
        val p3 = argb[at + width + 1]
        val r = (p0 shr 16 and 0xFF) + (p1 shr 16 and 0xFF) + (p2 shr 16 and 0xFF) + (p3 shr 16 and 0xFF)
        val g = (p0 shr 8 and 0xFF) + (p1 shr 8 and 0xFF) + (p2 shr 8 and 0xFF) + (p3 shr 8 and 0xFF)
        val b = (p0 and 0xFF) + (p1 and 0xFF) + (p2 and 0xFF) + (p3 and 0xFF)
        val to = (top + row) / 2 * (width / 2) + x / 2
        // Sums of four pixels: two more bits to shift away.
        u[to] = (128 + (-26 * r - 86 * g + 112 * b + 512 shr 10)).toByte()
        v[to] = (128 + (112 * r - 102 * g - 10 * b + 512 shr 10)).toByte()
    }

    companion object {
        /** [src] ([width] wide) into an encoder's plane, whose rows and pixels may lie further apart. */
        fun copyPlane(src: ByteArray, width: Int, to: ByteBuffer, rowStride: Int, pixelStride: Int) {
            // With a gap, the bytes between are the other colour's: a row is read, filled in and put back whole, as
            // single bytes into a direct buffer are slow.
            val line = ByteArray((width - 1) * pixelStride + 1)
            for (row in 0 until src.size / width) {
                to.position(row * rowStride)
                if (pixelStride == 1) {
                    to.put(src, row * width, width)
                } else {
                    to.get(line)
                    for (x in 0 until width) line[x * pixelStride] = src[row * width + x]
                    to.position(row * rowStride)
                    to.put(line)
                }
            }
        }
    }
}
