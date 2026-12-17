/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.audio

import kotlin.math.sqrt

/**
 * Splits long audio into windows of at most [maxS] seconds for Whisper (30 s context).
 * Each cut is placed at the quietest [frameS] frame (lowest RMS) within the last [searchS] seconds
 * of the window, so cuts land in pauses rather than mid-word. No overlap: this is the bench
 * baseline. The production pipeline (S2-04) adds overlap + de-duplication.
 */
object Chunker {
    data class Span(val startSample: Int, val endSample: Int)

    fun split(audio: PcmAudio, maxS: Double = 28.0, searchS: Double = 4.0, frameS: Double = 0.05): List<Span> {
        val sr = audio.sampleRate
        val maxLen = (maxS * sr).toInt()
        val search = (searchS * sr).toInt().coerceAtMost(maxLen / 2)
        val frame = (frameS * sr).toInt().coerceAtLeast(1)
        val x = audio.samples
        val spans = mutableListOf<Span>()
        var start = 0
        while (start < x.size) {
            if (x.size - start <= maxLen) {
                spans += Span(start, x.size)
                break
            }
            val windowEnd = start + maxLen
            var bestCut = windowEnd
            var bestRms = Double.MAX_VALUE
            var f = windowEnd - search
            while (f + frame <= windowEnd) {
                val r = rms(x, f, f + frame)
                if (r < bestRms) {
                    bestRms = r
                    bestCut = f + frame / 2
                }
                f += frame
            }
            spans += Span(start, bestCut)
            start = bestCut
        }
        return spans
    }

    private fun rms(x: FloatArray, from: Int, to: Int): Double {
        var acc = 0.0
        for (i in from until to) acc += x[i].toDouble() * x[i]
        return sqrt(acc / (to - from))
    }
}
