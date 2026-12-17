/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class YamnetTaggerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** 1 s of silence, then an A-minor chord (220, 277.18, 329.63 Hz) pulsing at 2 Hz; 4 s. */
    private val chord = object : PcmSource {
        override val sampleRate = 16_000
        override val durationMs = 4_000L

        override suspend fun read(range: TimeRange) = FloatArray(((range.endMs - range.startMs) * 16).toInt()) {
            val t = (range.startMs * 16 + it) / 16_000.0
            if (t < 1.0) {
                0f
            } else {
                val env = 0.5 + 0.5 * cos(2 * PI * 2 * t)
                (0.1 * env * (sin(2 * PI * 220 * t) + sin(2 * PI * 277.18 * t) + sin(2 * PI * 329.63 * t)))
                    .toFloat()
            }
        }
    }

    /** Reference: the same model and signal in ai-edge-litert on the Mac (frames 0, 2, 4: 0.0039, 0.8516, 0.6680). */
    @Test
    fun matchesTheHostReferenceOnASyntheticChord() = runTest {
        val tagger = YamnetTagger(context)
        val started = System.nanoTime()
        val frames = tagger.tag(chord)
        Log.i("SemaPodTest", "yamnet: ${frames.size} frames in ${(System.nanoTime() - started) / 1_000_000} ms")
        assertEquals(7, frames.size)
        assertEquals(listOf(0L, 480L, 960L), frames.take(3).map { it.startMs })
        assertTrue(frames[0].music < 0.05f && frames[0].speech < 0.05f)
        assertEquals(0.8516f, frames[2].music, 0.02f)
        assertEquals(0.6680f, frames[4].music, 0.02f)
        assertTrue(frames.all { it.speech < 0.05f })
    }

    /** Throughput on 10 minutes of the chord, for DEVICE_TESTS; logged, not asserted. */
    @Test
    fun tenMinutesTakeHowLong() = runTest(timeout = kotlin.time.Duration.parse("10m")) {
        val long = object : PcmSource by chord {
            override val durationMs = 600_000L

            // chord.read computes from the time, so it reads past 4 s just as well.
            override suspend fun read(range: TimeRange) = chord.read(range)
        }
        val started = System.nanoTime()
        val frames = YamnetTagger(context).tag(long)
        val ms = (System.nanoTime() - started) / 1_000_000
        Log.i(
            "SemaPodTest",
            "yamnet: 600 s in $ms ms = ${600_000 / ms.coerceAtLeast(1)}x real time, ${frames.size} frames",
        )
        assertEquals((600_000 - 975) / 480 + 1, frames.size)
    }
}
