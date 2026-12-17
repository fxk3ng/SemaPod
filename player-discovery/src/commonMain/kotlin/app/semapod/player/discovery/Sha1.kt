/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // FIPS 180-4 constants

package app.semapod.player.discovery

/**
 * SHA-1 (FIPS 180-4), only for Podcast Index request signing, which the API defines as sha1(key+secret+date).
 * Not used for anything security-relevant on our side. Kept in commonMain to avoid a crypto dependency.
 */
internal object Sha1 {
    fun hex(input: ByteArray): String =
        digest(input).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    fun digest(input: ByteArray): ByteArray {
        val h = intArrayOf(0x67452301, 0xEFCDAB89.toInt(), 0x98BADCFE.toInt(), 0x10325476, 0xC3D2E1F0.toInt())
        val padded = pad(input)
        val w = IntArray(80)
        for (block in padded.indices step 64) {
            for (t in 0 until 16) {
                val i = block + t * 4
                w[t] =
                    (padded[i].u() shl 24) or (padded[i + 1].u() shl 16) or (padded[i + 2].u() shl 8) or
                    padded[i + 3].u()
            }
            for (t in 16 until 80) w[t] = (w[t - 3] xor w[t - 8] xor w[t - 14] xor w[t - 16]).rotateLeft(1)
            compress(h, w)
        }
        return ByteArray(20) { (h[it / 4] ushr (24 - (it % 4) * 8)).toByte() }
    }

    private fun compress(h: IntArray, w: IntArray) {
        var a = h[0]
        var b = h[1]
        var c = h[2]
        var d = h[3]
        var e = h[4]
        for (t in 0 until 80) {
            val (f, k) = when (t / 20) {
                0 -> ((b and c) or (b.inv() and d)) to 0x5A827999
                1 -> (b xor c xor d) to 0x6ED9EBA1
                2 -> ((b and c) or (b and d) or (c and d)) to 0x8F1BBCDC.toInt()
                else -> (b xor c xor d) to 0xCA62C1D6.toInt()
            }
            val temp = a.rotateLeft(5) + f + e + k + w[t]
            e = d
            d = c
            c = b.rotateLeft(30)
            b = a
            a = temp
        }
        h[0] += a
        h[1] += b
        h[2] += c
        h[3] += d
        h[4] += e
    }

    /** Message + 0x80 + zeros + 64-bit big-endian bit length, to a multiple of 64 bytes. */
    private fun pad(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8
        val total = ((input.size + 8) / 64 + 1) * 64
        val out = input.copyOf(total)
        out[input.size] = 0x80.toByte()
        for (i in 0 until 8) out[total - 1 - i] = (bitLen ushr (8 * i)).toByte()
        return out
    }

    private fun Byte.u() = toInt() and 0xFF
}
