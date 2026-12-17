/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One buffer of interleaved PCM as floats in ±1, moved in and out of Media3's direct ByteBuffers with one bulk
 * transfer each way (S1-12d). Per-sample `getShort()`/`putShort()` on a direct buffer is a native call each in a
 * debuggable build: with the screen off (a slow core) that alone kept playback from keeping up.
 *
 * The arrays grow to the largest buffer seen and are reused, so after the first buffers nothing is allocated except
 * the short-lived buffer view each transfer makes.
 */
internal class PcmBlock {
    /** The samples [read] last. */
    var ins = FloatArray(0)
        private set

    /** Output samples, written by the processor, sent out by [write]. */
    var outs = FloatArray(0)
        private set

    private var shorts = ShortArray(0)

    /** Makes room for [n] samples in [ins] and [outs]. */
    fun ensure(n: Int) {
        if (ins.size >= n) return
        ins = FloatArray(n)
        outs = FloatArray(n)
        shorts = ShortArray(n)
    }

    /** [n] samples of [buffer] (16-bit, or float when [float]) into [ins]; advances the buffer past them. */
    fun read(buffer: ByteBuffer, n: Int, float: Boolean) {
        ensure(n)
        buffer.order(ByteOrder.nativeOrder())
        if (float) {
            buffer.asFloatBuffer().get(ins, 0, n)
            buffer.position(buffer.position() + n * Float.SIZE_BYTES)
        } else {
            buffer.asShortBuffer().get(shorts, 0, n)
            buffer.position(buffer.position() + n * Short.SIZE_BYTES)
            for (k in 0 until n) ins[k] = shorts[k] / SHORT_SCALE
        }
    }

    /** The first [n] samples of [outs] into [out] (positioned at 0, native order), then flips it for reading. */
    fun write(out: ByteBuffer, n: Int, float: Boolean) {
        if (float) {
            out.asFloatBuffer().put(outs, 0, n)
            out.position(n * Float.SIZE_BYTES)
        } else {
            for (k in 0 until n) shorts[k] = toShort(outs[k])
            out.asShortBuffer().put(shorts, 0, n)
            out.position(n * Short.SIZE_BYTES)
        }
        out.flip()
    }

    companion object {
        private const val SHORT_SCALE = 32_768f
        private const val SHORT_MAX = 32_767f
        private const val HALF = 0.5f

        /** Clamp to ±1, scale, round half up like `Math.round`, without per-sample method calls. */
        fun toShort(y: Float): Short {
            val clamped = if (y > 1f) {
                1f
            } else if (y < -1f) {
                -1f
            } else {
                y
            }
            val v = clamped * SHORT_MAX + HALF
            val t = v.toInt()
            return (if (v < t) t - 1 else t).toShort()
        }
    }
}
