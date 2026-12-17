/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptLogicTest {
    private val ai = listOf(0L, 300_000L, 900_000L).mapIndexed { i, s ->
        Chapter(s, null, "AI $i", ChapterSource.AI, summary = "s$i")
    }

    @Test
    fun userChaptersWinThenPublisherThenAi() {
        val pub =
            listOf(
                Chapter(0, null, "P", ChapterSource.PUBLISHER),
                Chapter(10, null, "hidden", ChapterSource.PUBLISHER, toc = false),
            )
        val user = listOf(Chapter(0, null, "U", ChapterSource.USER))
        assertEquals(user, ChapterEditor.effective(user, pub, ai))
        assertEquals(listOf("P"), ChapterEditor.effective(emptyList(), pub, ai).map { it.title })
        assertEquals(ai, ChapterEditor.effective(emptyList(), emptyList(), ai))
    }

    @Test
    fun editsProduceUserChaptersAndRespectNeighbours() {
        val renamed = ChapterEditor.rename(ai, 1, "  Rye starter ")
        assertEquals(listOf("AI 0", "Rye starter", "AI 2"), renamed.map { it.title })
        assertTrue(renamed.all { it.source == ChapterSource.USER })
        assertEquals("s1", renamed[1].summary) // the AI summary stays with the chapter

        assertEquals(400_000L, ChapterEditor.move(ai, 1, 400_000)[1].startMs)
        assertEquals(895_000L, ChapterEditor.move(ai, 1, 2_000_000)[1].startMs) // stops 5 s before the next chapter
        assertEquals(5_000L, ChapterEditor.move(ai, 1, 0)[1].startMs)
        assertEquals(0L, ChapterEditor.move(ai, 0, 50_000)[0].startMs) // the first chapter always starts at 0

        assertEquals(listOf(0L, 900_000L), ChapterEditor.mergeIntoPrevious(ai, 1).map { it.startMs })
        assertEquals(3, ChapterEditor.mergeIntoPrevious(ai, 0).size)

        assertEquals(
            listOf(0L, 300_000L, 600_000L, 900_000L),
            ChapterEditor.split(ai, 600_000, "New").map {
                it.startMs
            },
        )
        assertEquals(3, ChapterEditor.split(ai, 302_000, "Too close").size)
        assertEquals(listOf(0L, 60_000L), ChapterEditor.split(emptyList(), 60_000, "First").map { it.startMs })
    }

    @Test
    fun searchIgnoresCaseAndAccentsAndFindsEveryOccurrence() {
        val lines = listOf(
            TranscriptLine(0, 0, 1, "A", "Crème brûlée and CREME fraiche"),
            TranscriptLine(1, 2, 3, "B", "nothing here"),
            TranscriptLine(2, 4, 5, "A", "Straße crème"),
        )
        val hits = TranscriptSearch.find(lines, "creme")
        assertEquals(listOf(0 to 0..4, 0 to 17..21, 2 to 7..11), hits.map { it.line to it.range })
        assertEquals("crème", lines[2].text.substring(hits[2].range))
        assertTrue(TranscriptSearch.find(lines, "   ").isEmpty())
        assertEquals(1, TranscriptSearch.find(lines, "STRASSE".lowercase().replace("ss", "ß")).size)
    }

    @Test
    fun positionsMapToLinesAndSpeakersToStableColours() {
        val data =
            TranscriptData(
                lines = listOf(0L, 5_000L, 9_000L).mapIndexed { i, s ->
                    TranscriptLine(i, s, s + 4_000, "S$i", "x")
                },
            )
        assertEquals(-1, indexAt(emptyList<Long>(), 5) { it })
        assertEquals(0, data.lineAt(0))
        assertEquals(1, data.lineAt(8_999))
        assertEquals(2, data.lineAt(100_000))
        assertEquals(mapOf("host" to 0, "guest" to 1), SpeakerColors.assign(listOf(null, "host", "guest", "host")))
        assertEquals("Anna", TranscriptData(speakerLabels = mapOf("S0" to "Anna")).label("S0"))
        assertEquals("Ben", TranscriptData().label("pub:Ben"))
    }

    /** S5-60: "Speaker 0" from a publisher is no name, shown counted from 1 like the diarizer's voices. */
    @Test
    fun aPublishersNumberedVoiceIsShownByNumber() {
        val lines =
            listOf(
                TranscriptLine(0, 0, 1_000, "pub:Speaker 0", "a"),
                TranscriptLine(1, 1_000, 2_000, "pub:Speaker 1", "b"),
            )
        val data = TranscriptData(lines = lines, speakerLabels = mapOf("pub:Speaker 0" to "Speaker 0"))
        assertEquals(null, data.label("pub:Speaker 0"))
        assertEquals(1, data.speakerNumber("pub:Speaker 0"))
        assertEquals(2, data.speakerNumber("pub:Speaker 1"))
        assertEquals(3, data.speakerNumber("S3"))
        val fromOne = TranscriptData(lines = listOf(TranscriptLine(0, 0, 1_000, "pub:Sprecher 1", "a")))
        assertEquals(1, fromOne.speakerNumber("pub:Sprecher 1"))
    }

    @Test
    fun insertedAudioIsDetectedFromTheFileBeingLongerThanThePublishersVersion() {
        // Measured on the Pixel (NACHTSCHICHT, 2026-12-06): feed 3715 s, file 3842 s, transcript ends 3698 s.
        val pub = TranscriptData(lines = listOf(TranscriptLine(0, 0, 3_698_000, null, "x")), feedDurationMs = 3_715_000)
        assertEquals(127_000L, pub.insertedAudioMs(3_842_000))
        assertEquals(null, pub.insertedAudioMs(3_720_000)) // a few seconds of padding: fine
        assertEquals(null, pub.insertedAudioMs(null)) // duration not known yet
        // Without a feed duration, allow outro music after the last line.
        assertEquals(null, pub.copy(feedDurationMs = null).insertedAudioMs(3_725_000))
        assertEquals(15_000L, pub.copy(feedDurationMs = null).insertedAudioMs(3_743_000))
        // Analysed or live lines come from the file itself.
        assertEquals(null, pub.copy(analysed = true).insertedAudioMs(3_842_000))
        assertEquals(null, pub.copy(preliminary = true).insertedAudioMs(3_842_000))
    }
}
