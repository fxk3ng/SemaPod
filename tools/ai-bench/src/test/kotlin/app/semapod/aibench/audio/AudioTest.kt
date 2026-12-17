/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioTest {
    @Test
    fun wavRoundTripKeeps16BitPrecision() {
        val sr = 16_000
        val x = FloatArray(sr) { (0.5 * sin(2 * PI * 440 * it / sr)).toFloat() }
        val back = Wav.read(Wav.write(PcmAudio(x, sr)))
        assertEquals(sr, back.sampleRate)
        assertEquals(x.size, back.samples.size)
        for (i in x.indices) assertEquals(x[i], back.samples[i], 1f / 32768f)
    }

    @Test
    fun chunkerCutsInsideTheSilentGap() {
        val sr = 1_000
        // 60 s of "speech" (±0.5 square wave) with a silent gap at 25.0–25.5 s.
        val x = FloatArray(60 * sr) { i ->
            if (i in 25_000 until 25_500) {
                0f
            } else if (i % 2 == 0) {
                0.5f
            } else {
                -0.5f
            }
        }
        val spans = Chunker.split(PcmAudio(x, sr), maxS = 28.0, searchS = 4.0, frameS = 0.05)
        val firstCut = spans[0].endSample
        assertTrue("first cut must fall in the gap, was $firstCut", firstCut in 25_000..25_500)
        assertEquals(0, spans.first().startSample)
        assertEquals(x.size, spans.last().endSample)
        spans.zipWithNext().forEach { (a, b) -> assertEquals(a.endSample, b.startSample) }
        spans.forEach { assertTrue(it.endSample - it.startSample <= 28 * sr) }
    }

    @Test
    fun headTruncatesToRequestedDuration() {
        val a = PcmAudio(FloatArray(10_000), 1_000)
        assertEquals(4_000, a.head(4.0).samples.size)
        assertEquals(10_000, a.head(60.0).samples.size)
    }
}
