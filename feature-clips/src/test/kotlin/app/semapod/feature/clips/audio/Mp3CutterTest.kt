/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import app.semapod.feature.clips.ClipRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class Mp3CutterTest {
    /** MPEG-1 Layer III, 44.1 kHz, joint stereo; 128 kbps frames are 417 bytes without padding. */
    private fun header(bitrateIndex: Int = 9) = Mp3Header(3, bitrateIndex, 0, false, 1, false)

    private fun frames(count: Int, vbr: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        repeat(count) { k ->
            val h = header(if (vbr && k % 2 == 1) 11 else 9)
            val f = ByteArray(h.bytes) { k.toByte() }
            val v = h.encode()
            for (i in 0 until 4) f[i] = (v ushr (24 - 8 * i)).toByte()
            out.write(f)
        }
        return out.toByteArray()
    }

    /** An Info frame with a LAME tag declaring [delay] samples of encoder delay. */
    private fun infoFrame(delay: Int): ByteArray {
        val h = header()
        val f = ByteArray(h.bytes)
        val v = h.encode()
        for (i in 0 until 4) f[i] = (v ushr (24 - 8 * i)).toByte()
        val at = h.xingOffset
        "Info".forEachIndexed { i, c -> f[at + i] = c.code.toByte() }
        f[at + 7] = 1 // frames only
        "LAME".forEachIndexed { i, c -> f[at + 12 + i] = c.code.toByte() }
        f[at + 12 + 21] = (delay shr 4).toByte()
        f[at + 12 + 22] = ((delay and 0xF) shl 4).toByte()
        return f
    }

    @Test
    fun theFramesCoveringTheRangeAndOneMoreBefore() {
        val plan = Mp3Cutter.plan(ArraySource(frames(100)), ClipRange(1_000, 1_500))!!
        // 1152 samples at 44.1 kHz = 26.12 ms: frame 38 holds 1000 ms, frame 57 holds 1500 ms; one more before.
        assertEquals(37L * 417, plan.from)
        assertEquals(58L * 417, plan.until)
        assertEquals(21, plan.frames)
        assertEquals(966L, plan.startMs)
        assertFalse(plan.vbr)
    }

    @Test
    fun tagsAndTheInfoFrameAreSkippedAndItsEncoderDelayShiftsTheTimeline() {
        val id3 = Id3.v23("x", null, null, null, null)
        val info = infoFrame(delay = 576)
        val bytes = id3 + info + frames(100)
        val plan = Mp3Cutter.plan(ArraySource(bytes), ClipRange(1_000, 1_500))!!
        // 576 + 529 samples of delay = 25 ms: the timeline starts one frame later in the file.
        assertEquals((id3.size + info.size + 38L * 417), plan.from)
        assertEquals(21, plan.frames)
    }

    @Test
    fun theClipIsTagThenInfoFrameThenTheOriginalFrames() {
        val src = frames(100)
        val plan = Mp3Cutter.plan(ArraySource(src), ClipRange(1_000, 1_500))!!
        val id3 = Id3.v23("Clip", "Podcast", "Episode", "From 0:01", "https://example.org")
        val out = ByteArrayOutputStream().also { Mp3Cutter.write(ArraySource(src), plan, id3, it) }.toByteArray()
        assertArrayEquals(id3, out.copyOf(id3.size))
        val h = Mp3Header.parse(int(out, id3.size))!!
        assertEquals("Info", String(out, id3.size + h.xingOffset, 4, Charsets.US_ASCII))
        assertEquals(21, int(out, id3.size + h.xingOffset + 8))
        assertEquals(out.size - id3.size, int(out, id3.size + h.xingOffset + 12))
        assertArrayEquals(src.copyOfRange(37 * 417, 58 * 417), out.copyOfRange(id3.size + h.bytes, out.size))
    }

    @Test
    fun variableBitrateGetsAXingTag() {
        val src = frames(100, vbr = true)
        val plan = Mp3Cutter.plan(ArraySource(src), ClipRange(500, 900))!!
        assertTrue(plan.vbr)
        val frame = Mp3Cutter.xingFrame(plan)
        assertEquals("Xing", String(frame, Mp3Header.parse(int(frame, 0))!!.xingOffset, 4, Charsets.US_ASCII))
    }

    @Test
    fun notAnMp3() {
        assertNull(Mp3Cutter.plan(ArraySource(ByteArray(10_000) { (it * 7).toByte() }), ClipRange(0, 1_000)))
        assertNull(Mp3Cutter.plan(ArraySource(ByteArray(0)), ClipRange(0, 1_000)))
    }

    @Test
    fun headersReadBackAsWritten() {
        val h = Mp3Header(2, 8, 1, true, 3, true)
        assertEquals(h, Mp3Header.parse(h.encode()))
        assertEquals(24_000, h.sampleRate)
        assertEquals(576, h.samples)
        assertEquals(72_000 * 64 / 24_000 + 1, h.bytes)
    }

    /**
     * Real LAME files (test resources, made for these tests, CC0): 440 Hz for 2 s, 880 Hz, 1320 Hz; VBR stereo
     * with a LAME tag, and 64 kbps CBR mono. The 880 Hz stretch cut out lands within a frame of 2.0–4.0 s.
     */
    @Test
    fun realLameFilesCutWithinAFrame() {
        for (name in listOf("tones-vbr.mp3", "tones-cbr-mono.mp3")) {
            val src = javaClass.getResourceAsStream("/$name")!!.readBytes()
            val plan = Mp3Cutter.plan(ArraySource(src), ClipRange(2_000, 4_000))!!
            assertTrue("$name starts at ${plan.startMs}", plan.startMs in 1_940..2_000)
            assertTrue("$name ends at ${plan.endMs}", plan.endMs in 4_000..4_030)
            val out = java.io.File(System.getProperty("java.io.tmpdir"), "semapod-cut-$name")
            out.outputStream().use {
                Mp3Cutter.write(ArraySource(src), plan, Id3.v23("880 Hz", null, null, null, null), it)
            }
            assertTrue(out.length() > 0)
        }
    }

    private fun int(b: ByteArray, at: Int) =
        (0 until 4).fold(0) { acc, i -> (acc shl 8) or (b[at + i].toInt() and 0xFF) }
}
