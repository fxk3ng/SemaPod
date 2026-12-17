/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.mp3

import java.io.IOException

/**
 * LAME, CBR at [kbps], at the input's own rate (S5-21). [quality] is LAME's 0 (best, slowest) to 9; 2 is its
 * "-h". Mono stays mono; two channels are joint stereo. Not thread-safe; one clip at a time.
 */
class LameEncoder(rate: Int, override val channels: Int, kbps: Int, quality: Int = QUALITY) : Mp3Encoder {
    private var handle: Long

    init {
        require(channels == 1 || channels == 2) { "LAME takes one or two channels, not $channels" }
        handle = nativeOpen(rate, channels, kbps, quality)
        if (handle == 0L) throw IOException("LAME refused $rate Hz, $channels ch, $kbps kbps")
    }

    /** The rate of the MP3: the input's, unless MPEG has no such rate. */
    val outRate: Int get() = nativeOutRate(live())

    override fun encode(pcm: ShortArray): ByteArray {
        val frames = pcm.size / channels
        val out = ByteArray(frames * 5 / 4 + SLACK)
        return out.upTo(nativeEncode(live(), pcm, frames, channels, out), "encode")
    }

    override fun flush(): ByteArray = ByteArray(SLACK).let { it.upTo(nativeFlush(live(), it), "flush") }

    override fun infoFrame(): ByteArray = ByteArray(MAX_FRAME).let {
        it.upTo(nativeInfoFrame(live(), it), "info frame")
    }

    override fun close() {
        nativeClose(handle)
        handle = 0
    }

    private fun live(): Long = handle.takeIf { it != 0L } ?: throw IllegalStateException("encoder closed")

    private fun ByteArray.upTo(n: Int, what: String): ByteArray {
        if (n < 0) throw IOException("LAME $what failed ($n)")
        return copyOf(n)
    }

    companion object {
        const val QUALITY = 2

        /** LAME's own bound for an output buffer: 1.25 × samples + 7200 bytes. */
        private const val SLACK = 7200

        /** The largest MP3 frame (MPEG-1 layer III, 320 kbps at 32 kHz, padded) is 1441 bytes. */
        private const val MAX_FRAME = 2048

        /** The LAME build in this app, e.g. "3.100", for the licences page. */
        val version: String get() = nativeVersion()

        init {
            // Two libraries so LAME stays replaceable (LGPL): our shim links to libmp3lame.so.
            System.loadLibrary("mp3lame")
            System.loadLibrary("semamp3")
        }

        @JvmStatic private external fun nativeOpen(rate: Int, channels: Int, kbps: Int, quality: Int): Long

        @JvmStatic
        private external fun nativeEncode(h: Long, pcm: ShortArray, frames: Int, channels: Int, out: ByteArray): Int

        @JvmStatic private external fun nativeFlush(h: Long, out: ByteArray): Int

        @JvmStatic private external fun nativeInfoFrame(h: Long, out: ByteArray): Int

        @JvmStatic private external fun nativeOutRate(h: Long): Int

        @JvmStatic private external fun nativeVersion(): String

        @JvmStatic private external fun nativeClose(h: Long)
    }
}
