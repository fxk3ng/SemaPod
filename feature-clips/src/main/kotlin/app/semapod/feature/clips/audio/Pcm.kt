/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
// RIFF/WAVE layout: field sizes and byte shifts as the format gives them.
@file:Suppress("MagicNumber")

package app.semapod.feature.clips.audio

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Raised-cosine fades at both ends of a re-encoded clip (S5-14). Even without a chosen fade there are [MIN_FADE_MS]:
 * a cut through a waveform clicks, 10 ms don't, and are too short to hear as a fade. Longer fades (S5-14a) are the
 * user's choice, [inMs] and [outMs]; together they never take more than the whole clip.
 */
class EdgeFades(
    sampleRate: Int,
    private val channels: Int,
    private val totalFrames: Long,
    inMs: Long = MIN_FADE_MS,
    outMs: Long = MIN_FADE_MS,
) {
    private val fadeIn = frames(sampleRate, inMs, outMs, inMs)
    private val fadeOut = frames(sampleRate, inMs, outMs, outMs)
    private var at = 0L

    /** Applies the fades to the next [frames] frames of [samples] (interleaved), in place. */
    fun apply(samples: FloatArray, frames: Int = samples.size / channels) {
        for (f in 0 until frames) {
            val g = gain(at + f)
            if (g < 1f) for (c in 0 until channels) samples[f * channels + c] *= g
        }
        at += frames
    }

    fun gain(frame: Long): Float {
        val fromEnd = totalFrames - 1 - frame
        return when {
            frame < 0 || fromEnd < 0 -> 0f
            frame < fadeIn -> curve(frame.toDouble() / fadeIn)
            fromEnd < fadeOut -> curve(fromEnd.toDouble() / fadeOut)
            else -> 1f
        }
    }

    /** A fade's length in frames: at least [MIN_FADE_MS], and both fades shrunk in proportion when they'd overlap. */
    private fun frames(rate: Int, inMs: Long, outMs: Long, ms: Long): Long {
        val a = maxOf(inMs, MIN_FADE_MS)
        val b = maxOf(outMs, MIN_FADE_MS)
        val wanted = maxOf(ms, MIN_FADE_MS) * rate / MS_PER_S
        val fit = if (a + b > 0 &&
            (a + b) * rate / MS_PER_S > totalFrames
        ) {
            wanted * totalFrames * MS_PER_S / ((a + b) * rate)
        } else {
            wanted
        }
        return fit.coerceAtLeast(1)
    }

    companion object {
        const val MIN_FADE_MS = 10L
        private const val MS_PER_S = 1_000L

        /** The raised cosine, 0 at the edge and 1 at [x] = 1. */
        fun curve(x: Double): Float = (0.5 - 0.5 * cos(PI * x.coerceIn(0.0, 1.0))).toFloat()
    }
}

/**
 * Gathers decoded PCM into pieces of at least [samples] samples before passing them on (S5-14a): the decoder gives
 * one MP3 frame (24–26 ms) at a time, and a codec round trip per frame made the Opus export several times slower
 * than its stages on the Pixel.
 */
class PcmBatch(private val samples: Int, private val onPiece: (ShortArray) -> Unit) {
    private var buf = ShortArray(samples)
    private var n = 0

    fun add(pcm: ShortArray, count: Int = pcm.size) {
        if (n + count > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + count))
        pcm.copyInto(buf, n, 0, count)
        n += count
        if (n >= samples) flush()
    }

    /** Passes on what is gathered, if anything. */
    fun flush() {
        if (n == 0) return
        onPiece(buf.copyOf(n))
        n = 0
    }
}

/** 16-bit PCM to floats in [-1, 1) and back, with clipping. */
object Pcm {
    fun toFloat(src: ShortArray, n: Int = src.size): FloatArray = FloatArray(n) { src[it] / FULL }

    fun toShort(src: FloatArray, n: Int = src.size): ShortArray = ShortArray(n) {
        (src[it] * FULL).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    private const val FULL = 32_768f
}

/**
 * A RIFF/WAVE file of 16-bit PCM (S5-14), with a LIST/INFO chunk for title (INAM), artist (IART), album (IPRD) and
 * a comment (ICMT). Sizes are patched in [close]; files past 4 GiB aren't possible in RIFF and are refused.
 */
class WavWriter(
    file: File,
    private val sampleRate: Int,
    private val channels: Int,
    info: Map<String, String> = emptyMap(),
) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw").apply { setLength(0) }
    private var dataBytes = 0L
    private val dataSizeAt: Long

    init {
        val list = infoChunk(info)
        raf.write(ascii("RIFF"))
        raf.write(le32(0))
        raf.write(ascii("WAVE"))
        raf.write(ascii("fmt "))
        raf.write(le32(FMT_BYTES))
        raf.write(le16(PCM))
        raf.write(le16(channels))
        raf.write(le32(sampleRate))
        raf.write(le32(sampleRate * channels * 2))
        raf.write(le16(channels * 2))
        raf.write(le16(BITS))
        raf.write(list)
        raf.write(ascii("data"))
        dataSizeAt = raf.filePointer
        raf.write(le32(0))
    }

    fun write(samples: ShortArray, n: Int = samples.size) {
        val bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = samples[i].toInt()
            bytes[2 * i] = v.toByte()
            bytes[2 * i + 1] = (v shr 8).toByte()
        }
        require(dataBytes + bytes.size <= MAX_DATA) { "WAV can't be larger than 4 GiB" }
        raf.write(bytes)
        dataBytes += bytes.size
    }

    override fun close() {
        if (dataBytes % 2 == 1L) raf.write(0)
        raf.seek(dataSizeAt)
        raf.write(le32(dataBytes.toInt()))
        raf.seek(RIFF_SIZE_AT)
        raf.write(le32((raf.length() - RIFF_HEADER).toInt()))
        raf.close()
    }

    private fun infoChunk(info: Map<String, String>): ByteArray {
        val entries = info.filterValues { it.isNotBlank() }
        if (entries.isEmpty()) return ByteArray(0)
        val body = entries.flatMap { (id, value) ->
            val text = value.toByteArray(Charsets.UTF_8) + 0
            val padded = if (text.size % 2 == 1) text + 0 else text
            (ascii(id) + le32(text.size) + padded).toList()
        }.toByteArray()
        return ascii("LIST") + le32(body.size + 4) + ascii("INFO") + body
    }

    private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)

    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())

    private companion object {
        const val FMT_BYTES = 16
        const val PCM = 1
        const val BITS = 16
        const val RIFF_SIZE_AT = 4L
        const val RIFF_HEADER = 8L
        const val MAX_DATA = 0xFFFF_FFF0L
    }
}
