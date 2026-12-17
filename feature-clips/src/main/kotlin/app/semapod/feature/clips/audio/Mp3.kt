/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
// MPEG audio frame headers: bit positions and tables are ISO/IEC 11172-3 / 13818-3 as written there.
@file:Suppress("MagicNumber")

package app.semapod.feature.clips.audio

/** Random access to bytes: the episode file on the phone, an array in tests (`ArraySource`). */
interface ByteSource {
    val size: Long

    /** Reads up to [length] bytes at [position]; returns how many were read, -1 at the end. */
    fun read(position: Long, into: ByteArray, offset: Int, length: Int): Int
}

/** Reads a [ByteSource] through one cached block: frame headers are 4 bytes, a read each would crawl. */
internal class BlockReader(private val source: ByteSource) {
    private val block = ByteArray(BLOCK)
    private var blockAt = -1L
    private var blockLen = 0

    /** The byte at [position] (0–255), or -1 past the end. */
    fun byte(position: Long): Int {
        if (position < 0 || position >= source.size) return -1
        if (blockAt < 0 || position < blockAt || position >= blockAt + blockLen) {
            blockAt = position
            blockLen = source.read(position, block, 0, BLOCK).coerceAtLeast(0)
        }
        val at = position - blockAt
        return if (at < blockLen) block[at.toInt()].toInt() and BYTE else -1
    }

    /** Four bytes at [position], big-endian, or null past the end. */
    fun int(position: Long): Int? {
        var v = 0
        for (i in 0 until INT_BYTES) {
            val b = byte(position + i)
            if (b < 0) return null
            v = (v shl BITS) or b
        }
        return v
    }

    fun ascii(position: Long, length: Int): String =
        String(CharArray(length) { (byte(position + it).coerceAtLeast(0)).toChar() })

    private companion object {
        const val BLOCK = 64 * 1024
        const val BYTE = 0xFF
        const val BITS = 8
        const val INT_BYTES = 4
    }
}

/** One MPEG-1/2/2.5 Layer III frame header (ISO/IEC 11172-3, 13818-3). */
data class Mp3Header(
    val versionBits: Int,
    val bitrateIndex: Int,
    val sampleRateIndex: Int,
    val padding: Boolean,
    val channelMode: Int,
    val crc: Boolean,
) {
    val mpeg1: Boolean get() = versionBits == V1
    val sampleRate: Int get() = RATES[sampleRateIndex] shr (
        if (mpeg1) {
            0
        } else if (versionBits == V2) {
            1
        } else {
            2
        }
        )
    val bitrateKbps: Int get() = (if (mpeg1) BITRATES_V1 else BITRATES_V2)[bitrateIndex]
    val samples: Int get() = if (mpeg1) SAMPLES_V1 else SAMPLES_V1 / 2
    val bytes: Int get() = (if (mpeg1) SLOTS_V1 else SLOTS_V1 / 2) * bitrateKbps / sampleRate + (if (padding) 1 else 0)
    val mono: Boolean get() = channelMode == MONO

    /** Where a Xing/Info tag sits in the frame: after the header, the CRC and the side information. */
    val xingOffset: Int get() = HEADER + (if (crc) 2 else 0) +
        if (mpeg1) (if (mono) 17 else 32) else (if (mono) 9 else 17)

    /** Same stream: version, sample rate and channel mode match (bitrate may differ, VBR). */
    fun sameStream(o: Mp3Header) =
        versionBits == o.versionBits && sampleRateIndex == o.sampleRateIndex && mono == o.mono

    fun encode(): Int = (SYNC shl SYNC_SHIFT) or (versionBits shl 19) or (LAYER3 shl 17) or
        ((if (crc) 0 else 1) shl 16) or (bitrateIndex shl 12) or (sampleRateIndex shl 10) or
        ((if (padding) 1 else 0) shl 9) or (channelMode shl 6)

    companion object {
        const val HEADER = 4
        private const val SYNC = 0x7FF
        private const val SYNC_SHIFT = 21
        private const val V1 = 3
        private const val V2 = 2
        private const val V25 = 0
        private const val LAYER3 = 1
        private const val MONO = 3
        private const val SAMPLES_V1 = 1152
        private const val SLOTS_V1 = 144_000
        private val RATES = intArrayOf(44_100, 48_000, 32_000)
        private val BITRATES_V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        private val BITRATES_V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)

        /** A Layer III header from its four bytes, or null (no sync, another layer, free or bad bitrate). */
        @Suppress("MagicNumber")
        fun parse(h: Int): Mp3Header? {
            val version = (h ushr 19) and 3
            val ok = (h ushr SYNC_SHIFT) and SYNC == SYNC && version in setOf(V1, V2, V25) &&
                (h ushr 17) and 3 == LAYER3 && ((h ushr 12) and 0xF) in 1..14 && ((h ushr 10) and 3) != 3
            return if (!ok) {
                null
            } else {
                Mp3Header(
                    versionBits = version,
                    bitrateIndex = (h ushr 12) and 0xF,
                    sampleRateIndex = (h ushr 10) and 3,
                    padding = (h ushr 9) and 1 == 1,
                    channelMode = (h ushr 6) and 3,
                    crc = (h ushr 16) and 1 == 0,
                )
            }
        }
    }
}
