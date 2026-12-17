/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin

class WaveLevelsTest {
    /**
     * A 1 kHz-rate mono "file": a 100 Hz sine at amplitude 0.5 from 0 to 10 s, then 0.05 until 20 s, then silence.
     * Counts the decoders opened and the ms decoded.
     */
    private class FakeFile : PcmReader {
        override val sampleRate = RATE
        override val channels = 1

        override suspend fun read(fromUs: Long, untilUs: Long, sink: (ShortArray, Int) -> Unit) {
            val from = fromUs / 1_000
            val until = untilUs / 1_000
            decodedMs.addAndGet(until - from)
            val pcm = ShortArray((until - from).toInt()) { i ->
                val t = from + i
                val a = when {
                    t < 10_000 -> 0.5
                    t < 20_000 -> 0.05
                    else -> 0.0
                }
                (a * sin(2 * PI * 100 * t / RATE) * 32_767).toInt().toShort()
            }
            sink(pcm, pcm.size)
        }

        override fun close() = Unit

        companion object {
            const val RATE = 1_000
            val opened = AtomicInteger()
            val decodedMs = AtomicLong()
        }
    }

    private fun levels() = WaveLevels({
        FakeFile.opened.incrementAndGet()
        FakeFile()
    })

    @Test
    fun barsAreRmsInDbfsAndNaNUntilDecoded() = runTest {
        val l = levels()
        val window = ClipRange(5_000, 15_000)
        assertTrue(l.bars(window, 10).all { it.isNaN() })
        l.load(window, 10)
        val bars = l.bars(window, 10)
        // A sine at 0.5 has an RMS of 0.354: −9.0 dBFS; at 0.05, −29.0 dBFS.
        assertEquals(-9.03f, bars[0], 0.1f)
        assertEquals(-29.03f, bars[9], 0.1f)
        assertEquals(1_000 to 1, l.format.value)
    }

    @Test
    fun aMovedWindowDecodesOnlyWhatIsNew() = runTest {
        FakeFile.decodedMs.set(0)
        val l = levels()
        l.load(ClipRange(0, 20_000), 100)
        assertEquals(20_000L, FakeFile.decodedMs.get())
        // A close-up inside: nothing new. A window 5 s further: one 5 s chunk.
        l.load(ClipRange(9_000, 11_000), 100)
        assertEquals(20_000L, FakeFile.decodedMs.get())
        l.load(ClipRange(5_000, 25_000), 100)
        assertEquals(25_000L, FakeFile.decodedMs.get())
        assertEquals(-120f, l.bars(ClipRange(21_000, 24_000), 3)[1])
    }

    @Test
    fun longWindowsAreProbedOnAGridAndProbesAreReused() = runTest {
        FakeFile.decodedMs.set(0)
        FakeFile.opened.set(0)
        val l = levels()
        val window = ClipRange(0, 400_000)
        l.load(window, 100)
        val probed = FakeFile.decodedMs.get()
        // One probe per slice (4 s slices → a 2048 ms grid), at most four decoders.
        assertTrue(probed <= 100 * WaveLevels.PROBE_MS)
        assertTrue(FakeFile.opened.get() <= WaveLevels.WORKERS)
        assertTrue(l.bars(window, 100).none { it.isNaN() })
        l.load(ClipRange(1_000, 401_000), 100)
        assertTrue(FakeFile.decodedMs.get() < probed * 2)
    }

    @Test
    fun theProbeGridIsAPowerOfTwoAtOrBelowTheSlice() {
        assertEquals(2_048L, WaveLevels.grid(4_000.0))
        assertEquals(1L, WaveLevels.grid(0.3))
    }
}
