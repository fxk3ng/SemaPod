/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipEditTest {
    private val words = listOf(
        ClipLine(10_000, 10_400, "Hello"),
        ClipLine(10_450, 10_900, "there"),
        ClipLine(12_000, 12_500, "again"),
    )

    @Test
    fun fromThePlayerTheLastHalfMinuteUpToNow() {
        assertEquals(ClipRange(70_000, 100_000), ClipEdit.around(100_000, 600_000))
        assertEquals("early: the first half minute", ClipRange(0, 30_000), ClipEdit.around(5_000, 600_000))
        assertEquals("short episode: all of it", ClipRange(0, 20_000), ClipEdit.around(5_000, 20_000))
    }

    @Test
    fun aChapterRunsToItsEndOrTheNextOrTheEpisodeEnd() {
        val chapters = listOf(
            Chapter(0, 60_000, "A", ChapterSource.PUBLISHER),
            Chapter(90_000, null, "B", ChapterSource.AI),
            Chapter(200_000, null, "C", ChapterSource.AI),
        )
        assertEquals(ClipRange(0, 60_000), ClipEdit.ofChapter(chapters, 0, 300_000))
        assertEquals(ClipRange(90_000, 200_000), ClipEdit.ofChapter(chapters, 1, 300_000))
        assertEquals(ClipRange(200_000, 300_000), ClipEdit.ofChapter(chapters, 2, 300_000))
    }

    @Test
    fun edgesStayInTheEpisodeAndAtLeastASecondApart() {
        val r = ClipRange(10_000, 20_000)
        assertEquals(ClipRange(19_000, 20_000), ClipEdit.withStart(r, 25_000))
        assertEquals(ClipRange(0, 20_000), ClipEdit.withStart(r, -5))
        assertEquals(ClipRange(10_000, 11_000), ClipEdit.withEnd(r, 3_000, 60_000))
        assertEquals(ClipRange(10_000, 60_000), ClipEdit.withEnd(r, 99_000, 60_000))
    }

    @Test
    fun cutsSnapToWordEdgesWithAirButNotIntoTheNeighbour() {
        assertEquals("120 ms before the word", 9_880L, ClipEdit.snapStart(9_900, words))
        assertEquals("the middle of a 50 ms pause", 10_425L, ClipEdit.snapStart(10_500, words))
        assertEquals("the middle of the pause after it", 10_425L, ClipEdit.snapEnd(10_350, words))
        assertEquals("120 ms after the last word", 12_620L, ClipEdit.snapEnd(12_700, words))
        assertEquals("no word near: unchanged", 30_000L, ClipEdit.snapStart(30_000, words))
    }

    @Test
    fun theEditorShowsTheFirstAndLastWordsOfTheCut() {
        assertEquals("Hello there" to "there again", ClipEdit.edgeWords(words, ClipRange(9_000, 13_000), count = 2))
        assertEquals("" to "", ClipEdit.edgeWords(words, ClipRange(20_000, 30_000)))
    }

    @Test
    fun theWaveformShowsTheClipWithAirOrACloseUpOfAnEdge() {
        val r = ClipRange(60_000, 120_000)
        assertEquals(ClipRange(54_000, 126_000), ClipEdit.window(ClipView.WHOLE, r, 600_000))
        assertEquals(ClipRange(56_000, 64_000), ClipEdit.window(ClipView.START, r, 600_000))
        assertEquals(ClipRange(116_000, 121_000), ClipEdit.window(ClipView.END, r, 121_000))
        assertEquals(ClipRange(0, 3_000), ClipEdit.window(ClipView.WHOLE, ClipRange(0, 1_000), 600_000))
        assertEquals(ClipRange(60_000, 63_000), ClipEdit.preview(ClipView.START, r))
        assertEquals(ClipRange(117_000, 120_000), ClipEdit.preview(ClipView.END, r))
    }

    @Test
    fun aClipKnowsItsChapterAndWhetherItIsAllOfIt() {
        val chapters = listOf(
            Chapter(0, null, "A", ChapterSource.AI, summary = "about A"),
            Chapter(100_000, null, "B", ChapterSource.AI),
        )
        assertEquals(
            "A" to true,
            ClipEdit.chapterOf(chapters, ClipRange(0, 100_000), 300_000)?.let {
                it.first.title to
                    it.second
            },
        )
        assertEquals(
            "A" to false,
            ClipEdit.chapterOf(chapters, ClipRange(40_000, 70_000), 300_000)?.let {
                it.first.title to
                    it.second
            },
        )
        assertEquals(
            "B" to false,
            ClipEdit.chapterOf(chapters, ClipRange(0, 300_000), 300_000)?.let {
                it.first.title to
                    it.second
            },
        )
        assertEquals(null, ClipEdit.chapterOf(emptyList(), ClipRange(0, 1_000), 300_000))
    }

    @Test
    fun sizesAreEstimatedFromTheFile() {
        val f = ClipEdit.FileFacts(bytes = 60_000_000, durationMs = 3_600_000, sampleRate = 44_100, channels = 2)
        assertEquals(1_000_000L, ClipEdit.estimatedBytes(ClipFormat.MP3, 60_000, f))
        assertEquals(10_584_000L, ClipEdit.estimatedBytes(ClipFormat.WAV, 60_000, f))
        assertEquals(720_000L, ClipEdit.estimatedBytes(ClipFormat.OPUS, 60_000, f))
        assertEquals(null, ClipEdit.estimatedBytes(ClipFormat.TEXT, 60_000, f))
        assertEquals(null, ClipEdit.estimatedBytes(ClipFormat.WAV, 60_000, null))
    }

    @Test
    fun adsAreLeftOutOfAClip() {
        val range = ClipRange(10_000, 60_000)
        val ads = listOf(ClipRange(40_000, 45_000), ClipRange(20_000, 30_000), ClipRange(70_000, 80_000))
        assertEquals(
            listOf(ClipRange(10_000, 20_000), ClipRange(30_000, 40_000), ClipRange(45_000, 60_000)),
            ClipCut.without(range, ads),
        )
        // At an edge, and with a scrap between two ads.
        assertEquals(
            listOf(ClipRange(25_000, 60_000)),
            ClipCut.without(range, listOf(ClipRange(0, 20_000), ClipRange(20_100, 25_000))),
        )
        // All ad: the listener asked for this stretch, so they get it.
        assertEquals(listOf(range), ClipCut.without(range, listOf(ClipRange(0, 90_000))))
    }

    @Test
    fun onlyAnUntouchedClipKeepsTheEpisodesFrames() {
        val cut = ClipCut(ClipRange(10_000, 60_000))
        assertTrue(cut.untouched)
        assertTrue(cut.copy(without = listOf(ClipRange(0, 12_000))).untouched)
        assertFalse(cut.copy(without = listOf(ClipRange(20_000, 30_000))).untouched)
        assertFalse(cut.copy(fades = ClipFades(inMs = 500)).untouched)
        assertEquals(40_000, cut.copy(without = listOf(ClipRange(20_000, 30_000))).lengthMs)
    }

    @Test
    fun tagsAreReadHoweverTheyAreTyped() {
        assertEquals(listOf("Brot", "backen", "Hefe"), KeptClip.tags("#Brot, backen  Hefe,, brot"))
        assertEquals(emptyList<String>(), KeptClip.tags(" , # "))
    }
}
