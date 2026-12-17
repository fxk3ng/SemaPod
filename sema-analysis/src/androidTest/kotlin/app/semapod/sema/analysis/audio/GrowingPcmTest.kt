/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semapod.sema.mp3.LameEncoder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes

/**
 * S5-27b: an MP3 stream's cached start, cut mid-frame and grown twice, decodes to what the whole file decodes to:
 * same length (± one frame), no whole-sample slip at a splice.
 */
@RunWith(AndroidJUnit4::class)
class GrowingPcmTest {
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "growing-test").apply {
        deleteRecursively()
        mkdirs()
    }

    @Test
    fun aStartCutMidFrameAndGrownDecodesLikeTheWholeFile() = runTest(timeout = 5.minutes) {
        val mp3 = File(dir, "whole.mp3").apply { writeBytes(encode(signal())) }
        val whole = GrowingPcm(File(dir, "whole")).extend(1, mp3, fill = "w")

        val start = File(dir, "start.mp3")
        val growing = GrowingPcm(File(dir, "growing"))
        val cuts = listOf(mp3.length() * 2 / 5 + 7, mp3.length() * 3 / 4 + 101, mp3.length())
        var grown: FilePcmSource? = null
        for (cut in cuts) {
            mp3.inputStream().use { input ->
                start.outputStream().use { out ->
                    val bytes = ByteArray(cut.toInt())
                    var n = 0
                    while (n < bytes.size) n += input.read(bytes, n, bytes.size - n)
                    out.write(bytes)
                }
            }
            grown = growing.extend(2, start, fill = "s")
            val share = grown.durationMs.toDouble() / whole.durationMs
            Log.i(TAG, "cut at $cut of ${mp3.length()} bytes: ${grown.durationMs} ms (${"%.3f".format(share)})")
            assertTrue("cut $cut: $share", abs(share - cut.toDouble() / mp3.length()) < 0.02)
        }
        val a = whole.readSamples(0, Long.MAX_VALUE)
        val b = checkNotNull(grown).readSamples(0, Long.MAX_VALUE)
        assertEquals(a.size.toDouble(), b.size.toDouble(), FRAME_16K.toDouble())
        // Each splice restarts the resampler at a fresh phase and aligns on whole samples: up to ±½ sample stays
        // (S2-04d; measured on the Pixel 10 Pro: −0.04 after the first splice, +0.15 after the second, correlation
        // 0.998 and 0.974). No second may be off by a whole sample.
        for (k in 0 until minOf(a.size, b.size) / SECOND - 1) {
            val c = (-1..1).map { correlation(a, b, k * SECOND, it) }
            val offset = (c[0] - c[2]) / (2 * (c[0] - 2 * c[1] + c[2]))
            val line = "second $k: correlation ${"%.4f".format(c[1])}, offset ${"%+.2f".format(offset)}"
            if (k % 10 == 5) Log.i(TAG, line)
            assertTrue(line, c[1] >= c[0] && c[1] >= c[2] && c[1] >= SpliceAligner.MIN_CORRELATION)
        }
    }

    /**
     * 90 s at 44.1 kHz, speech-like: low-passed noise under a syllable-rate envelope. Not a tone: a nearly periodic
     * signal lets the splice's cross-correlation lock a period off (seen with a chirp: 26 samples too many).
     */
    private fun signal(): ShortArray {
        val random = Random(7)
        var low = 0.0
        var gain = 1.0
        return ShortArray(SECONDS * RATE) { n ->
            if (n % SYLLABLE == 0) gain = 0.2 + 0.8 * random.nextDouble()
            low += LOW_PASS * (random.nextDouble() * 2 - 1 - low)
            val envelope = 0.3 + 0.7 * abs(sin(PI * n / SYLLABLE))
            (low * gain * envelope * 2.5 * Short.MAX_VALUE).toInt().coerceIn(-32_767, 32_767).toShort()
        }
    }

    /** Normalised correlation of one second of [a] from [at] with [b] [lag] samples later. */
    private fun correlation(a: FloatArray, b: FloatArray, at: Int, lag: Int): Double {
        var ab = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in at + 1 until at + SECOND) {
            ab += a[i] * b[i + lag]
            aa += a[i] * a[i]
            bb += b[i + lag] * b[i + lag]
        }
        return ab / sqrt(aa * bb)
    }

    private fun encode(pcm: ShortArray): ByteArray = LameEncoder(RATE, channels = 1, kbps = 64).use { lame ->
        val out = java.io.ByteArrayOutputStream()
        pcm.toList().chunked(RATE).forEach { out.write(lame.encode(it.toShortArray())) }
        out.write(lame.flush())
        out.toByteArray()
    }

    private companion object {
        const val TAG = "GrowingPcmTest"
        const val RATE = 44_100
        const val SECONDS = 90
        const val FRAME_16K = 1_152 * 16_000 / RATE + 1
        const val SYLLABLE = RATE / 4
        const val LOW_PASS = 0.25
        const val SECOND = 16_000
    }
}
