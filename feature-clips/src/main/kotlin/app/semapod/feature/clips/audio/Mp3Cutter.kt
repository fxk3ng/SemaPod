/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
// Xing/Info, LAME and ID3v2 layouts: offsets as the format descriptions give them.
@file:Suppress("MagicNumber")

package app.semapod.feature.clips.audio

import app.semapod.feature.clips.ClipRange
import java.io.OutputStream

/**
 * MP3 clips without re-encoding (S5-14): the frames that cover the range are copied as they are, behind a fresh
 * ID3v2.3 tag and a Xing/Info frame (frame and byte counts, so players show the right length for VBR too).
 *
 * Accuracy is one frame (26 ms at 44.1 kHz). One extra frame is kept at the start: the first frame of a cut can
 * point into the bit reservoir of a frame that isn't there and decodes damaged (silent in ffmpeg). The player's
 * timeline starts after the encoder and decoder delay a LAME tag declares (gapless playback); frame times here
 * follow it, so a cut decoded on its own plays the player's [Plan.startMs] to [Plan.endMs]. Checked with ffmpeg on
 * LAME VBR and CBR files: the 2.0–4.0 s stretch decodes as that stretch, ending at most one frame late.
 */
object Mp3Cutter {
    /** What [plan] found: the bytes to copy and what to write in front of them. */
    data class Plan(
        val from: Long,
        val until: Long,
        val frames: Int,
        val first: Mp3Header,
        val vbr: Boolean,
        /** Where the copied frames start and end on the player's timeline. */
        val startMs: Long,
        val endMs: Long,
    )

    /** The frames of [source] covering [range], or null when it isn't an MP3 (Layer III) stream. */
    fun plan(source: ByteSource, range: ClipRange): Plan? {
        val r = BlockReader(source)
        val start = firstFrame(r, skipId3(r))
        val head = start?.let { r.int(it) }?.let(Mp3Header::parse)
        return if (start == null || head == null) {
            null
        } else {
            val tag = infoTag(r, start, head)
            val delay = tag?.delay?.plus(DECODER_DELAY) ?: 0
            scan(r, if (tag != null) start + head.bytes else start, head, delay, range)
        }
    }

    /** Walks the frames from [from]: those from one before [range] to its end are collected. */
    private fun scan(r: BlockReader, from: Long, head: Mp3Header, delay: Int, range: ClipRange): Plan? {
        val found = Found(delay)
        var pos = from
        var k = 0L
        var h = frameAt(r, pos, head)
        while (h != null && found.ms(k, h) < range.endMs) {
            if (found.ms(k + 1, h) > range.startMs - h.samples * MS_PER_S / h.sampleRate) found.add(pos, k, h)
            pos += h.bytes
            k++
            h = frameAt(r, pos, head)
        }
        return found.plan()
    }

    private fun frameAt(r: BlockReader, pos: Long, head: Mp3Header) =
        r.int(pos)?.let(Mp3Header::parse)?.takeIf { it.sameStream(head) }

    /** The frames collected so far. */
    private class Found(private val delay: Int) {
        private var from = -1L
        private var until = -1L
        private var frames = 0
        private var first: Mp3Header? = null
        private var firstK = 0L
        private val rates = HashSet<Int>()

        /** Where frame [k] starts on the player's timeline. */
        fun ms(k: Long, h: Mp3Header) = (k * h.samples - delay) * MS_PER_S / h.sampleRate

        fun add(pos: Long, k: Long, h: Mp3Header) {
            if (first == null) {
                from = pos
                first = h
                firstK = k
            }
            until = pos + h.bytes
            frames++
            rates += h.bitrateIndex
        }

        fun plan(): Plan? = first?.let { f ->
            Plan(
                from = from,
                until = until,
                frames = frames,
                first = f,
                vbr = rates.size > 1,
                startMs = ms(firstK, f).coerceAtLeast(0),
                endMs = ms(firstK + frames, f),
            )
        }
    }

    /** Writes the clip: [id3] (may be empty), a Xing/Info frame, then the planned frames of [source]. */
    fun write(source: ByteSource, plan: Plan, id3: ByteArray, out: OutputStream) {
        val xing = xingFrame(plan)
        out.write(id3)
        out.write(xing)
        val buf = ByteArray(COPY)
        var pos = plan.from
        while (pos < plan.until) {
            val n = source.read(pos, buf, 0, minOf(COPY.toLong(), plan.until - pos).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            pos += n
        }
    }

    /**
     * A silent frame like the first copied one carrying a Xing ("Xing" for VBR, "Info" for CBR) tag: frame count
     * and byte count. Its bitrate is the smallest whose frame holds the tag; its side information is zero, so
     * decoders that don't know the tag play 26 ms of silence.
     */
    fun xingFrame(plan: Plan): ByteArray {
        val base = plan.first.copy(padding = false, crc = false)
        val header = (1..MAX_BITRATE_INDEX).map { base.copy(bitrateIndex = it) }
            .first { it.bytes >= it.xingOffset + XING_BYTES }
        val frame = ByteArray(header.bytes)
        putInt(frame, 0, header.encode())
        val at = header.xingOffset
        (if (plan.vbr) "Xing" else "Info").forEachIndexed { i, c -> frame[at + i] = c.code.toByte() }
        putInt(frame, at + 4, FLAG_FRAMES or FLAG_BYTES)
        putInt(frame, at + 8, plan.frames)
        putInt(frame, at + 12, (plan.until - plan.from + frame.size).toInt())
        return frame
    }

    /** Past any ID3v2 tags at the start (some files carry two). */
    private fun skipId3(r: BlockReader): Long {
        var pos = 0L
        while (r.ascii(pos, 3) == "ID3") {
            val size = (0 until 4).fold(0) { acc, i -> (acc shl 7) or (r.byte(pos + 6 + i) and SEVEN_BITS) }
            val footer = if (r.byte(pos + 5) and FOOTER_FLAG != 0) ID3_HEADER else 0
            pos += ID3_HEADER + size + footer
        }
        return pos
    }

    /** The first frame at or after [from] that is followed by another of the same stream (skips junk). */
    private fun firstFrame(r: BlockReader, from: Long): Long? {
        var pos = from
        var found: Long? = null
        while (found == null && pos < from + SEARCH && r.byte(pos) >= 0) {
            val h = r.int(pos)?.let(Mp3Header::parse)
            val next = h?.let { r.int(pos + it.bytes)?.let(Mp3Header::parse) }
            if (h != null && next != null && next.sameStream(h)) found = pos else pos++
        }
        return found
    }

    /** The Xing/Info or VBRI frame at [pos], with the LAME encoder delay when there is one; null for audio. */
    private fun infoTag(r: BlockReader, pos: Long, h: Mp3Header): InfoTag? {
        val at = pos + h.xingOffset
        val id = r.ascii(at, 4)
        return when {
            id == "Xing" || id == "Info" -> {
                val flags = r.int(at + 4) ?: 0
                var lame = at + 8
                if (flags and FLAG_FRAMES != 0) lame += 4
                if (flags and FLAG_BYTES != 0) lame += 4
                if (flags and FLAG_TOC != 0) lame += TOC
                if (flags and FLAG_QUALITY != 0) lame += 4
                val encoder = r.ascii(lame, 4)
                val delay = if (encoder == "LAME" || encoder == "Lavf" || encoder == "Lavc") {
                    (r.byte(lame + LAME_DELAY) shl 4) or (r.byte(lame + LAME_DELAY + 1) shr 4)
                } else {
                    0
                }
                InfoTag(delay)
            }

            r.ascii(pos + VBRI_OFFSET, 4) == "VBRI" -> InfoTag(0)

            else -> null
        }
    }

    private class InfoTag(val delay: Int)

    private fun putInt(b: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) b[at + i] = (v ushr (24 - 8 * i)).toByte()
    }

    /** The MP3 decoder's own delay, which LAME's gapless figures leave out. */
    private const val DECODER_DELAY = 529
    private const val MS_PER_S = 1_000L
    private const val COPY = 64 * 1024
    private const val SEARCH = 64 * 1024
    private const val ID3_HEADER = 10
    private const val SEVEN_BITS = 0x7F
    private const val FOOTER_FLAG = 0x10
    private const val MAX_BITRATE_INDEX = 14
    private const val XING_BYTES = 16
    private const val FLAG_FRAMES = 1
    private const val FLAG_BYTES = 2
    private const val FLAG_TOC = 4
    private const val FLAG_QUALITY = 8
    private const val TOC = 100
    private const val LAME_DELAY = 21
    private const val VBRI_OFFSET = 36
}
