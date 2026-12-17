/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.Word
import app.semapod.sema.core.ads.TranscriptLines
import app.semapod.sema.core.chapters.LexicalEmbedder
import app.semapod.sema.core.llm.Chunker
import app.semapod.sema.core.llm.TextUnit
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sync.TranscriptIndex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S5-47: scripts without spaces, capitals or ASCII letters. */
class ScriptsTest {
    private val japanese = "今日は新しい橋の話をします。来年の春に完成する予定です。"

    @Test
    fun spacesOnlyBetweenWordsThatHaveThem() {
        assertEquals("今日は橋の話", Scripts.join(listOf("今日", "は", "橋", "の", "話")))
        assertEquals("Das neue Haus", Scripts.join(listOf("Das", "neue", "Haus")))
        assertEquals("오늘은 다리", Scripts.join(listOf("오늘은", "다리")))
    }

    @Test
    fun theFeedDecidesBetweenLanguagesOfOneScript() {
        val persian = "این برنامه درباره پل تازه شهر است و همسایه‌ها خیلی خوشحال هستند"
        val words = persian.repeat(3).split(' ').map { SemWord(it, 0, 0, 1f, lang = "fa") }
        assertEquals("fa", TextLanguage.ofEpisode(words).value)
        assertEquals("ar", TextLanguage.ofEpisode(words.map { it.copy(lang = "de") }).value)
    }

    @Test
    fun anAnswerInAnotherScriptIsCaught() {
        val ja = LanguageTag.of("ja")
        assertTrue(TextLanguage.clearlyNot("The bridge is new and it is a good thing for the town.", ja))
        assertFalse(TextLanguage.clearlyNot(japanese, ja))
        assertTrue(TextLanguage.clearlyNot(japanese.repeat(2), LanguageTag.of("de")))
        assertNull(Scripts.language("Nur ein Wort: 橋 und sonst Deutsch"))
    }

    @Test
    fun sentencesEndWithTheirOwnFullStop() {
        val words = japanese.chunked(2).mapIndexed { i, t -> SemWord(t, i * 600L, i * 600L + 600, 1f) }
        val lines = TranscriptLines.of(words)
        assertEquals(2, lines.size)
        assertFalse(' ' in lines.first().text)
    }

    @Test
    fun aLongTextWithoutSpacesIsStillSplitToTheBudget() = runTest {
        val long = japanese.repeat(40)
        val chunks = Chunker({ it.length }).pack(listOf(TextUnit(0, long)), budget = 200)
        assertTrue(chunks.all { it.tokens <= 200 })
        assertEquals(long, chunks.joinToString("") { it.text })
    }

    @Test
    fun aPassageIsFoundByTheWordsOfAQuestion() {
        val bridge = LexicalEmbedder.tokens("新しい橋はいつ完成しますか").toSet()
        assertTrue(LexicalEmbedder.tokens(japanese).count { it in bridge } >= 3)
        assertEquals(LexicalEmbedder.tokens("новые мосты"), LexicalEmbedder.tokens("новых мостов"))
    }

    /** The recogniser and the publisher cut the sentence into different words. */
    @Test
    fun aProbeFindsItsPlaceWithoutWordBorders() {
        val text = japanese + "建設には三年かかりました。市長は式典で住民に感謝を述べました。"
        val publisher = text.chunked(11).mapIndexed { i, t -> SemWord(t, i * 2_200L, (i + 1) * 2_200L, 1f) }
        val heard = text.substring(8, 32).chunked(3).mapIndexed { i, t ->
            Word(t, 31_600 + i * 600L, 31_600 + (i + 1) * 600L, 1f)
        }
        val match = assertNotNull(TranscriptIndex(publisher).match(heard, 0, 60_000, 4_000, 3))
        assertTrue(match.offsetMs in 29_500..30_500, "offset ${match.offsetMs}")
    }
}
