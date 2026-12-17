/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.semapod.ai.api.EnhancerStream
import app.semapod.ai.fake.FakeSpeechEnhancer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
class SpeechEnhanceProcessorTest {
    private val latency = 64
    private val fake = FakeSpeechEnhancer(latencyFrames = latency, gain = 0.5f)
    private val streams: () -> ((Int) -> EnhancerStream)? = { { rate -> fake.open(rate, 12f) } }

    private fun processor(on: Boolean, s: () -> ((Int) -> EnhancerStream)? = streams) =
        SpeechEnhanceProcessor({ on }, s)

    /** Feeds [input] in 441-sample buffers (pushing again while back-pressured), then drains to the end. */
    private fun run(p: SpeechEnhanceProcessor, input: FloatArray, channels: Int, float: Boolean): FloatArray {
        p.configure(
            AudioProcessor.AudioFormat(44_100, channels, if (float) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT),
        )
        p.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(0).build())
        val out = ArrayList<Float>()
        fun collect() {
            val b = p.output.order(ByteOrder.nativeOrder())
            while (b.hasRemaining()) out += if (float) b.float else b.short / 32_768f
        }
        val step = 441 * channels
        var at = 0
        val deadline = System.nanoTime() + 10_000_000_000L
        while (at < input.size) {
            val n = minOf(step, input.size - at)
            val buf = ByteBuffer.allocateDirect(n * if (float) 4 else 2).order(ByteOrder.nativeOrder())
            for (i in 0 until n) {
                if (float) {
                    buf.putFloat(
                        input[at + i],
                    )
                } else {
                    buf.putShort((input[at + i] * 32_767f).toInt().toShort())
                }
            }
            buf.flip()
            while (buf.hasRemaining()) {
                p.queueInput(buf)
                collect()
                check(System.nanoTime() < deadline) { "stuck" }
            }
            at += n
        }
        p.queueEndOfStream()
        while (!p.isEnded) {
            collect()
            check(System.nanoTime() < deadline) { "never ended" }
        }
        collect()
        return out.toFloatArray()
    }

    private fun ramp(frames: Int, channels: Int) = FloatArray(frames * channels) {
        ((it / channels) % 200 - 100) / 200f
    }

    @Test
    fun offPassesThroughUntouched() {
        val x = ramp(10_000, 2)
        val y = run(processor(on = false), x, 2, float = true)
        assertArrayEquals(x, y, 0f)
        assertEquals(0, fake.opened)
    }

    @Test
    fun onIsTheEnhancedSignalFrameForFrameAndAsLong() {
        val x = ramp(10_000, 1)
        val y = run(processor(on = true), x, 1, float = false)
        assertEquals(x.size, y.size)
        // The fake halves the signal; 16-bit rounding allows 2 LSB.
        for (i in x.indices) assertEquals("frame $i", x[i] * 0.5f, y[i], 2f / 32_768f)
    }

    @Test
    fun stereoBecomesEnhancedDualMono() {
        val x = FloatArray(5_000 * 2) { if (it % 2 == 0) 0.4f else 0.0f }
        val y = run(processor(on = true), x, 2, float = true)
        assertEquals(x.size, y.size)
        assertTrue(y.all { kotlin.math.abs(it - 0.1f) < 1e-6f })
    }

    @Test
    fun aSeekStartsAlignedAgain() {
        val p = processor(on = true)
        run(p, ramp(3_000, 1), 1, float = true)
        val x = ramp(4_000, 1)
        val y = run(p, x, 1, float = true)
        assertEquals(x.size, y.size)
        for (i in x.indices) assertEquals(x[i] * 0.5f, y[i], 1e-6f)
    }

    @Test
    fun withoutAnEnhancerItStaysOutOfTheWay() {
        val p = processor(on = true) { null }
        p.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT))
        assertFalse(p.isActive)
        val q = processor(on = true)
        q.configure(AudioProcessor.AudioFormat(44_100, 6, C.ENCODING_PCM_FLOAT))
        assertFalse(q.isActive)
    }
}
