/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeTextTest {
    @Test
    fun timestampsInShowNotes() {
        val notes = "00:00 Intro\n12:34 Topic\n1:02:03 Outro; version 1.2:3 and 10:15:30:00 and 2026-12-06 14:30"
        val found = EpisodeText.timestamps(notes, durationMs = null).map { notes.substring(it.first) to it.second }
        assertEquals(
            listOf("00:00" to 0L, "12:34" to 754_000L, "1:02:03" to 3_723_000L, "14:30" to 870_000L),
            found,
        )
    }

    @Test
    fun timestampsBeyondTheEpisodeAreIgnored() {
        assertEquals(listOf(0L), EpisodeText.timestamps("0:00 and 59:00", durationMs = 1_800_000).map { it.second })
    }

    @Test
    fun shareUsesTheEpisodePageAndTheTime() {
        assertEquals(
            "Ep 1 – Show @ 12:34\nhttps://show.example/1",
            EpisodeText.share("Ep 1", "Show", "https://show.example/1", "https://cdn.example/1.mp3", 754_900),
        )
    }

    @Test
    fun withoutAPageTheAudioUrlCarriesTheTime() {
        assertEquals(
            "Ep 1 – Show @ 1:02:03\nhttps://cdn.example/1.mp3#t=3723",
            EpisodeText.share("Ep 1", "Show", null, "https://cdn.example/1.mp3", 3_723_000),
        )
        assertEquals(
            "Ep 1\nhttps://cdn.example/1.mp3",
            EpisodeText.share("Ep 1", null, null, "https://cdn.example/1.mp3", 0),
        )
    }
}
