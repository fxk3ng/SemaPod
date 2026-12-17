/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.sema.core.sem.Utterance
import kotlin.random.Random

/**
 * Golden chaptering fixtures (PLAN S2-07), generated from a seed so they are identical on every platform and need
 * no licensed audio or transcripts. Each topic has its own 40-word vocabulary built from one shared syllable
 * inventory (so topics overlap in character trigrams, as real ones overlap in words); sentences are 55 % shared
 * function words, 40 % topic words and 5 % words borrowed from other topics. Speakers change independently of
 * topics, and only some topic changes follow a longer pause: the segmenter has to find them from content.
 */
object ChapterFixtures {
    data class Fixture(
        val name: String,
        val utterances: List<Utterance>,
        val truthMs: List<Long>,
        val granularity: Granularity,
    )

    private val SYLLABLES = listOf(
        "ba", "ke", "tor", "lin", "mo", "ra", "sen", "di", "pal", "ku", "ver", "na", "go", "shi", "tam", "le", "fo",
        "ri", "zan", "pe", "mar", "lo", "cu", "dra", "ne", "sti", "ga", "bel", "ho", "vin", "tu", "pra", "mi", "son",
        "ka", "del", "ru", "fen", "ta", "glo",
    )
    private val COMMON = (
        "the and so we it is that you I really like think know about this have was but just what they with for on " +
            "yeah right okay well there because"
        ).split(' ')

    fun generate(
        name: String,
        seed: Int,
        topicMinutes: List<Double>,
        granularity: Granularity,
        speakers: Int = 2,
    ): Fixture {
        val rnd = Random(seed)
        val vocab = topicMinutes.indices.map { List(VOCAB) { word(rnd) } }
        val utterances = mutableListOf<Utterance>()
        val truth = mutableListOf<Long>()
        var t = 0L
        var speaker = 0
        topicMinutes.forEachIndexed { topic, minutes ->
            if (topic > 0) {
                truth += t
                if (rnd.nextBoolean()) t += rnd.nextLong(1_000, 2_500) // some topic changes follow a pause, some don't
            }
            val end = t + (minutes * 60_000).toLong()
            while (t < end) {
                if (rnd.nextDouble() < SPEAKER_CHANGE) speaker = (speaker + 1 + rnd.nextInt(speakers - 1)) % speakers
                val text = List(rnd.nextInt(1, 4)) { sentence(rnd, vocab, topic) }.joinToString(" ")
                val words = text.count { it == ' ' } + 1
                val dur = words * MS_PER_WORD + rnd.nextLong(-300, 300)
                utterances += Utterance("S$speaker", t, t + dur, text, 0, 0)
                t += dur + rnd.nextLong(150, 900)
            }
        }
        return Fixture(name, utterances, truth, granularity)
    }

    private fun word(rnd: Random) = List(rnd.nextInt(2, 4)) { SYLLABLES[rnd.nextInt(SYLLABLES.size)] }.joinToString("")

    private fun sentence(rnd: Random, vocab: List<List<String>>, topic: Int) = List(rnd.nextInt(6, 15)) {
        val p = rnd.nextDouble()
        when {
            p < 0.55 -> COMMON[rnd.nextInt(COMMON.size)]
            p < 0.95 || vocab.size == 1 -> vocab[topic][rnd.nextInt(VOCAB)]
            else -> vocab[(topic + 1 + rnd.nextInt(vocab.size - 1)) % vocab.size][rnd.nextInt(VOCAB)]
        }
    }.joinToString(" ")

    private const val VOCAB = 40
    private const val MS_PER_WORD = 380L
    private const val SPEAKER_CHANGE = 0.35

    val ALL = listOf(
        generate("interview-55min", 1, listOf(6.0, 11.0, 7.0, 14.0, 8.0, 9.0), Granularity.NORMAL),
        generate("news-fine-30min", 2, listOf(3.0, 2.5, 4.0, 2.2, 3.5, 5.0, 2.8, 3.0, 4.0), Granularity.FINE),
        generate("panel-3spk-80min", 3, listOf(15.0, 22.0, 12.0, 18.0, 13.0), Granularity.COARSE, speakers = 3),
        generate("short-uneven-40min", 4, listOf(5.5, 20.0, 6.0, 8.5), Granularity.NORMAL),
    )
}
