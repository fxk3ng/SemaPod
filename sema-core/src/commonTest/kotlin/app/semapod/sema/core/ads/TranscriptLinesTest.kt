/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.sem.SemWord
import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptLinesTest {
    /** Words every 400 ms (300 ms long) from [startMs]. */
    private fun words(startMs: Long, vararg text: String) =
        text.mapIndexed { i, t -> SemWord(t, startMs + i * 400L, startMs + i * 400L + 300, 0.8f) }

    @Test
    fun sentencesEndLinesOnceLongEnough() {
        // "Ja." at 0.3 s is too short to end a line; the sentence ending past 3 s does.
        val w =
            words(0, "Ja.", "Heute", "geht", "es", "um", "die", "Nato", "und", "Europa.", "Danach", "kommt", "mehr.")
        val lines = TranscriptLines.of(w)
        assertEquals(listOf("Ja. Heute geht es um die Nato und Europa.", "Danach kommt mehr."), lines.map { it.text })
        assertEquals(0L to 3_500L, lines[0].startMs to lines[0].endMs)
    }

    @Test
    fun pausesAndLengthEndLines() {
        val afterPause = words(0, "eins", "zwei") + words(3_000, "drei")
        assertEquals(listOf("eins zwei", "drei"), TranscriptLines.of(afterPause).map { it.text })
        val endless = words(0, *Array(80) { "wort" })
        val lines = TranscriptLines.of(endless)
        // Word 50 ends at 20.3 s, the first one past the cap: 51 words, then the remaining 29.
        assertEquals(listOf(51, 29), lines.map { it.text.split(" ").size })
        assertEquals(20_300L, lines[0].endMs - lines[0].startMs)
    }
}
