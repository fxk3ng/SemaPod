/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.video

import app.semapod.feature.clips.ClipCut
import app.semapod.feature.clips.ClipLine
import app.semapod.feature.clips.ClipRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionsTest {
    /** One word each 300 ms from [fromMs]. */
    private fun words(fromMs: Long, text: String) =
        text.split(' ').mapIndexed { i, w -> ClipLine(fromMs + i * 300L, fromMs + i * 300L + 300, w) }

    @Test
    fun captionsBreakAtSentencesPausesAndSpeakers() {
        val words = words(10_000, "Heute geht es wieder einmal um Brot. Und um") + words(14_000, "Mehl.") +
            words(14_300, "Schön!")
        val lines = listOf(ClipLine(10_000, 14_300, "", "Anna"), ClipLine(14_300, 14_600, "", "Ben"))
        val captions = Captions.of(ClipCut(ClipRange(10_000, 20_000)), words, lines)
        assertEquals(
            listOf("Heute geht es wieder einmal um Brot.", "Und um", "Mehl.", "Schön!"),
            captions.map { it.text },
        )
        assertEquals(listOf("Anna", "Anna", "Anna", "Ben"), captions.map { it.speaker })
        assertEquals(0L to 2_100L, captions[0].startMs to captions[0].endMs) // held until the next
        assertEquals(5_000L, captions[3].endMs - 0) // lingers 400 ms after 4.6 s
    }

    @Test
    fun captionsAreShortAndLoseNoWord() {
        val text = List(60) { "Wort$it" }
        val captions = Captions.of(ClipCut(ClipRange(0, 30_000)), words(0, text.joinToString(" ")), emptyList())
        assertTrue(captions.all { it.text.length <= Captions.MAX_CHARS })
        assertEquals(text, captions.flatMap { it.text.split(' ') })
        captions.zipWithNext { a, b -> assertTrue(a.endMs <= b.startMs) }
    }

    @Test
    fun wordsInALeftOutAdAreGoneAndTheRestMovesUp() {
        val cut = ClipCut(ClipRange(0, 30_000), without = listOf(ClipRange(10_000, 20_000)))
        val words = words(1_000, "vorher") + words(15_000, "Werbung") + words(21_000, "nachher")
        val captions = Captions.of(cut, words, emptyList())
        assertEquals(listOf("vorher" to 1_000L, "nachher" to 11_000L), captions.map { it.text to it.startMs })
    }

    @Test
    fun withoutWordTimesALineIsSpreadOverItsTime() {
        val line = ClipLine(0, 10_000, List(20) { "Silbe" }.joinToString(" "), "Anna")
        val captions = Captions.of(ClipCut(ClipRange(0, 10_000)), emptyList(), listOf(line))
        assertEquals(2, captions.size)
        assertEquals(6_000L, captions[1].startMs)
        assertEquals("a, b.", Captions.of(ClipCut(ClipRange(0, 9_000)), words(0, "a , b ."), emptyList())[0].text)
    }
}
