/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import app.semapod.feature.clips.PcmReader
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * An invented voice for the README's clip picture: noise shaped into syllables of about 4 per second, each with its
 * own stress, and a pause between sentences every few seconds. Deterministic: the same time gives the same sample.
 */
internal class SpeechLikePcm : PcmReader {
    override val sampleRate = RATE
    override val channels = 1

    override suspend fun read(fromUs: Long, untilUs: Long, sink: (ShortArray, Int) -> Unit) {
        val buf = ShortArray(CHUNK)
        var i = fromUs * RATE / 1_000_000
        val end = untilUs * RATE / 1_000_000
        while (i < end) {
            val n = minOf(CHUNK.toLong(), end - i).toInt()
            for (k in 0 until n) buf[k] = sample(i + k)
            sink(buf, n)
            i += n
        }
    }

    override fun close() = Unit

    private fun sample(i: Long): Short {
        val t = i.toDouble() / RATE
        val sentence = (t / SENTENCE_S).toLong()
        val inSentence = t - sentence * SENTENCE_S
        val loud = 0.35 + 0.65 * Random(sentence).nextDouble()
        val talking = inSentence < SENTENCE_S - 0.5 - Random(sentence * 7).nextDouble()
        val beat = t * SYLLABLES_HZ
        val syllable = sin(PI * (beat % 1.0))
        val stress = 0.15 + 0.85 * Random(beat.toLong() * 31 + 5).nextDouble()
        val level = if (talking) loud * stress * syllable * syllable else 0.01
        val noise = Random(i).nextDouble() * 2 - 1
        return (noise * level * Short.MAX_VALUE * 0.8).toInt().toShort()
    }

    private companion object {
        const val RATE = 16_000
        const val CHUNK = 4_096
        const val SENTENCE_S = 4.0
        const val SYLLABLES_HZ = 4.2
    }
}
