/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlin.test.Test
import kotlin.test.assertEquals

/** FIPS 180 / RFC 3174 vectors; the last one computed with Python hashlib. */
class Sha1Test {
    @Test
    fun knownVectors() {
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", Sha1.hex(ByteArray(0)))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Sha1.hex("abc".encodeToByteArray()))
        assertEquals(
            "84983e441c3bd26ebaae4aa1f95129e5e54670f1",
            Sha1.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
        assertEquals("34aa973cd4c4daa4f61eeb2bdbad27316534016f", Sha1.hex(ByteArray(1_000_000) { 'a'.code.toByte() }))
        assertEquals("ac2a264c8ec1f4232a40854e8239bc3a697ab1d2", Sha1.hex(ByteArray(768) { (it % 256).toByte() }))
    }

    @Test
    fun paddingBoundaries() {
        // 55, 56 and 64 bytes straddle the one-vs-two-block padding edge. Values from Python hashlib.
        val expected = mapOf(
            55 to "c1c8bbdc22796e28c0e15163d20899b65621d65a",
            56 to "c2db330f6083854c99d4b5bfb6e8f29f201be699",
            64 to "0098ba824b5c16427bd7a1122a5a442a25ec644d",
        )
        expected.forEach { (n, hex) -> assertEquals(hex, Sha1.hex(ByteArray(n) { 'a'.code.toByte() }), "len $n") }
    }
}
