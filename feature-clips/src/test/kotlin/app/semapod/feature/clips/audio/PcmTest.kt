/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PcmTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aWavFileWithItsSizesAndInfo() {
        val file = tmp.newFile("clip.wav")
        WavWriter(file, 44_100, 2, mapOf("INAM" to "Sauerteig", "IART" to "Backstube")).use { w ->
            w.write(ShortArray(2 * 100) { it.toShort() })
        }
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val text = String(file.readBytes(), Charsets.ISO_8859_1)
        assertEquals("RIFF", text.substring(0, 4))
        assertEquals(file.length() - 8, b.getInt(4).toLong())
        assertEquals("WAVE", text.substring(8, 12))
        assertEquals(2, b.getShort(22).toInt())
        assertEquals(44_100, b.getInt(24))
        assertEquals(44_100 * 4, b.getInt(28))
        assertTrue("LIST" in text && "INAMSauerteig" !in text && "Sauerteig" in text)
        val data = text.indexOf("data")
        assertEquals(400, b.getInt(data + 4))
        assertEquals(file.length(), data + 8L + 400)
        assertEquals(1, b.getShort(data + 8 + 2).toInt())
    }

    @Test
    fun edgesFadeInAndOutTheMiddleIsUntouched() {
        val f = EdgeFades(48_000, 1, 48_000)
        assertEquals(0f, f.gain(0))
        assertEquals(0f, f.gain(47_999))
        assertEquals(1f, f.gain(24_000))
        assertEquals(0.5f, f.gain(240), 1e-3f)
        assertEquals(f.gain(100), f.gain(47_999 - 100))
        val x = FloatArray(2 * 48_000) { 1f }
        EdgeFades(48_000, 2, 48_000).apply(x)
        assertEquals(x[0], x[1])
        assertEquals(1f, x[48_000])
    }

    @Test
    fun chosenFadesHaveTheirOwnLengths() {
        val f = EdgeFades(48_000, 1, 480_000, inMs = 1_000, outMs = 2_000)
        assertEquals(0.5f, f.gain(24_000), 1e-3f)
        assertEquals(1f, f.gain(48_000))
        assertEquals(0.5f, f.gain(480_000 - 1 - 48_000), 1e-3f)
        assertTrue(f.gain(480_000 - 1 - 96_000) >= 0.9999f)
    }

    @Test
    fun fadesLongerThanTheClipShareItInProportion() {
        // 1 s of clip, 3 s in and 1 s out asked: 0.75 s in, 0.25 s out.
        val f = EdgeFades(1_000, 1, 1_000, inMs = 3_000, outMs = 1_000)
        assertEquals(0.5f, f.gain(375), 1e-2f)
        assertEquals(0.5f, f.gain(1_000 - 1 - 125), 1e-2f)
    }

    @Test
    fun batchesGatherAtLeastTheirSizeAndLoseNothing() {
        val pieces = ArrayList<ShortArray>()
        val batch = PcmBatch(1_000) { pieces += it }
        repeat(9) { i -> batch.add(ShortArray(300) { (i * 300 + it).toShort() }) }
        batch.flush()
        assertEquals(listOf(1_200, 1_200, 300), pieces.map { it.size })
        assertEquals((0 until 2_700).map { it.toShort() }, pieces.flatMap { it.toList() })
    }

    @Test
    fun floatsBackToShortsClip() {
        assertEquals(Short.MAX_VALUE, Pcm.toShort(floatArrayOf(1.5f))[0])
        assertEquals(Short.MIN_VALUE, Pcm.toShort(floatArrayOf(-1f))[0])
        assertEquals(-0.5f, Pcm.toFloat(shortArrayOf(-16_384))[0])
    }
}
