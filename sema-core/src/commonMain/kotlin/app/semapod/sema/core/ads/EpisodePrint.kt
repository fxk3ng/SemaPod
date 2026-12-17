/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * S5-71 (ADR-034): the analysed copy's landmarks, thinned ([StreamMatch.thin]), and how long that copy is; stored by
 * SPOTS as [StreamMatch.PRINT_KEY]. Stored as frame deltas (varints), then the hashes as 3 bytes each, in Base64.
 */
class EpisodePrint(val durationMs: Long, val prints: Prints) {
    @OptIn(ExperimentalEncodingApi::class)
    fun encode(): String {
        val p = StreamMatch.thin(prints)
        val out = ByteList()
        var previous = 0
        for (i in 0 until p.size) {
            varint(out, p.frames[i] - previous)
            previous = p.frames[i]
        }
        for (i in 0 until p.size) {
            val h = p.hashes[i]
            out.add(h and BYTE)
            out.add((h ushr BYTE_BITS) and BYTE)
            out.add((h ushr (2 * BYTE_BITS)) and BYTE)
        }
        return "$durationMs;${p.size};" + Base64.encode(out.toArray())
    }

    private fun varint(out: ByteList, value: Int) {
        var v = value
        while (v >= VARINT_MORE) {
            out.add((v and VARINT_PAYLOAD) or VARINT_MORE)
            v = v ushr VARINT_BITS
        }
        out.add(v)
    }

    private class ByteList {
        private var data = ByteArray(INITIAL)
        private var size = 0

        fun add(v: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = v.toByte()
        }

        fun toArray() = data.copyOf(size)
    }

    companion object {
        /** Unreadable payloads are no print. */
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(payload: String?): EpisodePrint? = payload?.let { text ->
            runCatching {
                val (duration, count, data) = text.split(';', limit = 3)
                val n = count.toInt()
                val bytes = Base64.decode(data)
                val frames = IntArray(n)
                var at = 0
                var frame = 0
                for (i in 0 until n) {
                    var v = 0
                    var shift = 0
                    while (true) {
                        val b = bytes[at++].toInt() and BYTE
                        v = v or ((b and VARINT_PAYLOAD) shl shift)
                        if (b and VARINT_MORE == 0) break
                        shift += VARINT_BITS
                    }
                    frame += v
                    frames[i] = frame
                }
                val hashes = IntArray(n) { i ->
                    val o = at + i * HASH_BYTES
                    (bytes[o].toInt() and BYTE) or ((bytes[o + 1].toInt() and BYTE) shl BYTE_BITS) or
                        ((bytes[o + 2].toInt() and BYTE) shl (2 * BYTE_BITS))
                }
                EpisodePrint(duration.toLong(), Prints(hashes, frames))
            }.getOrNull()
        }

        private const val BYTE = 0xFF
        private const val BYTE_BITS = 8
        private const val HASH_BYTES = 3
        private const val VARINT_PAYLOAD = 0x7F
        private const val VARINT_MORE = 0x80
        private const val VARINT_BITS = 7
        private const val INITIAL = 4_096
    }
}
