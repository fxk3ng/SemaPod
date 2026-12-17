/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber") // RIFF/WAVE field offsets and sizes are the spec; naming each one hurts readability.

package app.semapod.aibench.audio

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Mono float PCM in [-1, 1). */
class PcmAudio(val samples: FloatArray, val sampleRate: Int) {
    val durationS: Double get() = samples.size.toDouble() / sampleRate

    /** First [seconds] of the signal (or all of it if shorter). */
    fun head(seconds: Double): PcmAudio {
        val n = (seconds * sampleRate).toInt().coerceIn(0, samples.size)
        return if (n == samples.size) this else PcmAudio(samples.copyOf(n), sampleRate)
    }

    /** Little-endian signed 16-bit PCM bytes, e.g. for engines that take a raw stream. */
    fun toPcm16Le(): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort((s.coerceIn(-1f, PCM16_MAX_FLOAT) * PCM16_SCALE).toInt().toShort())
        return buf.array()
    }

    companion object {
        internal const val PCM16_SCALE = 32768f
        internal const val PCM16_MAX_FLOAT = 32767f / 32768f
    }
}

/**
 * Minimal RIFF/WAVE reader: PCM16 (format 1) or WAVE_FORMAT_EXTENSIBLE carrying PCM16, any channel
 * count (downmixed to mono by averaging). Skips unknown chunks (LIST, fact, ...).
 */
object Wav {
    private const val FORMAT_PCM = 1
    private const val FORMAT_EXTENSIBLE = 0xFFFE
    private const val BITS_16 = 16
    private const val RIFF_HEADER = 12
    private const val CHUNK_HEADER = 8
    private const val EXT_SUBFORMAT_OFFSET = 24

    fun read(file: File): PcmAudio = read(file.readBytes())

    @Suppress("ThrowsCount") // three distinct malformed-file cases
    fun read(bytes: ByteArray): PcmAudio {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < RIFF_HEADER || tag(bytes, 0) != "RIFF" || tag(bytes, 8) != "WAVE") {
            throw IOException("Not a RIFF/WAVE file")
        }
        var pos = RIFF_HEADER
        var channels = 0
        var sampleRate = 0
        var bits = 0
        var format = 0
        while (pos + CHUNK_HEADER <= bytes.size) {
            val id = tag(bytes, pos)
            val size = bb.getInt(pos + 4)
            val body = pos + CHUNK_HEADER
            when (id) {
                "fmt " -> {
                    format = bb.getShort(body).toInt() and 0xFFFF
                    channels = bb.getShort(body + 2).toInt()
                    sampleRate = bb.getInt(body + 4)
                    bits = bb.getShort(body + 14).toInt()
                    if (format ==
                        FORMAT_EXTENSIBLE
                    ) {
                        format = bb.getShort(body + EXT_SUBFORMAT_OFFSET).toInt() and 0xFFFF
                    }
                }

                "data" -> {
                    if (format != FORMAT_PCM || bits != BITS_16 || channels < 1) {
                        throw IOException("Unsupported WAV: format=$format bits=$bits channels=$channels (need PCM16)")
                    }
                    val end = minOf(bytes.size, body + size)
                    val frames = (end - body) / (2 * channels)
                    val out = FloatArray(frames)
                    for (f in 0 until frames) {
                        var acc = 0f
                        for (c in 0 until channels) {
                            acc += bb.getShort(body + 2 * (f * channels + c)) / PcmAudio.PCM16_SCALE
                        }
                        out[f] = acc / channels
                    }
                    return PcmAudio(out, sampleRate)
                }
            }
            pos = body + size + (size and 1) // chunks are word-aligned
        }
        throw IOException("No data chunk")
    }

    /** Writes mono PCM16. Used by tests and the built-in fixture. */
    fun write(audio: PcmAudio): ByteArray {
        val pcm = audio.toPcm16Le()
        val bb = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()).putInt(16).putShort(FORMAT_PCM.toShort()).putShort(1)
            .putInt(audio.sampleRate).putInt(audio.sampleRate * 2).putShort(2).putShort(BITS_16.toShort())
        bb.put("data".toByteArray()).putInt(pcm.size).put(pcm)
        return bb.array()
    }

    private fun tag(b: ByteArray, at: Int) = String(b, at, 4, Charsets.US_ASCII)
}
