/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeakerLabelTest {
    @Test
    fun aNumberedLabelInTheTextBecomesTheSpeaker() {
        assertEquals(
            "Und die Informationen" to "Speaker 0",
            SpeakerLabel.split("Speaker 0: Und die Informationen", null),
        )
        assertEquals("Hallo" to "SPEAKER_12", SpeakerLabel.split("SPEAKER_12: Hallo", null))
        assertEquals("Hallo" to "Anna", SpeakerLabel.split("Speaker 1: Hallo", "Anna"))
    }

    @Test
    fun ordinaryColonsStayText() {
        assertEquals("Today: rye bread" to null, SpeakerLabel.split("Today: rye bread", null))
        assertEquals("Speaker: who?" to null, SpeakerLabel.split("Speaker: who?", null))
    }

    @Test
    fun vttCuesWithLabelsGetSpeakersAndCleanWords() {
        val vtt = """
            WEBVTT

            00:00.220 --> 00:02.940
            Speaker 0: Und die Informationen

            00:27.080 --> 00:31.800
            Speaker 1: Wenn wir reden
        """.trimIndent()
        val t = Transcripts.parse(vtt, "text/vtt")
        assertEquals(listOf("Speaker 0", "Speaker 1"), t.segments.map { it.speaker })
        assertEquals("Und", t.words.first().text)
        assertEquals(6, t.words.size)
    }

    /** S5-47 */
    @Test
    fun numberedLabelsInOtherLanguages() {
        assertEquals("Bonjour" to "Locuteur 1", SpeakerLabel.split("Locuteur 1: Bonjour", null))
        assertEquals("Добрый день" to "Спикер 2", SpeakerLabel.split("Спикер 2: Добрый день", null))
        assertEquals("こんにちは" to "話者1", SpeakerLabel.split("話者1：こんにちは", null))
    }

    /** S5-60: a numbered voice is shown by its number, never as a name, even where an older analysis stored it. */
    @Test
    fun aNumberedVoiceIsNoName() {
        assertEquals(null, SpeakerLabel.shown("pub:Speaker 0", "Speaker 0"))
        assertEquals(null, SpeakerLabel.shown("pub:Sprecher 2", null))
        assertEquals("Anna Berg", SpeakerLabel.shown("pub:Speaker 0", "Anna Berg"))
        assertEquals("Anna", SpeakerLabel.shown("pub:Anna", null))
        assertEquals(null, SpeakerLabel.shown("S2", null))
        assertEquals(2, SpeakerLabel.number("pub:Sprecher 2"))
        assertEquals(null, SpeakerLabel.number("pub:Anna"))
        assertEquals(null, SpeakerLabel.number("S2"))
    }
}
