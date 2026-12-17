/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

class SeekFadeProcessorTest {
    private fun processor(rate: Int, channels: Int, encoding: Int) = SeekFadeProcessor().apply {
        configure(AudioFormat(rate, channels, encoding))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun SeekFadeProcessor.run16(
        samples: ShortArray,
        chunkFrames: Int = Int.MAX_VALUE,
        channels: Int = 1,
    ): ShortArray {
        val out = mutableListOf<Short>()
        samples.toList().chunked(
            minOf(chunkFrames.toLong() * channels, Int.MAX_VALUE.toLong()).toInt(),
        ).forEach { chunk ->
            val buf = ByteBuffer.allocateDirect(chunk.size * 2).order(ByteOrder.nativeOrder())
            chunk.forEach { buf.putShort(it) }
            buf.flip()
            queueInput(buf)
            val o = getOutput()
            while (o.hasRemaining()) out += o.getShort()
        }
        return out.toShortArray()
    }

    private fun SeekFadeProcessor.runFloat(samples: FloatArray): FloatArray {
        val buf = ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder())
        samples.forEach { buf.putFloat(it) }
        buf.flip()
        queueInput(buf)
        val o = getOutput()
        return FloatArray(o.remaining() / 4) { o.getFloat() }
    }

    @Test
    fun raisedCosineRampOverFortyMillisecondsThenUnity() {
        val p = processor(48_000, 2, C.ENCODING_PCM_16BIT)
        val out = p.run16(ShortArray(2 * 3_000) { 10_000 }, channels = 2)
        val left = out.filterIndexed { i, _ -> i % 2 == 0 }
        val right = out.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(left, right) // one gain per frame
        assertEquals(0, left[0].toInt())
        assertEquals(5_000.0, left[960].toDouble(), 1.0) // N/2 of N = 1920: g = 0.5
        assertTrue(left.zipWithNext().all { (a, b) -> b >= a }) // monotone
        assertEquals(10_000, left[1_919].toInt(), 1) // last ramp frame, g ≈ 1
        assertTrue(left.drop(1_920).all { it.toInt() == 10_000 })
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ± $tolerance, was $actual", abs(expected - actual) <= tolerance)

    @Test
    fun rampContinuesAcrossBuffersAndRestartsOnFlush() {
        val input = ShortArray(3_000) { 20_000 }
        val whole = processor(48_000, 1, C.ENCODING_PCM_16BIT).run16(input)
        val p = processor(48_000, 1, C.ENCODING_PCM_16BIT)
        assertTrue(whole.contentEquals(p.run16(input, chunkFrames = 97)))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertEquals(0, p.run16(ShortArray(10) { 20_000 })[0].toInt())
    }

    @Test
    fun rampLengthFollowsTheSampleRate() {
        // 40 ms at 8 kHz = 320 frames: g = 0.5 at frame 160, unity from frame 320.
        val out = processor(8_000, 1, C.ENCODING_PCM_16BIT).run16(ShortArray(400) { 30_000 })
        assertEquals(15_000, out[160].toInt(), 1)
        assertTrue(out[300] < 30_000)
        assertTrue(out.drop(320).all { it.toInt() == 30_000 })
    }

    /** A full-scale 1 kHz cosine entered at its peak: without the fade the first step is 1.0 from silence. */
    @Test
    fun noStepLargerThanTheSignalsOwn() {
        val fs = 44_100
        val tone = FloatArray(fs / 10) { n -> cos(2 * PI * 1_000 * n / fs).toFloat() }
        val out = processor(fs, 1, C.ENCODING_PCM_FLOAT).runFloat(tone)
        val ownMaxStep = (2 * PI * 1_000 / fs).toFloat() // max |dx| of a unit sine per sample
        val steps = (listOf(0f) + out.toList()).zipWithNext { a, b -> abs(b - a) }
        assertTrue("max step ${steps.max()}", steps.max() <= ownMaxStep * 1.05f)
    }

    @Test
    fun otherEncodingsLeaveTheProcessorInactive() {
        val p = SeekFadeProcessor()
        p.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT))
        assertFalse(p.isActive)
        assertTrue(processor(48_000, 2, C.ENCODING_PCM_16BIT).isActive)
    }
}
