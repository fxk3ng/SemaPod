/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipTextTest {
    private val source = ClipSource(
        episodeId = 1,
        title = "Folge 12: Brot",
        podcast = "Backstube",
        link = null,
        audioUrl = "https://example.org/ep12.mp3",
        localUri = null,
        durationMs = 3_600_000,
    )
    private val range = ClipRange(754_000, 1_100_400)

    @Test
    fun theCaptionSaysWhatWhereAndLinksToTheStretch() {
        assertEquals(
            "„Sauerteig“ · Folge 12: Brot · Backstube\n12:34–18:20 (5:46)\nhttps://example.org/ep12.mp3#t=754,1101",
            ClipText.caption(source, "Sauerteig", range),
        )
        assertEquals(
            "the publisher's page wins",
            "https://example.org/page",
            ClipText.link(source.copy(link = "https://example.org/page"), range),
        )
    }

    @Test
    fun theTextHasTheSummaryAndWhoSaidWhat() {
        val lines = listOf(
            ClipLine(700_000, 750_000, "Before.", "Anna"),
            ClipLine(760_000, 770_000, "Mehl und Wasser.", "Anna"),
            ClipLine(770_000, 780_000, "Dann warten.", "Anna"),
            ClipLine(780_000, 790_000, "Wie lange?", "Ben"),
            ClipLine(1_200_000, 1_210_000, "After.", "Ben"),
        )
        val text = ClipText.full(source, "Sauerteig", " Wie man ihn ansetzt. ", range, lines)
        val parts = text.split("\n\n")
        assertEquals("Wie man ihn ansetzt.", parts[1])
        assertEquals("Anna: Mehl und Wasser. Dann warten.", parts[2])
        assertEquals("Ben: Wie lange?", parts[3])
        assertTrue(parts.last().startsWith("https://"))
        assertTrue("Before" !in text && "After" !in text)
    }

    @Test
    fun aLongTranscriptIsCut() {
        val lines = List(20_000) { ClipLine(760_000L + it, 760_001L + it, "Wort Wort Wort Wort") }
        assertTrue(ClipText.transcript(lines, range).length <= ClipText.MAX_CHARS + 2)
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals(
            "Backstube - Brot_ Teig _ mehr - 12m34s.mp3",
            ClipText.fileName(source, "Brot: Teig / mehr", range, ClipFormat.MP3),
        )
        assertEquals(
            "Backstube - Folge 12_ Brot - 1h2m.wav",
            ClipText.fileName(source, null, ClipRange(3_720_000, 3_730_000), ClipFormat.WAV),
        )
        assertEquals("12:34.5", ClipText.preciseClock(754_500))
    }
}
