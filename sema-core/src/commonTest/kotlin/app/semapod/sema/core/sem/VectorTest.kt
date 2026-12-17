/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sem

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class VectorTest {
    @Test
    fun normalisesAndComputesCosine() {
        val a = Vector.of(floatArrayOf(3f, 4f))
        assertEquals(0.6f, a[0], EPS)
        assertEquals(0.8f, a[1], EPS)
        assertEquals(1f, a cosine a, EPS)
        assertEquals(0f, a cosine Vector.of(floatArrayOf(-4f, 3f)), EPS)
        assertEquals(-1f, a cosine Vector.of(floatArrayOf(-3f, -4f)), EPS)
        assertEquals(0f, Vector.of(floatArrayOf(0f, 0f)) cosine a, EPS)
        assertFailsWith<IllegalArgumentException> { a cosine Vector.of(floatArrayOf(1f, 2f, 3f)) }
        assertFailsWith<IllegalArgumentException> { Vector.of(floatArrayOf(1f, Float.NaN)) }
    }

    @Test
    fun bytesRoundTripBitExactLittleEndian() {
        val v = Vector.of(floatArrayOf(1f, 0f))
        // 1.0f = 0x3F800000, little-endian on disk.
        assertEquals(listOf(0, 0, -128, 63, 0, 0, 0, 0), v.toBytes().map { it.toInt() })
        val rnd = Random(7)
        repeat(20) {
            val r = Vector.of(FloatArray(384) { rnd.nextFloat() * 2 - 1 })
            assertEquals(r, Vector.fromBytes(r.toBytes()))
        }
        assertFailsWith<IllegalArgumentException> { Vector.fromBytes(ByteArray(6)) }
    }

    @Test
    fun topKMatchesFullSort() {
        val rnd = Random(3)
        val scores = List(1_000) { rnd.nextFloat() }
        val top = TopK<Int>(10)
        scores.forEachIndexed { i, s -> top.offer(s, i) }
        val expected = scores.withIndex().sortedByDescending { it.value }.take(10).map { it.index }
        assertEquals(expected, top.result().map { it.second })
        val small = TopK<String>(5).apply { offer(0.1f, "a") }
        assertEquals(listOf("a"), small.result().map { it.second })
        assertTrue(abs(top.result().first().first - scores.max()) < EPS)
    }

    private companion object {
        const val EPS = 1e-6f
    }
}
